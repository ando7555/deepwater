package amber

import (
	"context"
	"errors"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/ando7555/deepwater/backend-go/internal/platform"
	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/text"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

const (
	minAge          = 18
	passDays        = 30
	maxSuggestions  = 20
	photosConnected = "CONNECTED"
	photosMembers   = "MEMBERS"
	movedMonthsAgo  = 3
	movingAhead     = 24
	maxCityLength   = 80
)

var (
	reportReasons  = map[string]bool{"UNWANTED_MESSAGES": true, "FAKE_PROFILE": true, "FEELS_UNSAFE": true, "UNDERAGE": true, "OTHER": true}
	languageNames  = map[string]string{"da": "Danish", "de": "German", "pl": "Polish"}
	echoLevelWords = map[string]string{"new": "just starting", "some": "knows some", "comfortable": "comfortable"}
	speaksWell     = map[string]bool{"NATIVE": true, "FLUENT": true}
)

// Service is AmberService: profiles, suggestions, pass/hide, block and report. A Deepwater account has no Amber
// presence until its owner saves an Amber profile; other members address a person only by the random member id.
type Service struct {
	DB       *store.DB
	Profiles *platform.Profiles
	Photos   *platform.Photos
	// ExamLanguage gives the language code of a practice exam, or "" for one that no longer exists.
	ExamLanguage func(examID string) string
	// OnReport tells the owner a report was filed. Only the reason travels (Java: the AmberReportFiled event).
	OnReport func(reason string)
}

// Learning is one language the person learns in Deepwater, such as "B1 on a Deepwater practice exam".
type Learning struct {
	Language string `json:"language"`
	Level    string `json:"level"`
}

// ProfileInput is the join/settings form. Name, birth date, area and intro go to the shared Deepwater profile.
type ProfileInput struct {
	DisplayName      *string  `json:"displayName"`
	Age              *int     `json:"age"`
	BirthDate        *string  `json:"birthDate"`
	ConfirmAdult     *bool    `json:"confirmAdult"`
	Area             *string  `json:"area"`
	Intents          []string `json:"intents"`
	Interests        []string `json:"interests"`
	About            *string  `json:"about"`
	Visible          *bool    `json:"visible"`
	ShareLearning    *bool    `json:"shareLearning"`
	ShareLanguages   *bool    `json:"shareLanguages"`
	ShareHarbor      *bool    `json:"shareHarbor"`
	PhotosVisibility *string  `json:"photosVisibility"`
	MovingTo         *string  `json:"movingTo"`
	MovingMonth      *string  `json:"movingMonth"`
}

// MyProfile is the person's own Amber profile.
type MyProfile struct {
	Joined           bool                     `json:"joined"`
	MemberID         *string                  `json:"memberId"`
	DisplayName      *string                  `json:"displayName"`
	Age              *int                     `json:"age"`
	BirthDate        *string                  `json:"birthDate"`
	Area             *string                  `json:"area"`
	Intents          []string                 `json:"intents"`
	Interests        []string                 `json:"interests"`
	About            *string                  `json:"about"`
	Visible          bool                     `json:"visible"`
	ShareLearning    bool                     `json:"shareLearning"`
	ShareLanguages   bool                     `json:"shareLanguages"`
	ShareHarbor      bool                     `json:"shareHarbor"`
	PhotosVisibility string                   `json:"photosVisibility"`
	EchoLearning     *string                  `json:"echoLearning"`
	LearningDetails  []Learning               `json:"learningDetails"`
	Languages        []platform.KnownLanguage `json:"languages"`
	Photos           []platform.Photo         `json:"photos"`
	UsesHarbor       bool                     `json:"usesHarbor"`
	Missing          []string                 `json:"missing"`
	MovingTo         *string                  `json:"movingTo"`
	MovingMonth      *string                  `json:"movingMonth"`
}

// Card is what other members see. Optional parts are empty or null unless the person switched them on.
type Card struct {
	MemberID        string                   `json:"memberId"`
	DisplayName     *string                  `json:"displayName"`
	Age             *int                     `json:"age"`
	Area            *string                  `json:"area"`
	Intents         []string                 `json:"intents"`
	Interests       []string                 `json:"interests"`
	About           *string                  `json:"about"`
	Learning        *string                  `json:"learning"`
	LearningDetails []Learning               `json:"learningDetails"`
	Languages       []platform.KnownLanguage `json:"languages"`
	UsesHarbor      *bool                    `json:"usesHarbor"`
	PhotoIDs        []string                 `json:"photoIds"`
	PhotoCount      int                      `json:"photoCount"`
	PhotosAfterYes  bool                     `json:"photosAfterYes"`
	EmailConfirmed  bool                     `json:"emailConfirmed"`
	MovingTo        *string                  `json:"movingTo"`
	MovingMonth     *string                  `json:"movingMonth"`
}

func (c *Card) complete() bool { return c.DisplayName != nil && c.Age != nil && c.Area != nil }

// Suggestion is one person suggested, with the reasons in plain sentences.
type Suggestion struct {
	Person          *Card    `json:"person"`
	Reasons         []string `json:"reasons"`
	SharedInterests []string `json:"sharedInterests"`
}

// stored is Amber's own row. legacyAge is the typed age of the first version.
type stored struct {
	accountID, memberID                                 string
	legacyAge                                           *int
	intents                                             []Intent
	interests                                           []string
	visible, shareLearning, shareLanguages, shareHarbor bool
	photosVisibility                                    string
	movingTo, movingMonth                               *string
}

const profileColumns = `account_id, member_id, age, intents, interests, visible, share_learning, share_languages,
	share_harbor, photos_visibility, moving_to, moving_month`

func scanStored(row pgx.Row) (*stored, error) {
	var p stored
	var intentText string
	var interests *string
	if err := row.Scan(&p.accountID, &p.memberID, &p.legacyAge, &intentText, &interests, &p.visible, &p.shareLearning,
		&p.shareLanguages, &p.shareHarbor, &p.photosVisibility, &p.movingTo, &p.movingMonth); err != nil {
		return nil, err
	}
	for _, v := range strings.Split(intentText, ",") {
		if strings.TrimSpace(v) != "" {
			p.intents = append(p.intents, Intent(v))
		}
	}
	p.intents = ordered(p.intents)
	p.interests = []string{}
	if interests != nil && strings.TrimSpace(*interests) != "" {
		p.interests = strings.Split(*interests, ",")
	}
	return &p, nil
}

// find returns the Amber row, or nil when the person has not joined.
func find(ctx context.Context, q store.Q, accountID string) (*stored, error) {
	p, err := scanStored(q.QueryRow(ctx, "select "+profileColumns+" from amber_profiles where account_id=$1", accountID))
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, nil
	}
	return p, err
}

