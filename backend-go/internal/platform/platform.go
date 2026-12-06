// Package platform owns Deepwater accounts: sign-up, sign-in (password and Google), sessions, email verification,
// the one shared profile with photos, data export and account deletion.
package platform

import (
	"context"
	"errors"
	"regexp"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"
	"golang.org/x/crypto/bcrypt"

	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/text"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// Session is what sign-up, sign-in and the Google code exchange return. EmailVerified stays the text
// "true"/"false" because that is the web app's existing contract.
type Session struct {
	Token         string `json:"token"`
	Name          string `json:"name"`
	Email         string `json:"email"`
	AccountID     string `json:"accountId"`
	Role          string `json:"role"`
	EmailVerified string `json:"emailVerified"`
}

// Service is PlatformService: accounts and sessions.
type Service struct {
	DB           *store.DB
	TeacherEmail string
	OwnerEmail   string
	Throttle     *LoginThrottle
	// OnRegistered runs after a new account is committed ("password" or "google"); may be nil.
	OnRegistered func(method string)
}

var emailPattern = regexp.MustCompile(`^[^\s@]+@(?:[^\s@.]+\.)+[^\s@.]+$`)

const sessionTTL = 7 * 24 * time.Hour

// Register creates a password account and signs it in.
func (s *Service) Register(ctx context.Context, name, email, password string) (*Session, error) {
	if strings.TrimSpace(name) == "" || text.Len(name) > 160 || !emailPattern.MatchString(email) || len(email) > 320 ||
		text.Len(password) < 12 || text.Len(password) > 72 {
		return nil, web.BadRequest("Enter a name, valid email, and password of 12 to 72 characters.")
	}
	hash, err := bcrypt.GenerateFromPassword([]byte(password), 10)
	if err != nil {
		return nil, err
	}
	id := web.NewUUID()
	name, email = strings.TrimSpace(name), strings.ToLower(strings.TrimSpace(email))
	_, err = s.DB.Exec(ctx, "insert into accounts(id,name,email,password_hash) values($1,$2,$3,$4)", id, name, email, string(hash))
	if store.IsUniqueViolation(err) {
		return nil, web.Conflict("Email is already registered.")
	}
	if err != nil {
		return nil, err
	}
	if s.OnRegistered != nil {
		s.OnRegistered("password")
	}
	return s.session(ctx, id, name, email)
}

// Login checks a password, with at most 5 failures per email in 15 minutes.
func (s *Service) Login(ctx context.Context, email, password *string) (*Session, error) {
	if email == nil || password == nil {
		return nil, web.Unauthorized()
	}
	normalized := strings.ToLower(strings.TrimSpace(*email))
	if s.Throttle.Blocked(normalized) {
		return nil, web.TooMany("Too many sign-in attempts. Wait 15 minutes and try again.")
	}
	var id, name, mail string
	var hash *string
	err := s.DB.QueryRow(ctx, "select id,name,email,password_hash from accounts where email=$1", normalized).
		Scan(&id, &name, &mail, &hash)
	if errors.Is(err, pgx.ErrNoRows) || (err == nil && (hash == nil || bcrypt.CompareHashAndPassword([]byte(*hash), []byte(*password)) != nil)) {
		s.Throttle.Failure(normalized)
		return nil, web.Unauthorized()
	}
	if err != nil {
		return nil, err
	}
	s.Throttle.Success(normalized)
	return s.session(ctx, id, name, mail)
}

// LoginOrRegisterWithGoogle finds the account for a verified Google identity, linking it by email or creating it.
func (s *Service) LoginOrRegisterWithGoogle(ctx context.Context, sub, email, name string) (string, error) {
	created := false
	var accountID string
	err := s.DB.Tx(ctx, func(q store.Q) error {
		ids, err := store.Strings(ctx, q, "select id from accounts where google_sub=$1", sub)
		if err != nil || len(ids) > 0 {
			if len(ids) > 0 {
				accountID = ids[0]
			}
			return err
		}
		normalized := strings.ToLower(strings.TrimSpace(email))
		ids, err = store.Strings(ctx, q, "select id from accounts where email=$1", normalized)
		if err != nil {
			return err
		}
		if len(ids) > 0 {
			// Google verified this email. If the password account never confirmed it, whoever set that password may
			// not own the address: linking removes the password and ends its sessions.
			accountID = ids[0]
			tag, err := q.Exec(ctx, "update accounts set google_sub=$1, password_hash=null, email_verified=true where id=$2 and google_sub is null and email_verified=false", sub, accountID)
			if err != nil {
				return err
			}
			if tag.RowsAffected() == 1 {
				_, err = q.Exec(ctx, "delete from user_sessions where account_id=$1", accountID)
			} else {
				_, err = q.Exec(ctx, "update accounts set google_sub=$1 where id=$2 and google_sub is null", sub, accountID)
			}
			return err
		}
		display := strings.TrimSpace(name)
		if display == "" {
			display = normalized[:strings.Index(normalized, "@")]
		}
		if r := []rune(display); len(r) > 160 {
			display = string(r[:160])
		}
		accountID = web.NewUUID()
		created = true
		_, err = q.Exec(ctx, "insert into accounts(id,name,email,google_sub,email_verified) values($1,$2,$3,$4,true)", accountID, display, normalized, sub)
		return err
	})
	if err == nil && created && s.OnRegistered != nil {
		s.OnRegistered("google")
	}
	return accountID, err
}

// IssueLoginCode makes a single-use code, valid for one minute, that the frontend exchanges after the Google redirect.
func (s *Service) IssueLoginCode(ctx context.Context, accountID string) (string, error) {
	if _, err := s.DB.Exec(ctx, "delete from oauth_login_codes where expires_at<$1", time.Now()); err != nil {
		return "", err
	}
	code := web.NewUUID()
	_, err := s.DB.Exec(ctx, "insert into oauth_login_codes(code,account_id,expires_at) values($1,$2,$3)", code, accountID, time.Now().Add(time.Minute))
	return code, err
}

// RedeemLoginCode exchanges a one-time code for a session.
func (s *Service) RedeemLoginCode(ctx context.Context, code *string) (*Session, error) {
	if code == nil {
		return nil, web.Unauthorized()
	}
	ids, err := store.Strings(ctx, s.DB, "select account_id from oauth_login_codes where code=$1 and expires_at>$2", *code, time.Now())
	if err != nil {
		return nil, err
	}
	if len(ids) == 0 {
		return nil, web.Unauthorized()
	}
	tag, err := s.DB.Exec(ctx, "delete from oauth_login_codes where code=$1", *code)
	if err != nil {
		return nil, err
	}
	if tag.RowsAffected() != 1 {
		return nil, web.Unauthorized()
	}
	var name, email string
	if err := s.DB.QueryRow(ctx, "select name,email from accounts where id=$1", ids[0]).Scan(&name, &email); err != nil {
		return nil, err
	}
	return s.session(ctx, ids[0], name, email)
}

// accountTables are deleted by account_id when an account is deleted, children first.
var accountTables = []string{
	"writing_pages", "writing_submissions", "assistant_consents", "amber_profiles", "exam_attempts",
	"harbor_move_steps", "harbor_move_plans", "harbor_applications", "harbor_profiles", "person_photos",
	"person_languages", "person_profiles", "echo_cards", "echo_audio_attempts", "echo_attempts",
	"echo_skill_states", "echo_learner_profiles", "oauth_login_codes", "email_verification_tokens", "user_sessions",
}

// DeleteAccount permanently deletes the account after the person retypes their email. Only a random account id
// stays behind, in the audit log, to record that the deletion happened.
func (s *Service) DeleteAccount(ctx context.Context, accountID string, confirmEmail *string) error {
	return s.DB.Tx(ctx, func(q store.Q) error {
		var email string
		if err := q.QueryRow(ctx, "select email from accounts where id=$1", accountID).Scan(&email); err != nil {
			return err
		}
		if confirmEmail == nil || !strings.EqualFold(email, strings.TrimSpace(*confirmEmail)) {
			return web.BadRequest("Type your account email to confirm deletion.")
		}
		if matches(s.TeacherEmail, email) {
			return web.Conflict("The teacher account owns published lessons and cannot be deleted here.")
		}
		meetings := "select m.id from amber_meetings m join amber_invitations i on i.id=m.invitation_id where i.sender_id=$1 or i.recipient_id=$1"
		stmts := []string{
			"update echo_lessons set created_by=null where created_by=$1",
			"update echo_lessons set approved_by=null where approved_by=$1",
			"delete from amber_safety_links where meeting_id in (" + meetings + ")",
			"delete from amber_meetings where id in (" + meetings + ")",
			"delete from amber_messages where invitation_id in (select id from amber_invitations where sender_id=$1 or recipient_id=$1)",
			"delete from amber_invitations where sender_id=$1 or recipient_id=$1",
			"delete from amber_decisions where account_id=$1 or target_account_id=$1",
			"delete from amber_blocks where blocker_id=$1 or blocked_id=$1",
			"delete from amber_reports where reporter_id=$1",
		}
		for _, t := range accountTables {
			stmts = append(stmts, "delete from "+t+" where account_id=$1")
		}
		stmts = append(stmts, "delete from accounts where id=$1")
		for _, sql := range stmts {
			if _, err := q.Exec(ctx, sql, accountID); err != nil {
				return err
			}
		}
		_, err := q.Exec(ctx, "insert into audit_events(id,event_type,aggregate_id) values($1,'ACCOUNT_DELETED',$2)", web.NewUUID(), accountID)
		return err
	})
}

// AccountID returns the account of a valid bearer token, or "".
func (s *Service) AccountID(ctx context.Context, authorization string) string {
	token := web.BearerToken(authorization)
	if token == "" {
		return ""
	}
	var id string
	if err := s.DB.QueryRow(ctx, "select account_id from user_sessions where token=$1 and expires_at>$2", token, time.Now()).Scan(&id); err != nil {
		return ""
	}
	return id
}

// Resolve is the web.Resolver: account id plus roles from the configured teacher and owner emails.
func (s *Service) Resolve(ctx context.Context, authorization string) *web.Account {
	id := s.AccountID(ctx, authorization)
	if id == "" {
		return nil
	}
	var email string
	if err := s.DB.QueryRow(ctx, "select email from accounts where id=$1", id).Scan(&email); err != nil {
		return nil
	}
	roles := map[web.Role]bool{web.Learner: true}
	if matches(s.TeacherEmail, email) {
		roles[web.Teacher] = true
	}
	if matches(s.OwnerEmail, email) {
		roles[web.Owner] = true
	}
	return &web.Account{ID: id, Roles: roles}
}

// Role is "TEACHER" for the configured teacher account, otherwise "LEARNER".
func (s *Service) Role(ctx context.Context, accountID string) string {
	if accountID == "" || strings.TrimSpace(s.TeacherEmail) == "" {
		return "LEARNER"
	}
	var email string
	if err := s.DB.QueryRow(ctx, "select email from accounts where id=$1", accountID).Scan(&email); err != nil {
		return "LEARNER"
	}
	if matches(s.TeacherEmail, email) {
		return "TEACHER"
	}
	return "LEARNER"
}

func matches(configured, email string) bool {
	c := strings.TrimSpace(configured)
	return c != "" && strings.EqualFold(email, c)
}

func (s *Service) session(ctx context.Context, id, name, email string) (*Session, error) {
	token := web.NewUUID()
	if _, err := s.DB.Exec(ctx, "insert into user_sessions(token,account_id,expires_at) values($1,$2,$3)", token, id, time.Now().Add(sessionTTL)); err != nil {
		return nil, err
	}
	var verified bool
	if err := s.DB.QueryRow(ctx, "select email_verified from accounts where id=$1", id).Scan(&verified); err != nil {
		return nil, err
	}
	v := "false"
	if verified {
		v = "true"
	}
	return &Session{Token: token, Name: name, Email: email, AccountID: id, Role: s.Role(ctx, id), EmailVerified: v}, nil
}
