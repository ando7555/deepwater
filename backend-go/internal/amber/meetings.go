package amber

import (
	"context"
	"crypto/rand"
	"encoding/base64"
	"strconv"
	"time"

	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/text"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

const (
	maxDaysAhead       = 60
	defaultCheckIn     = 3 * time.Hour
	maxCheckIn         = 12 * time.Hour
	linkLifetime       = 48 * time.Hour // a safety link stops working this long after the meeting starts
	currentAfterStart  = 12 * time.Hour
	minPlace, maxPlace = 3, 120
	proposed, accepted = "PROPOSED", "ACCEPTED"
	meetingNotFound    = "This meeting plan is not available."
	linkNotFound       = "This safety link does not exist or has expired."
)

type SafetyLink struct {
	Token       string  `json:"token"`
	CheckInBy   string  `json:"checkInBy"`
	CheckedInAt *string `json:"checkedInAt"`
}

// MeetingView: otherSharedPlan says the other person gave the plan to a trusted contact (never who).
type MeetingView struct {
	ID              string      `json:"id"`
	Place           string      `json:"place"`
	StartsAt        string      `json:"startsAt"`
	Status          string      `json:"status"`
	ProposedByMe    bool        `json:"proposedByMe"`
	MySafetyLink    *SafetyLink `json:"mySafetyLink"`
	OtherSharedPlan bool        `json:"otherSharedPlan"`
}

type Current struct {
	Meeting *MeetingView `json:"meeting"`
}

// TrustedView is what a trusted contact sees: first name, age and city of the person their friend meets, where,
// when, and the check-in state.
type TrustedView struct {
	FriendName  string  `json:"friendName"`
	MeetingName *string `json:"meetingName"`
	MeetingAge  *int    `json:"meetingAge"`
	MeetingCity *string `json:"meetingCity"`
	Place       string  `json:"place"`
	StartsAt    string  `json:"startsAt"`
	CheckInBy   string  `json:"checkInBy"`
	CheckedInAt *string `json:"checkedInAt"`
	State       string  `json:"state"`
}

// Meetings is AmberMeetings: plan a meeting in a public place, and a private safety link for one trusted contact.
type Meetings struct {
	DB          *store.DB
	Amber       *Service
	Connections *Connections
}

func (m *Meetings) Current(ctx context.Context, accountID, connectionID string) (*Current, error) {
	if _, err := m.Connections.openConnection(ctx, accountID, connectionID); err != nil {
		return nil, err
	}
	ids, err := store.Strings(ctx, m.DB, `select id from amber_meetings where invitation_id=$1 and status in ('PROPOSED','ACCEPTED')
		and starts_at>$2 order by created_at desc limit 1`, connectionID, time.Now().Add(-currentAfterStart))
	if err != nil || len(ids) == 0 {
		return &Current{}, err
	}
	v, err := m.view(ctx, accountID, ids[0])
	return &Current{v}, err
}

func (m *Meetings) Propose(ctx context.Context, accountID, connectionID string, place, startsAt *string) (*MeetingView, error) {
	if _, err := m.Connections.openConnection(ctx, accountID, connectionID); err != nil {
		return nil, err
	}
	clean := ""
	if place != nil {
		clean = spaces.ReplaceAllString(trim(*place), " ")
	}
	if n := text.Len(clean); n < minPlace || n > maxPlace {
		return nil, web.BadRequest("Name a public place, between " + strconv.Itoa(minPlace) + " and " + strconv.Itoa(maxPlace) +
			" characters (for example a café and its street).")
	}
	when, err := instant(startsAt)
	if err != nil {
		return nil, err
	}
	now := time.Now()
	if !when.After(now) {
		return nil, web.BadRequest("Choose a time in the future.")
	}
	if when.After(now.Add(maxDaysAhead * 24 * time.Hour)) {
		return nil, web.BadRequest("Choose a time within the next " + strconv.Itoa(maxDaysAhead) + " days.")
	}
	id := web.NewUUID()
	err = m.DB.Tx(ctx, func(q store.Q) error {
		if _, err := q.Exec(ctx, "update amber_meetings set status='CANCELLED' where invitation_id=$1 and status in ('PROPOSED','ACCEPTED')", connectionID); err != nil {
			return err
		}
		_, err := q.Exec(ctx, `insert into amber_meetings(id,invitation_id,proposed_by,place,starts_at,status)
			values($1,$2,$3,$4,$5,'PROPOSED')`, id, connectionID, accountID, clean, when)
		return err
	})
	if err != nil {
		return nil, err
	}
	return m.view(ctx, accountID, id)
}

// Respond: only the person who did not propose can answer, and only while the plan is still ahead.
func (m *Meetings) Respond(ctx context.Context, accountID, meetingID string, accept bool) (*MeetingView, error) {
	r, err := m.mine(ctx, accountID, meetingID)
	if err != nil {
		return nil, err
	}
	if r.proposedBy == accountID || r.status != proposed || !r.startsAt.After(time.Now()) {
		return nil, web.Conflict("This plan cannot be answered any more.")
	}
	status := "DECLINED"
	if accept {
		status = accepted
	}
	if _, err := m.DB.Exec(ctx, "update amber_meetings set status=$1 where id=$2", status, meetingID); err != nil {
		return nil, err
	}
	return m.view(ctx, accountID, meetingID)
}

func (m *Meetings) Cancel(ctx context.Context, accountID, meetingID string) (*MeetingView, error) {
	r, err := m.mine(ctx, accountID, meetingID)
	if err != nil {
		return nil, err
	}
	if r.status != proposed && r.status != accepted {
		return nil, web.Conflict("This plan is already closed.")
	}
	if _, err := m.DB.Exec(ctx, "update amber_meetings set status='CANCELLED' where id=$1", meetingID); err != nil {
		return nil, err
	}
	return m.view(ctx, accountID, meetingID)
}

// SafetyLink makes or updates this person's link; check-in defaults to 3 hours after the start, at most 12.
func (m *Meetings) SafetyLink(ctx context.Context, accountID, meetingID string, checkInBy *string) (*MeetingView, error) {
	r, err := m.mine(ctx, accountID, meetingID)
	if err != nil {
		return nil, err
	}
	if r.status != accepted {
		return nil, web.Conflict("A safety link needs a plan you both accepted.")
	}
	by := r.startsAt.Add(defaultCheckIn)
	if checkInBy != nil && trim(*checkInBy) != "" {
		if by, err = instant(checkInBy); err != nil {
			return nil, err
		}
	}
	if by.Before(r.startsAt) || by.After(r.startsAt.Add(maxCheckIn)) {
		return nil, web.BadRequest("Choose a check-in time between the start of the meeting and 12 hours after it.")
	}
	_, err = m.DB.Exec(ctx, `insert into amber_safety_links(token,meeting_id,account_id,check_in_by) values($1,$2,$3,$4)
		on conflict (meeting_id, account_id) do update set check_in_by=excluded.check_in_by`, newToken(), meetingID, accountID, by)
	if err != nil {
		return nil, err
	}
	return m.view(ctx, accountID, meetingID)
}

// CheckIn is "I'm home safe". It works even if the conversation was closed or blocked since: safety comes first.
func (m *Meetings) CheckIn(ctx context.Context, accountID, meetingID string) (*MeetingView, error) {
	tag, err := m.DB.Exec(ctx, "update amber_safety_links set checked_in_at=current_timestamp where meeting_id=$1 and account_id=$2", meetingID, accountID)
	if err != nil {
		return nil, err
	}
	if tag.RowsAffected() == 0 {
		return nil, web.NotFound("Make a safety link first.")
	}
	return m.view(ctx, accountID, meetingID)
}

// Trusted is the public page of a safety link: no sign-in, the token is the key. Unknown and expired look the same.
func (m *Meetings) Trusted(ctx context.Context, token string) (*TrustedView, error) {
	if token == "" || len(token) > 64 {
		return nil, web.NotFound(linkNotFound)
	}
	var owner, place, status, sender, recipient string
	var startsAt, checkInBy time.Time
	var checked *time.Time
	err := m.DB.QueryRow(ctx, `select l.account_id, l.check_in_by, l.checked_in_at, m.place, m.starts_at, m.status, i.sender_id, i.recipient_id
		from amber_safety_links l join amber_meetings m on m.id=l.meeting_id join amber_invitations i on i.id=m.invitation_id
		where l.token=$1`, token).Scan(&owner, &checkInBy, &checked, &place, &startsAt, &status, &sender, &recipient)
	if err != nil {
		return nil, orNotFound(err, linkNotFound)
	}
	now := time.Now()
	if now.After(startsAt.Add(linkLifetime)) {
		return nil, web.NotFound(linkNotFound)
	}
	other := sender
	if owner == sender {
		other = recipient
	}
	me, err := m.Amber.cardOf(ctx, owner, false)
	if err != nil {
		return nil, err
	}
	them, err := m.Amber.cardOf(ctx, other, false)
	if err != nil {
		return nil, err
	}
	v := &TrustedView{FriendName: "Your friend", Place: place, StartsAt: text.Instant(startsAt), CheckInBy: text.Instant(checkInBy),
		CheckedInAt: text.InstantPtr(checked), State: trustedState(status, checked != nil, checkInBy, now)}
	if me != nil && me.DisplayName != nil {
		v.FriendName = *me.DisplayName
	}
	if them != nil {
		v.MeetingName, v.MeetingAge, v.MeetingCity = them.DisplayName, them.Age, them.Area
	}
	return v, nil
}

// trustedState is CHECKED_IN, CANCELLED, LATE (check-in time passed without a check-in) or WAITING.
func trustedState(status string, checkedIn bool, checkInBy, now time.Time) string {
	switch {
	case checkedIn:
		return "CHECKED_IN"
	case status != accepted:
		return "CANCELLED"
	case now.After(checkInBy):
		return "LATE"
	}
	return "WAITING"
}

type meetingRow struct {
	connectionID, proposedBy, status string
	startsAt                         time.Time
}

// mine returns the meeting if this person is in its conversation and it is still open between them.
func (m *Meetings) mine(ctx context.Context, accountID, meetingID string) (*meetingRow, error) {
	var r meetingRow
	err := m.DB.QueryRow(ctx, "select invitation_id, proposed_by, starts_at, status from amber_meetings where id=$1", meetingID).
		Scan(&r.connectionID, &r.proposedBy, &r.startsAt, &r.status)
	if err != nil {
		return nil, orNotFound(err, meetingNotFound)
	}
	if _, err := m.Connections.openConnection(ctx, accountID, r.connectionID); err != nil {
		if _, ok := err.(*web.Error); ok {
			return nil, web.NotFound(meetingNotFound)
		}
		return nil, err
	}
	return &r, nil
}

func (m *Meetings) view(ctx context.Context, viewer, meetingID string) (*MeetingView, error) {
	var v MeetingView
	var proposedBy string
	var starts time.Time
	if err := m.DB.QueryRow(ctx, "select id, proposed_by, place, starts_at, status from amber_meetings where id=$1", meetingID).
		Scan(&v.ID, &proposedBy, &v.Place, &starts, &v.Status); err != nil {
		return nil, err
	}
	v.StartsAt, v.ProposedByMe = text.Instant(starts), proposedBy == viewer
	rows, err := m.DB.Query(ctx, "select account_id, token, check_in_by, checked_in_at from amber_safety_links where meeting_id=$1", meetingID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	for rows.Next() {
		var account, token string
		var by time.Time
		var checked *time.Time
		if err := rows.Scan(&account, &token, &by, &checked); err != nil {
			return nil, err
		}
		if account == viewer {
			v.MySafetyLink = &SafetyLink{token, text.Instant(by), text.InstantPtr(checked)}
		} else {
			v.OtherSharedPlan = true
		}
	}
	return &v, rows.Err()
}

func instant(value *string) (time.Time, error) {
	if value != nil {
		if t, err := time.Parse(time.RFC3339Nano, *value); err == nil { // like Instant.parse, Z or an offset
			return t, nil
		}
	}
	return time.Time{}, web.BadRequest("Give the time as an ISO date and time, for example 2026-12-05T18:00:00Z.")
}

// newToken is 32 random bytes, URL-safe base64 without padding (43 characters).
func newToken() string {
	b := make([]byte, 32)
	_, _ = rand.Read(b)
	return base64.RawURLEncoding.EncodeToString(b)
}