// ---------------------------------------------------------------- profile

func (s *Service) Profile(ctx context.Context, accountID string) (*MyProfile, error) {
	return s.profile(ctx, s.DB, accountID)
}

func (s *Service) profile(ctx context.Context, q store.Q, accountID string) (*MyProfile, error) {
	person, err := s.Profiles.ProfileIn(ctx, q, accountID)
	if err != nil {
		return nil, err
	}
	learning, err := s.learning(ctx, q, accountID)
	if err != nil {
		return nil, err
	}
	harbor, err := usesHarbor(ctx, q, accountID)
	if err != nil {
		return nil, err
	}
	p, err := find(ctx, q, accountID)
	if err != nil {
		return nil, err
	}
	age := person.Age
	if age == nil && p != nil {
		age = p.legacyAge
	}
	missing := []string{}
	if person.PublicName == nil {
		missing = append(missing, "the first name others see")
	}
	if age == nil {
		missing = append(missing, "your birth date")
	}
	if person.City == nil {
		missing = append(missing, "your city")
	}
	var first *string
	if len(learning) > 0 {
		first = &learning[0].Language
	}
	out := &MyProfile{DisplayName: person.PublicName, Age: age, BirthDate: person.BirthDate, Area: person.City,
		Intents: []string{}, Interests: []string{}, About: person.Bio, Visible: true, ShareLanguages: true,
		PhotosVisibility: photosConnected, EchoLearning: first, LearningDetails: learning, Languages: orEmpty(person.Languages),
		Photos: orEmpty(person.Photos), UsesHarbor: harbor, Missing: missing}
	if p != nil {
		out.Joined, out.MemberID, out.Intents, out.Interests = true, &p.memberID, names(p.intents), p.interests
		out.Visible, out.ShareLearning, out.ShareLanguages, out.ShareHarbor = p.visible, p.shareLearning, p.shareLanguages, p.shareHarbor
		out.PhotosVisibility, out.MovingTo, out.MovingMonth = p.photosVisibility, p.movingTo, p.movingMonth
	}
	return out, nil
}

