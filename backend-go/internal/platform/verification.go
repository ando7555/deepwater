package platform

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"strings"
	"time"

	"github.com/ando7555/deepwater/backend-go/internal/mail"
	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// Verification issues single-use, 24-hour email links. Only a SHA-256 hash of each token is stored.
type Verification struct {
	DB          *store.DB
	Mail        mail.Sender
	FrontendURL string
}

// Send creates a fresh link and emails it. Mail problems never fail the caller.
func (v *Verification) Send(ctx context.Context, accountID string) error {
	var name, email string
	var verified bool
	if err := v.DB.QueryRow(ctx, "select name,email,email_verified from accounts where id=$1", accountID).Scan(&name, &email, &verified); err != nil {
		return err
	}
	if verified {
		return nil
	}
	b := make([]byte, 32)
	_, _ = rand.Read(b)
	token := base64.RawURLEncoding.EncodeToString(b)
	if _, err := v.DB.Exec(ctx, "delete from email_verification_tokens where account_id=$1", accountID); err != nil {
		return err
	}
	if _, err := v.DB.Exec(ctx, "insert into email_verification_tokens(token_hash,account_id,expires_at) values($1,$2,$3)",
		HashToken(token), accountID, time.Now().Add(24*time.Hour)); err != nil {
		return err
	}
	link := strings.TrimRight(v.FrontendURL, "/") + "/?verify_email=" + token
	body := "Hi " + name + ",\n\nConfirm your email address for Deepwater Echo by opening this link:\n\n" + link +
		"\n\nThe link works once and expires in 24 hours. If you did not sign up, you can ignore this email.\n"
	v.Mail.Send(email, "Confirm your email for Deepwater Echo", body)
	return nil
}

// Resend sends a new link at most once a minute.
func (v *Verification) Resend(ctx context.Context, accountID string) error {
	n, err := store.Count(ctx, v.DB, "select count(*) from email_verification_tokens where account_id=$1 and created_at>$2", accountID, time.Now().Add(-time.Minute))
	if err != nil {
		return err
	}
	if n > 0 {
		return web.TooMany("A link was just sent. Check your inbox, or try again in a minute.")
	}
	return v.Send(ctx, accountID)
}

// Verify confirms the address behind a token.
func (v *Verification) Verify(ctx context.Context, token *string) error {
	invalid := web.BadRequest("This confirmation link is invalid or has expired. Request a new one.")
	if token == nil || strings.TrimSpace(*token) == "" {
		return invalid
	}
	return v.DB.Tx(ctx, func(q store.Q) error {
		ids, err := store.Strings(ctx, q, "select account_id from email_verification_tokens where token_hash=$1 and expires_at>$2", HashToken(*token), time.Now())
		if err != nil {
			return err
		}
		if len(ids) == 0 {
			return invalid
		}
		if _, err := q.Exec(ctx, "delete from email_verification_tokens where account_id=$1", ids[0]); err != nil {
			return err
		}
		_, err = q.Exec(ctx, "update accounts set email_verified=true where id=$1", ids[0])
		return err
	})
}

// HashToken is lowercase hex SHA-256, the same as Java's HexFormat output.
func HashToken(token string) string {
	sum := sha256.Sum256([]byte(token))
	return hex.EncodeToString(sum[:])
}
