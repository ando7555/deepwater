package amber

import (
	"context"
	"strconv"
	"time"

	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/text"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

const (
	maxPendingSent       = 10
	maxMessagesPerMinute = 20
	closedDays           = 30
	pending              = "PENDING"
	notAvailable         = "This invitation or conversation is not available."
)

// closingNotes are the only goodbyes Amber sends: fixed, kind sentences, so a goodbye can never be abusive.
var closingNotes = map[string]string{
	"NOT_A_MATCH": "Thank you for the conversation. I don't feel we are a match, and I wish you well.",
	"NO_TIME":     "I don't have time for Amber right now. Thank you, and take care.",
	"MET_SOMEONE": "I have met someone. Thank you for the conversation, and good luck.",
}

type InvitationView struct {
	ID        string   `json:"id"`
	Person    *Card    `json:"person"`
	Reasons   []string `json:"reasons"`
	Status    string   `json:"status"`
	CreatedAt string   `json:"createdAt"`
}

type Invitations struct {
	Incoming []InvitationView `json:"incoming"`
	Outgoing []InvitationView `json:"outgoing"`
}

// ConnectionView: lastMessageMine is null before the first message; false means it is this person's turn.
type ConnectionView struct {
	ID              string  `json:"id"`
	Person          *Card   `json:"person"`
	ConnectedAt     *string `json:"connectedAt"`
	LastMessageAt   *string `json:"lastMessageAt"`
	LastMessageMine *bool   `json:"lastMessageMine"`
}

type ClosedView struct {
	ID          string  `json:"id"`
	DisplayName *string `json:"displayName"`
	Note        string  `json:"note"`
	ClosedAt    *string `json:"closedAt"`
}

// Message: warning and warningText come from the scam guard, for received messages only.
type Message struct {
	ID          string  `json:"id"`
	Mine        bool    `json:"mine"`
	Body        string  `json:"body"`
	SentAt      string  `json:"sentAt"`
	Warning     *string `json:"warning"`
	WarningText *string `json:"warningText"`
}

// Connections is AmberConnections: invitations (consent first), conversations and kind goodbyes.
type Connections struct {
	DB    *store.DB
	Amber *Service
}

func (c *Connections) Invite(ctx context.Context, accountID, memberID string) (*InvitationView, error) {
	a := c.Amber
	if _, err := a.requireMember(ctx, accountID); err != nil {
		return nil, err
	}
	target, err := a.accountOf(ctx, memberID)
	if err != nil {
		return nil, err
	}
	if target == accountID {
		return nil, web.BadRequest("That is your own profile.")
	}
	var visible bool
	if err := c.DB.QueryRow(ctx, "select visible from amber_profiles where account_id=$1", target).Scan(&visible); err != nil {
		return nil, err
	}
	blocked, err := a.blockedEitherWay(ctx, accountID, target)
	if err != nil {
		return nil, err
	}
	if blocked || !visible {
		return nil, web.NotFound("This person is not available.")
	}
	match, err := a.matchBetween(ctx, accountID, target)
	if err != nil {
		return nil, err
	}
	if match == nil || !match.Eligible() {
		return nil, web.BadRequest("You can invite people who are looking for the same kind of connection as you.")
	}
	if n, err := store.Count(ctx, c.DB, `select count(*) from amber_invitations where sender_id=$1 and recipient_id=$2
		and status in ('PENDING','ACCEPTED','DECLINED')`, accountID, target); err != nil || n > 0 {
		return nil, orErr(err, web.Conflict("You have already invited this person."))
	}
	if n, err := store.Count(ctx, c.DB, `select count(*) from amber_invitations where sender_id=$1 and recipient_id=$2
		and status in ('PENDING','ACCEPTED')`, target, accountID); err != nil || n > 0 {
		return nil, orErr(err, web.Conflict("This person has already invited you. Look in Invitations."))
	}
	if n, err := store.Count(ctx, c.DB, "select count(*) from amber_invitations where sender_id=$1 and status='PENDING'", accountID); err != nil || n >= maxPendingSent {
		return nil, orErr(err, web.TooMany("You have "+strconv.Itoa(maxPendingSent)+
			" invitations waiting for an answer. Withdraw one or wait for answers first."))
	}
	id := web.NewUUID()
	if _, err := c.DB.Exec(ctx, "insert into amber_invitations(id,sender_id,recipient_id,status) values($1,$2,$3,'PENDING')", id, accountID, target); err != nil {
		return nil, err
	}
	card, err := a.cardOf(ctx, target, false)
	if err != nil {
		return nil, err
	}
	return &InvitationView{id, card, match.Reasons, pending, text.Instant(time.Now())}, nil
}

func orErr(err, otherwise error) error {
	if err != nil {
		return err
	}
	return otherwise
}

func (c *Connections) Invitations(ctx context.Context, accountID string) (*Invitations, error) {
	if _, err := c.Amber.requireMember(ctx, accountID); err != nil {
		return nil, err
	}
	incoming, err := c.views(ctx, accountID, `select id, sender_id, status, created_at from amber_invitations
		where recipient_id=$1 and status='PENDING' order by created_at desc`)
	if err != nil {
		return nil, err
	}
	// The sender sees "closed" for a declined invitation: no reason, no time of the answer.
	outgoing, err := c.views(ctx, accountID, `select id, recipient_id, status, created_at from amber_invitations
		where sender_id=$1 and status in ('PENDING','DECLINED') order by created_at desc`)
	if err != nil {
		return nil, err
	}
	return &Invitations{incoming, outgoing}, nil
}

func (c *Connections) views(ctx context.Context, viewer, sql string) ([]InvitationView, error) {
	rows, err := c.DB.Query(ctx, sql, viewer)
	if err != nil {
		return nil, err
	}
	type row struct {
		id, other, status string
		created           time.Time
	}
	var list []row
	for rows.Next() {
		var r row
		if err := rows.Scan(&r.id, &r.other, &r.status, &r.created); err != nil {
			rows.Close()
			return nil, err
		}
		list = append(list, r)
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return nil, err
	}
	out := []InvitationView{}
	for _, r := range list {
		blocked, err := c.Amber.blockedEitherWay(ctx, viewer, r.other)
		if err != nil {
			return nil, err
		}
		if blocked {
			continue
		}
		card, err := c.Amber.cardOf(ctx, r.other, false)
		if err != nil {
			return nil, err
		}
		if card == nil {
			continue
		}
		match, err := c.Amber.matchBetween(ctx, viewer, r.other)
		if err != nil {
			return nil, err
		}
		reasons := []string{}
		if match != nil {
			reasons = match.Reasons
		}
		status := r.status
		if status != pending {
			status = "CLOSED"
		}
		out = append(out, InvitationView{r.id, card, reasons, status, text.Instant(r.created)})
	}
	return out, nil
}

func (c *Connections) Respond(ctx context.Context, accountID, invitationID string, accept bool) error {
	status := "DECLINED"
	if accept {
		status = "ACCEPTED"
	}
	return c.updateOne(ctx, `update amber_invitations set status=$1, responded_at=current_timestamp
		where id=$2 and recipient_id=$3 and status='PENDING'`, status, invitationID, accountID)
}

func (c *Connections) Withdraw(ctx context.Context, accountID, invitationID string) error {
	return c.updateOne(ctx, `update amber_invitations set status='WITHDRAWN', ended_at=current_timestamp
		where id=$1 and sender_id=$2 and status='PENDING'`, invitationID, accountID)
}

func (c *Connections) updateOne(ctx context.Context, sql string, args ...any) error {
	tag, err := c.DB.Exec(ctx, sql, args...)
	if err == nil && tag.RowsAffected() == 0 {
		err = web.NotFound(notAvailable)
	}
	return err
}

func (c *Connections) Connections(ctx context.Context, accountID string) ([]ConnectionView, error) {
	if _, err := c.Amber.requireMember(ctx, accountID); err != nil {
		return nil, err
	}
	rows, err := c.DB.Query(ctx, `select i.id, case when i.sender_id=$1 then i.recipient_id else i.sender_id end, i.responded_at,
		(select max(m.created_at) from amber_messages m where m.invitation_id=i.id),
		(select m.sender_id from amber_messages m where m.invitation_id=i.id order by m.created_at desc, m.id desc limit 1)
		from amber_invitations i where (i.sender_id=$1 or i.recipient_id=$1) and i.status='ACCEPTED' order by i.responded_at desc`, accountID)
	if err != nil {
		return nil, err
	}
	type row struct {
		id, other       string
		responded, last *time.Time
		lastSender      *string
	}
	var list []row
	for rows.Next() {
		var r row
		if err := rows.Scan(&r.id, &r.other, &r.responded, &r.last, &r.lastSender); err != nil {
			rows.Close()
			return nil, err
		}
		list = append(list, r)
	}
	rows.Close()
	out := []ConnectionView{}
	for _, r := range list {
		card, err := c.Amber.cardOf(ctx, r.other, true)
		if err != nil {
			return nil, err
		}
		if card == nil {
			continue
		}
		var mine *bool
		if r.lastSender != nil {
			mine = text.Ptr(*r.lastSender == accountID)
		}
		out = append(out, ConnectionView{r.id, card, text.InstantPtr(r.responded), text.InstantPtr(r.last), mine})
	}
	return out, rows.Err()
}

// Closed lists conversations the other person ended with a kind note in the last 30 days (no ghosting).
func (c *Connections) Closed(ctx context.Context, accountID string) ([]ClosedView, error) {
	if _, err := c.Amber.requireMember(ctx, accountID); err != nil {
		return nil, err
	}
	rows, err := c.DB.Query(ctx, `select i.id, case when i.sender_id=$1 then i.recipient_id else i.sender_id end, i.ended_at, i.closing_note
		from amber_invitations i where (i.sender_id=$1 or i.recipient_id=$1) and i.status='ENDED' and i.closing_note is not null
		and i.ended_by<>$1 and i.ended_at>$2 order by i.ended_at desc`, accountID, time.Now().Add(-closedDays*24*time.Hour))
	if err != nil {
		return nil, err
	}
	type row struct {
		id, other, note string
		ended           *time.Time
	}
	var list []row
	for rows.Next() {
		var r row
		if err := rows.Scan(&r.id, &r.other, &r.ended, &r.note); err != nil {
			rows.Close()
			return nil, err
		}
		list = append(list, r)
	}
	rows.Close()
	out := []ClosedView{}
	for _, r := range list {
		blocked, err := c.Amber.blockedEitherWay(ctx, accountID, r.other)
		if err != nil {
			return nil, err
		}
		if blocked {
			continue
		}
		card, err := c.Amber.cardOf(ctx, r.other, false)
		if err != nil {
			return nil, err
		}
		if note, ok := closingNotes[r.note]; ok && card != nil {
			out = append(out, ClosedView{r.id, card.DisplayName, note, text.InstantPtr(r.ended)})
		}
	}
	return out, rows.Err()
}

func (c *Connections) Messages(ctx context.Context, accountID, connectionID string) ([]Message, error) {
	if _, err := c.openConnection(ctx, accountID, connectionID); err != nil {
		return nil, err
	}
	rows, err := c.DB.Query(ctx, "select id, sender_id, body, created_at from amber_messages where invitation_id=$1 order by created_at, id", connectionID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []Message{}
	for rows.Next() {
		var id, sender, body string
		var at time.Time
		if err := rows.Scan(&id, &sender, &body, &at); err != nil {
			return nil, err
		}
		m := Message{ID: id, Mine: sender == accountID, Body: body, SentAt: text.Instant(at)}
		if !m.Mine { // the warning is shown only to the person who received the message
			if w := WarningFor(body); w != nil {
				m.Warning, m.WarningText = &w.Name, &w.Text
			}
		}
		out = append(out, m)
	}
	return out, rows.Err()
}

func (c *Connections) Send(ctx context.Context, accountID, connectionID string, body *string) (*Message, error) {
	if _, err := c.openConnection(ctx, accountID, connectionID); err != nil {
		return nil, err
	}
	if body == nil || text.Blank(body, 1<<30) {
		return nil, web.BadRequest("Write a message first.")
	}
	clean := trim(*body)
	if text.Len(clean) > 1000 {
		return nil, web.BadRequest("Keep a message under 1000 characters.")
	}
	if HasContactDetails(clean) {
		open, err := c.contactOpen(ctx, connectionID)
		if err != nil {
			return nil, err
		}
		if !open {
			return nil, web.BadRequest("Links, phone numbers and email addresses open after you have each written " +
				strconv.Itoa(messagesBeforeContact) + " messages. It keeps people from being pulled off Amber too fast.")
		}
	}
	now := time.Now()
	n, err := store.Count(ctx, c.DB, "select count(*) from amber_messages where sender_id=$1 and created_at>$2", accountID, now.Add(-time.Minute))
	if err != nil {
		return nil, err
	}
	if n >= maxMessagesPerMinute {
		return nil, web.TooMany("Slow down a little and try again in a minute.")
	}
	id := web.NewUUID()
	now = now.Truncate(time.Microsecond) // what PostgreSQL stores
	if _, err := c.DB.Exec(ctx, "insert into amber_messages(id,invitation_id,sender_id,body,created_at) values($1,$2,$3,$4,$5)",
		id, connectionID, accountID, clean, now); err != nil {
		return nil, err
	}
	return &Message{ID: id, Mine: true, Body: clean, SentAt: text.Instant(now)}, nil
}

// contactOpen is true once both people have written at least messagesBeforeContact messages.
func (c *Connections) contactOpen(ctx context.Context, connectionID string) (bool, error) {
	rows, err := c.DB.Query(ctx, "select count(*) from amber_messages where invitation_id=$1 group by sender_id", connectionID)
	if err != nil {
		return false, err
	}
	defer rows.Close()
	senders, ok := 0, true
	for rows.Next() {
		var n int
		if err := rows.Scan(&n); err != nil {
			return false, err
		}
		senders++
		ok = ok && n >= messagesBeforeContact
	}
	return senders == 2 && ok, rows.Err()
}

// Leave ends a conversation for both. The optional note is one of the fixed closingNotes.
func (c *Connections) Leave(ctx context.Context, accountID, connectionID string, note *string) error {
	if note != nil {
		if _, ok := closingNotes[*note]; !ok {
			return web.BadRequest("Choose one of the closing notes, or none.")
		}
	}
	return c.updateOne(ctx, `update amber_invitations set status='ENDED', ended_at=current_timestamp, ended_by=$1, closing_note=$2
		where id=$3 and status='ACCEPTED' and (sender_id=$1 or recipient_id=$1)`, accountID, note, connectionID)
}

// openConnection lets only the two people of an accepted, not-ended invitation through; it returns the other one.
func (c *Connections) openConnection(ctx context.Context, accountID, connectionID string) (string, error) {
	var sender, recipient string
	err := c.DB.QueryRow(ctx, `select sender_id, recipient_id from amber_invitations where id=$1 and status='ACCEPTED'
		and (sender_id=$2 or recipient_id=$2)`, connectionID, accountID).Scan(&sender, &recipient)
	if err != nil {
		return "", orNotFound(err, notAvailable)
	}
	other := sender
	if accountID == sender {
		other = recipient
	}
	blocked, err := c.Amber.blockedEitherWay(ctx, accountID, other)
	if err != nil {
		return "", err
	}
	if blocked {
		return "", web.NotFound(notAvailable)
	}
	return other, nil
}