// Save joins Amber or saves the settings, in one transaction like the Java @Transactional method: a rejected form
// leaves the shared Deepwater profile untouched too.
func (s *Service) Save(ctx context.Context, accountID string, in ProfileInput) (*MyProfile, error) {
	var out *MyProfile
	err := s.DB.Tx(ctx, func(q store.Q) error {
		if err := s.Profiles.UpdatePublic(ctx, q, accountID, in.DisplayName, in.BirthDate, in.Area, in.About); err != nil {
			return err
		}
		legacyAge := in.Age
		if legacyAge == nil {
			existing, err := find(ctx, q, accountID)
			if err != nil {
				return err
			}
			if existing != nil {
				legacyAge = existing.legacyAge
			}
		}
		person, err := s.Profiles.ProfileIn(ctx, q, accountID)
		if err != nil {
			return err
		}
		if err := requireJoinable(person, legacyAge, in.ConfirmAdult); err != nil {
			return err
		}
		chosen, err := parseIntents(in.Intents)
		if err != nil {
			return err
		}
		if len(chosen) == 0 {
			return web.BadRequest("Choose what you are looking for.")
		}
		interests, err := CleanInterests(in.Interests)
		if err != nil {
			return err
		}
		visible := in.Visible == nil || *in.Visible
		shareLearning := in.ShareLearning != nil && *in.ShareLearning
		shareLanguages := in.ShareLanguages == nil || *in.ShareLanguages
		shareHarbor := in.ShareHarbor != nil && *in.ShareHarbor
		photos := photosConnected
		if in.PhotosVisibility != nil {
			photos = *in.PhotosVisibility
		}
		if photos != photosConnected && photos != photosMembers {
			return web.BadRequest("Choose who can see your photos.")
		}
		movingTo, err := cleanCity(in.MovingTo)
		if err != nil {
			return err
		}
		var month *string
		if movingTo != nil {
			if month, err = movingMonth(in.MovingMonth, time.Now().UTC()); err != nil {
				return err
			}
		}
		intentText := strings.Join(names(chosen), ",")
		interestText := strings.Join(interests, ",")
		tag, err := q.Exec(ctx, `update amber_profiles set age=$1, intents=$2, interests=$3, visible=$4, share_learning=$5,
			share_languages=$6, share_harbor=$7, photos_visibility=$8, moving_to=$9, moving_month=$10,
			updated_at=current_timestamp where account_id=$11`,
			legacyAge, intentText, interestText, visible, shareLearning, shareLanguages, shareHarbor, photos, movingTo, month, accountID)
		if err != nil {
			return err
		}
		if tag.RowsAffected() == 0 {
			if _, err := q.Exec(ctx, `insert into amber_profiles(account_id,member_id,age,intents,interests,visible,share_learning,
				share_languages,share_harbor,photos_visibility,moving_to,moving_month) values($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12)`,
				accountID, web.NewUUID(), legacyAge, intentText, interestText, visible, shareLearning, shareLanguages, shareHarbor,
				photos, movingTo, month); err != nil {
				return err
			}
		}
		out, err = s.profile(ctx, q, accountID)
		return err
	})
	return out, err
}

func cleanCity(raw *string) (*string, error) {
	if raw == nil || strings.TrimSpace(*raw) == "" {
		return nil, nil
	}
	clean := spaces.ReplaceAllString(strings.TrimSpace(*raw), " ")
	if text.Len(clean) > maxCityLength {
		return nil, web.BadRequest("Keep the city under " + strconv.Itoa(maxCityLength) + " characters.")
	}
	return &clean, nil
}

var yearMonth = regexp.MustCompile(`^\d{4}-\d{2}$`)

