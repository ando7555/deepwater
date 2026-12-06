// Package mail sends email through Postmark, any SMTP server (for example Proton Mail) or nowhere (MAIL_PROVIDER=none).
// Mail problems are logged, never returned, so a sign-up still succeeds when email is down.
package mail

import (
	"bytes"
	"encoding/json"
	"fmt"
	"log/slog"
	"net"
	"net/http"
	"net/smtp"
	"strconv"
	"strings"
	"time"

	"github.com/ando7555/deepwater/backend-go/internal/config"
)

// Sender delivers one plain-text email (Java: interface EmailSender).
type Sender interface {
	Configured() bool
	Send(to, subject, text string)
}

// New picks the provider from settings.
func New(c config.Config) (Sender, error) {
	var s Sender
	switch strings.ToLower(strings.TrimSpace(c.MailProvider)) {
	case "postmark":
		s = &postmark{token: c.PostmarkToken, from: c.MailFrom, url: c.PostmarkURL, http: &http.Client{Timeout: 10 * time.Second}}
	case "smtp", "proton":
		s = &smtpSender{host: c.SMTPHost, port: c.SMTPPort, user: c.SMTPUser, pass: c.SMTPPassword, from: c.MailFrom}
	case "none", "":
		s = logOnly{}
	default:
		return nil, fmt.Errorf("unknown MAIL_PROVIDER %q: use postmark, smtp or none", c.MailProvider)
	}
	state := "not configured, emails are skipped"
	if s.Configured() {
		state = "configured"
	}
	slog.Info("email provider", "provider", c.MailProvider, "state", state)
	return s, nil
}

type logOnly struct{}

func (logOnly) Configured() bool { return false }
func (logOnly) Send(_, subject, _ string) {
	slog.Info("email sending is switched off (MAIL_PROVIDER=none); not sent", "subject", subject)
}

type postmark struct {
	token, from, url string
	http             *http.Client
}

func (p *postmark) Configured() bool {
	return strings.TrimSpace(p.token) != "" && strings.TrimSpace(p.from) != ""
}

func (p *postmark) Send(to, subject, text string) {
	if !p.Configured() {
		slog.Warn("Postmark is not configured (POSTMARK_SERVER_TOKEN, MAIL_FROM); no email was sent")
		return
	}
	body, _ := json.Marshal(map[string]string{"From": p.from, "To": to, "Subject": subject, "TextBody": text, "MessageStream": "outbound"})
	req, _ := http.NewRequest(http.MethodPost, p.url, bytes.NewReader(body))
	req.Header.Set("Accept", "application/json")
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("X-Postmark-Server-Token", p.token)
	resp, err := p.http.Do(req)
	if err != nil {
		slog.Warn("could not reach Postmark", "error", err)
		return
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		slog.Warn("Postmark rejected an email", "status", resp.StatusCode)
	}
}

type smtpSender struct {
	host       string
	port       int
	user, pass string
	from       string
}

func (s *smtpSender) Configured() bool {
	return s.host != "" && s.user != "" && s.pass != "" && strings.TrimSpace(s.from) != ""
}

func (s *smtpSender) Send(to, subject, text string) {
	if !s.Configured() {
		slog.Warn("SMTP is not configured (SMTP_HOST, SMTP_USERNAME, SMTP_PASSWORD, MAIL_FROM); no email was sent")
		return
	}
	addr := net.JoinHostPort(s.host, strconv.Itoa(s.port))
	msg := "From: " + s.from + "\r\nTo: " + to + "\r\nSubject: " + subject +
		"\r\nMIME-Version: 1.0\r\nContent-Type: text/plain; charset=UTF-8\r\n\r\n" + text
	// net/smtp upgrades to STARTTLS when the server offers it and refuses PLAIN auth without TLS.
	auth := smtp.PlainAuth("", s.user, s.pass, s.host)
	if err := smtp.SendMail(addr, auth, s.from, []string{to}, []byte(msg)); err != nil {
		slog.Warn("the SMTP server did not accept an email", "error", err)
	}
}
