package platform

import (
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"net/url"
	"strings"
	"time"
)

// Google runs the OAuth authorization-code flow against Google (Java: GoogleAuthService).
type Google struct {
	ClientID, ClientSecret, RedirectURI string
	HTTP                                *http.Client
	TokenURL, UserInfoURL               string
}

// GoogleUser is what Google says about the person.
type GoogleUser struct {
	Sub, Email, Name string
	EmailVerified    bool
}

func NewGoogle(id, secret, redirect string) *Google {
	return &Google{ClientID: id, ClientSecret: secret, RedirectURI: redirect, HTTP: &http.Client{Timeout: 10 * time.Second},
		TokenURL: "https://oauth2.googleapis.com/token", UserInfoURL: "https://openidconnect.googleapis.com/v1/userinfo"}
}

func (g *Google) AuthorizationURL(state string) string {
	return "https://accounts.google.com/o/oauth2/v2/auth?client_id=" + enc(g.ClientID) + "&redirect_uri=" + enc(g.RedirectURI) +
		"&response_type=code&scope=" + enc("openid email profile") + "&state=" + enc(state) + "&prompt=select_account"
}

// UsesHTTPS marks the state cookie Secure whenever Google redirects back over HTTPS.
func (g *Google) UsesHTTPS() bool { return strings.HasPrefix(g.RedirectURI, "https://") }

func (g *Google) FetchUser(ctx context.Context, code string) (*GoogleUser, error) {
	form := url.Values{"code": {code}, "client_id": {g.ClientID}, "client_secret": {g.ClientSecret},
		"redirect_uri": {g.RedirectURI}, "grant_type": {"authorization_code"}}
	req, _ := http.NewRequestWithContext(ctx, http.MethodPost, g.TokenURL, strings.NewReader(form.Encode()))
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	var token struct {
		AccessToken string `json:"access_token"`
	}
	if err := g.doJSON(req, &token); err != nil {
		return nil, fmt.Errorf("google token exchange: %w", err)
	}
	if token.AccessToken == "" {
		return nil, fmt.Errorf("google token response had no access token")
	}
	req, _ = http.NewRequestWithContext(ctx, http.MethodGet, g.UserInfoURL, nil)
	req.Header.Set("Authorization", "Bearer "+token.AccessToken)
	var u struct {
		Sub           string `json:"sub"`
		Email         string `json:"email"`
		Name          string `json:"name"`
		EmailVerified bool   `json:"email_verified"`
	}
	if err := g.doJSON(req, &u); err != nil {
		return nil, fmt.Errorf("google userinfo: %w", err)
	}
	return &GoogleUser{Sub: u.Sub, Email: u.Email, Name: u.Name, EmailVerified: u.EmailVerified}, nil
}

func (g *Google) doJSON(req *http.Request, out any) error {
	resp, err := g.HTTP.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("status %d", resp.StatusCode)
	}
	return json.NewDecoder(resp.Body).Decode(out)
}

// enc encodes like Java's URLEncoder (spaces as +).
func enc(v string) string { return url.QueryEscape(v) }