// movingMonth accepts YYYY-MM from 3 months back (just arrived) to 24 months ahead.
func movingMonth(raw *string, now time.Time) (*string, error) {
	if raw == nil || strings.TrimSpace(*raw) == "" {
		return nil, nil
	}
	v := strings.TrimSpace(*raw)
	m, err := time.Parse("2006-01", v)
	if err != nil || !yearMonth.MatchString(v) {
		return nil, web.BadRequest("Give the month of your move as YYYY-MM.")
	}
	thisMonth := time.Date(now.Year(), now.Month(), 1, 0, 0, 0, 0, time.UTC)
	if m.Before(thisMonth.AddDate(0, -movedMonthsAgo, 0)) || m.After(thisMonth.AddDate(0, movingAhead, 0)) {
		return nil, web.BadRequest("Choose a month of moving between " + strconv.Itoa(movedMonthsAgo) + " months ago and " +
			strconv.Itoa(movingAhead) + " months from now.")
	}
	out := m.Format("2006-01")
	return &out, nil
}

func requireJoinable(person *platform.PersonProfile, legacyAge *int, confirmAdult *bool) error {
	age := person.Age
	if age == nil {
		age = legacyAge
	}
	switch {
	case person.PublicName == nil:
		return web.BadRequest("Add the first name others will see.")
	case age == nil:
		return web.BadRequest("Add your birth date. Amber is only for adults (18 or older).")
	case *age < minAge:
		return web.BadRequest("Amber is only for adults (18 or older).")
	case *age > 120:
		return web.BadRequest("Check your age.")
	case confirmAdult == nil || !*confirmAdult:
		return web.BadRequest("Confirm that you are 18 or older.")
	case person.City == nil:
		return web.BadRequest("Choose your area, at city level.")
	}
	return nil
}

// Leave removes the profile, invitations, messages, meetings and pass/hide choices. Blocks and reports stay.
func (s *Service) Leave(ctx context.Context, accountID string) error {
	return s.DB.Tx(ctx, func(q store.Q) error {
		meetings := "select m.id from amber_meetings m join amber_invitations i on i.id=m.invitation_id where i.sender_id=$1 or i.recipient_id=$1"
		for _, sql := range []string{
			"delete from amber_safety_links where meeting_id in (" + meetings + ")",
			"delete from amber_meetings where id in (" + meetings + ")",
			"delete from amber_messages where invitation_id in (select id from amber_invitations where sender_id=$1 or recipient_id=$1)",
			"delete from amber_invitations where sender_id=$1 or recipient_id=$1",
			"delete from amber_decisions where account_id=$1 or target_account_id=$1",
			"delete from amber_profiles where account_id=$1",
		} {
			if _, err := q.Exec(ctx, sql, accountID); err != nil {
				return err
			}
		}
		return nil
	})
}

// Photo returns another member's photo when the viewer may see it; anything else looks like a missing photo.
func (s *Service) Photo(ctx context.Context, viewer, memberID, photoID string) ([]byte, error) {
	if _, err := s.requireMember(ctx, viewer); err != nil {
		return nil, err
	}
	target, err := s.accountOf(ctx, memberID)
	if err != nil {
		return nil, err
	}
	if target != viewer {
		them, err := find(ctx, s.DB, target)
		if err != nil {
			return nil, err
		}
		blocked, err := s.blockedEitherWay(ctx, viewer, target)
		if err != nil {
			return nil, err
		}
		connected, err := s.connected(ctx, viewer, target)
		if err != nil {
			return nil, err
		}
		if blocked || !(connected || (them.photosVisibility == photosMembers && them.visible)) {
			return nil, web.NotFound("Photo not found.")
		}
	}
	return s.Photos.Bytes(ctx, target, photoID)
}

// ---------------------------------------------------------------- suggestions

func (s *Service) Suggestions(ctx context.Context, accountID string) ([]Suggestion, error) {
	me, err := s.requireMember(ctx, accountID)
	if err != nil {
		return nil, err
	}
	if !me.visible {
		return nil, web.Conflict("Your profile is hidden, so suggestions are paused too. Turn on \"Visible in discovery\" to see people.")
	}
	mine, err := s.facts(ctx, me, true)
	if err != nil {
		return nil, err
	}
	excluded := map[string]bool{}
	for _, sql := range []string{
		"select blocked_id from amber_blocks where blocker_id=$1",
		"select blocker_id from amber_blocks where blocked_id=$1",
		"select target_account_id from amber_decisions where account_id=$1 and (decision='HIDE' or decided_at>$2)",
		"select recipient_id from amber_invitations where sender_id=$1 and status in ('PENDING','ACCEPTED','DECLINED')",
		"select sender_id from amber_invitations where recipient_id=$1 and status in ('PENDING','ACCEPTED')",
	} {
		args := []any{accountID}
		if strings.Contains(sql, "$2") {
			args = append(args, time.Now().Add(-passDays*24*time.Hour))
		}
		ids, err := store.Strings(ctx, s.DB, sql, args...)
		if err != nil {
			return nil, err
		}
		for _, id := range ids {
			excluded[id] = true
		}
	}
	rows, err := s.DB.Query(ctx, "select "+profileColumns+" from amber_profiles where visible=true and account_id<>$1 order by updated_at desc", accountID)
	if err != nil {
		return nil, err
	}
	others, err := pgx.CollectRows(rows, func(r pgx.CollectableRow) (*stored, error) { return scanStored(r) })
	if err != nil {
		return nil, err
	}
	type ranked struct {
		person *stored
		match  *Match
	}
	var list []ranked
	for _, other := range others {
		if excluded[other.accountID] {
			continue
		}
		theirs, err := s.facts(ctx, other, false)
		if err != nil {
			return nil, err
		}
		if m := MatchOf(mine, theirs); m.Eligible() {
			list = append(list, ranked{other, m})
		}
	}
	slices.SortStableFunc(list, func(a, b ranked) int { return Compare(a.match, b.match) })
	out := []Suggestion{}
	for _, r := range list {
		if len(out) == maxSuggestions {
			break
		}
		card, err := s.card(ctx, r.person, false)
		if err != nil {
			return nil, err
		}
		if card.complete() { // people whose Deepwater profile lost a required field wait until they add it back
			out = append(out, Suggestion{card, r.match.Reasons, r.match.SharedInterests})
		}
	}
	return out, nil
}

// Decide records PASS (back after 30 days) or HIDE (never again). The other person is never told.
func (s *Service) Decide(ctx context.Context, accountID, memberID, decision string) error {
	if _, err := s.requireMember(ctx, accountID); err != nil {
		return err
	}
	target, err := s.accountOf(ctx, memberID)
	if err != nil {
		return err
	}
	if target == accountID {
		return web.BadRequest("That is your own profile.")
	}
	_, err = s.DB.Exec(ctx, `insert into amber_decisions(account_id,target_account_id,decision) values($1,$2,$3)
		on conflict (account_id,target_account_id) do update set decision=excluded.decision, decided_at=current_timestamp`,
		accountID, target, decision)
	return err
}

// ---------------------------------------------------------------- safety

// Block hides two people from each other and ends any invitation or conversation between them.
func (s *Service) Block(ctx context.Context, accountID, memberID string) error {
	return s.DB.Tx(ctx, func(q store.Q) error { return s.block(ctx, q, accountID, memberID) })
}

func (s *Service) block(ctx context.Context, q store.Q, accountID, memberID string) error {
	if _, err := s.requireMember(ctx, accountID); err != nil {
		return err
	}
	target, err := s.accountOf(ctx, memberID)
	if err != nil {
		return err
	}
	if target == accountID {
		return web.BadRequest("That is your own profile.")
	}
	if _, err := q.Exec(ctx, "insert into amber_blocks(blocker_id,blocked_id) values($1,$2) on conflict do nothing", accountID, target); err != nil {
		return err
	}
	_, err = q.Exec(ctx, `update amber_invitations set status='ENDED', ended_at=current_timestamp where status in ('PENDING','ACCEPTED')
		and ((sender_id=$1 and recipient_id=$2) or (sender_id=$2 and recipient_id=$1))`, accountID, target)
	return err
}

// Report records a report for human review and blocks the member. The reported person is never told.
func (s *Service) Report(ctx context.Context, accountID, memberID string, reason, note *string) error {
	if reason == nil || !reportReasons[*reason] {
		return web.BadRequest("Choose a reason for the report.")
	}
	var clean *string
	if note != nil && strings.TrimSpace(*note) != "" {
		v := strings.TrimSpace(*note)
		if text.Len(v) > 1000 {
			return web.BadRequest("Keep the note under 1000 characters.")
		}
		clean = &v
	}
	err := s.DB.Tx(ctx, func(q store.Q) error {
		if err := s.block(ctx, q, accountID, memberID); err != nil {
			return err
		}
		target, err := s.accountOf(ctx, memberID)
		if err != nil {
			return err
		}
		_, err = q.Exec(ctx, "insert into amber_reports(id,reporter_id,reported_id,reason,note) values($1,$2,$3,$4,$5)",
			web.NewUUID(), accountID, target, *reason, clean)
		return err
	})
	if err == nil && s.OnReport != nil {
		s.OnReport(*reason) // after commit, like @TransactionalEventListener
	}
	return err
}

// ---------------------------------------------------------------- shared with connections and meetings

func (s *Service) requireMember(ctx context.Context, accountID string) (*stored, error) {
	p, err := find(ctx, s.DB, accountID)
	if err == nil && p == nil {
		err = web.Conflict("Create your Amber profile first.")
	}
	return p, err
}

// accountOf gives the same answer for unknown and blocked members, so a block cannot be detected by probing.
func (s *Service) accountOf(ctx context.Context, memberID string) (string, error) {
	ids, err := store.Strings(ctx, s.DB, "select account_id from amber_profiles where member_id=$1", memberID)
	if err != nil {
		return "", err
	}
	if len(ids) == 0 {
		return "", web.NotFound("This person is not available.")
	}
	return ids[0], nil
}

func (s *Service) blockedEitherWay(ctx context.Context, a, b string) (bool, error) {
	n, err := store.Count(ctx, s.DB, `select count(*) from amber_blocks where (blocker_id=$1 and blocked_id=$2)
		or (blocker_id=$2 and blocked_id=$1)`, a, b)
	return n > 0, err
}

func (s *Service) connected(ctx context.Context, a, b string) (bool, error) {
	n, err := store.Count(ctx, s.DB, `select count(*) from amber_invitations where status='ACCEPTED' and
		((sender_id=$1 and recipient_id=$2) or (sender_id=$2 and recipient_id=$1))`, a, b)
	return n > 0, err
}

// cardOf is what the viewer sees of this member (nil when they left Amber); connected unlocks photos.
func (s *Service) cardOf(ctx context.Context, accountID string, connected bool) (*Card, error) {
	p, err := find(ctx, s.DB, accountID)
	if err != nil || p == nil {
		return nil, err
	}
	return s.card(ctx, p, connected)
}

func (s *Service) matchBetween(ctx context.Context, viewer, other string) (*Match, error) {
	me, err := s.requireMember(ctx, viewer)
	if err != nil {
		return nil, err
	}
	them, err := find(ctx, s.DB, other)
	if err != nil || them == nil {
		return nil, err
	}
	mine, err := s.facts(ctx, me, true)
	if err != nil {
		return nil, err
	}
	theirs, err := s.facts(ctx, them, false)
	if err != nil {
		return nil, err
	}
	return MatchOf(mine, theirs), nil
}

// ---------------------------------------------------------------- helpers

func (s *Service) card(ctx context.Context, p *stored, connected bool) (*Card, error) {
	person, err := s.Profiles.Profile(ctx, p.accountID)
	if err != nil {
		return nil, err
	}
	age := person.Age
	if age == nil {
		age = p.legacyAge
	}
	learning := []Learning{}
	if p.shareLearning {
		if learning, err = s.learning(ctx, s.DB, p.accountID); err != nil {
			return nil, err
		}
	}
	ids := []string{}
	for _, ph := range person.Photos {
		ids = append(ids, ph.ID)
	}
	show := connected || p.photosVisibility == photosMembers
	c := &Card{MemberID: p.memberID, DisplayName: person.PublicName, Age: age, Area: person.City, Intents: names(p.intents),
		Interests: p.interests, About: person.Bio, LearningDetails: learning, Languages: []platform.KnownLanguage{},
		PhotoIDs: []string{}, PhotoCount: len(ids), PhotosAfterYes: !show && len(ids) > 0, EmailConfirmed: person.EmailVerified,
		MovingTo: p.movingTo, MovingMonth: p.movingMonth}
	if len(learning) > 0 {
		c.Learning = &learning[0].Language
	}
	if p.shareLanguages {
		c.Languages = orEmpty(person.Languages)
	}
	if p.shareHarbor {
		h, err := usesHarbor(ctx, s.DB, p.accountID)
		if err != nil {
			return nil, err
		}
		c.UsesHarbor = &h
	}
	if show {
		c.PhotoIDs = ids
	}
	return c, nil
}

// facts: the viewer's own languages always count for their own view; another person's only if they switched them on.
func (s *Service) facts(ctx context.Context, p *stored, viewer bool) (Facts, error) {
	person, err := s.Profiles.Profile(ctx, p.accountID)
	if err != nil {
		return Facts{}, err
	}
	f := Facts{Intents: p.intents, Area: text.Deref(person.City), Interests: p.interests, LearningShared: p.shareLearning,
		MovingTo: text.Deref(p.movingTo)}
	if viewer || p.shareLearning {
		learning, err := s.learning(ctx, s.DB, p.accountID)
		if err != nil {
			return Facts{}, err
		}
		for _, l := range learning {
			f.Learning = append(f.Learning, l.Language)
		}
	}
	if viewer || p.shareLanguages {
		for _, l := range person.Languages {
			if speaksWell[l.Level] {
				f.Speaks = append(f.Speaks, l.Language)
			}
		}
	}
	return f, nil
}

// learning: the Echo course language with the person's own level, then every practice exam language with the
// latest estimate (which replaces the own level). Insertion order is kept, like Java's LinkedHashMap.
func (s *Service) learning(ctx context.Context, q store.Q, accountID string) ([]Learning, error) {
	var order []string
	levels := map[string]string{}
	put := func(name, level string) {
		if _, ok := levels[name]; !ok {
			order = append(order, name)
		}
		levels[name] = level
	}
	rows, err := store.Maps(ctx, q, "select language_code, self_reported_level from echo_learner_profiles where account_id=$1", accountID)
	if err != nil {
		return nil, err
	}
	for _, row := range rows {
		code, _ := row["language_code"].(string)
		if name, ok := languageNames[code]; ok {
			level, _ := row["self_reported_level"].(string)
			words, ok := echoLevelWords[level]
			if !ok {
				words = "learning"
			}
			put(name, words+" (own estimate)")
		}
	}
	attempts, err := store.Maps(ctx, q, "select exam_id, level_estimate from exam_attempts where account_id=$1 order by created_at desc", accountID)
	if err != nil {
		return nil, err
	}
	seen := map[string]bool{}
	for _, row := range attempts {
		examID, _ := row["exam_id"].(string)
		if seen[examID] {
			continue
		}
		seen[examID] = true
		if s.ExamLanguage == nil {
			continue
		}
		if name, ok := languageNames[s.ExamLanguage(examID)]; ok {
			estimate, _ := row["level_estimate"].(string)
			put(name, estimate+" on a Deepwater practice exam")
		}
	}
	out := make([]Learning, 0, len(order))
	for _, name := range order {
		out = append(out, Learning{name, levels[name]})
	}
	return out, nil
}

func usesHarbor(ctx context.Context, q store.Q, accountID string) (bool, error) {
	n, err := store.Count(ctx, q, "select count(*) from harbor_profiles where account_id=$1", accountID)
	return n > 0, err
}

func parseIntents(raw []string) ([]Intent, error) {
	var out []Intent
	for _, v := range raw {
		if !slices.Contains(intents, Intent(v)) {
			return nil, web.BadRequest("Unknown choice for what you are looking for.")
		}
		if !slices.Contains(out, Intent(v)) {
			out = append(out, Intent(v))
		}
	}
	return ordered(out), nil
}

// ordered sorts intents in enum order, as an EnumSet would.
func ordered(in []Intent) []Intent {
	slices.SortFunc(in, func(a, b Intent) int { return slices.Index(intents, a) - slices.Index(intents, b) })
	return in
}

func names(in []Intent) []string {
	out := make([]string, len(in))
	for i, v := range in {
		out[i] = string(v)
	}
	return out
}

func orEmpty[T any](s []T) []T {
	if s == nil {
		return []T{}
	}
	return s
}

// trim is Java's String.strip().
func trim(s string) string { return strings.TrimSpace(s) }

// orNotFound turns "no row" into a 404 with the given text and passes other errors through.
func orNotFound(err error, detail string) error {
	if errors.Is(err, pgx.ErrNoRows) {
		return web.NotFound(detail)
	}
	return err
}
