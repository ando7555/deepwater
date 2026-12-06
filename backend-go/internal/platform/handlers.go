package platform

import (
	"crypto/subtle"
	"io"
	"log/slog"
	"net/http"
	"net/url"
	"strings"
	"time"

	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// Handlers are the REST endpoints under /api/v1/auth and /api/v1/account (Java: AuthController, AccountController).
type Handlers struct {
	Platform        *Service
	Google          *Google
	Verification    *Verification
	Profiles        *Profiles
	Photos          *Photos
	Accounts        *Accounts
	FrontendURL     string
	StateCookiePath string
}

const stateCookie = "dw_oauth_state"

// Routes registers the endpoints. Go 1.22+ patterns carry the method and {path} variables, like @GetMapping.
func (h *Handlers) Routes(mux *http.ServeMux) {
	mux.Handle("POST /api/v1/auth/register", web.Handle(h.register))
	mux.Handle("POST /api/v1/auth/verify-email", web.Handle(h.verifyEmail))
	mux.Handle("POST /api/v1/auth/verify-email/resend", web.Handle(h.resend))
	mux.Handle("POST /api/v1/auth/login", web.Handle(h.login))
	mux.Handle("DELETE /api/v1/auth/account", web.Handle(h.deleteAccount))
	mux.Handle("GET /api/v1/auth/google", web.Handle(h.googleStart))
	mux.Handle("GET /api/v1/auth/google/callback", web.Handle(h.googleCallback))
	mux.Handle("POST /api/v1/auth/google/exchange", web.Handle(h.googleExchange))

	mux.Handle("GET /api/v1/account/photos", web.Handle(h.photos))
	mux.Handle("POST /api/v1/account/photos", web.Handle(h.upload))
	mux.Handle("DELETE /api/v1/account/photos/{id}", web.Handle(h.removePhoto))
	mux.Handle("POST /api/v1/account/photos/{id}/first", web.Handle(h.makeFirst))
	mux.Handle("GET /api/v1/account/photos/{id}", web.Handle(h.photo))
	mux.Handle("GET /api/v1/account/export", web.Handle(h.export))
	mux.Handle("POST /api/v1/account/sign-out-everywhere", web.Handle(h.signOutEverywhere))
}

type credentials struct {
	Name     string  `json:"name"`
	Email    string  `json:"email"`
	Password string  `json:"password"`
	Phone    *string `json:"phone"`
}

func (h *Handlers) register(w http.ResponseWriter, r *http.Request) error {
	var body credentials
	if err := web.Decode(r, &body); err != nil {
		return err
	}
	phone, err := NormalizePhone(body.Phone)
	if err != nil {
		return err
	}
	s, err := h.Platform.Register(r.Context(), body.Name, body.Email, body.Password)
	if err != nil {
		return err
	}
	if err := h.Profiles.SavePhone(r.Context(), s.AccountID, phone); err != nil {
		return err
	}
	if err := h.Verification.Send(r.Context(), s.AccountID); err != nil {
		slog.WarnContext(r.Context(), "verification email not prepared", "error", err)
	}
	return web.JSON(w, s)
}

func (h *Handlers) verifyEmail(w http.ResponseWriter, r *http.Request) error {
	var body struct {
		Token *string `json:"token"`
	}
	if err := web.Decode(r, &body); err != nil {
		return err
	}
	if err := h.Verification.Verify(r.Context(), body.Token); err != nil {
		return err
	}
	return web.JSON(w, map[string]bool{"emailVerified": true})
}

func (h *Handlers) resend(w http.ResponseWriter, r *http.Request) error {
	id := h.Platform.AccountID(r.Context(), r.Header.Get("Authorization"))
	if id == "" {
		return web.Unauthorized()
	}
	if err := h.Verification.Resend(r.Context(), id); err != nil {
		return err
	}
	w.WriteHeader(http.StatusAccepted)
	return nil
}

func (h *Handlers) login(w http.ResponseWriter, r *http.Request) error {
	var body struct {
		Email    *string `json:"email"`
		Password *string `json:"password"`
	}
	if err := web.Decode(r, &body); err != nil {
		return err
	}
	s, err := h.Platform.Login(r.Context(), body.Email, body.Password)
	if err != nil {
		return err
	}
	return web.JSON(w, s)
}

func (h *Handlers) deleteAccount(w http.ResponseWriter, r *http.Request) error {
	id := h.Platform.AccountID(r.Context(), r.Header.Get("Authorization"))
	if id == "" {
		return web.Unauthorized()
	}
	var body struct {
		ConfirmEmail *string `json:"confirmEmail"`
	}
	if err := web.Decode(r, &body); err != nil {
		return err
	}
	if err := h.Platform.DeleteAccount(r.Context(), id, body.ConfirmEmail); err != nil {
		return err
	}
	return web.NoContent(w)
}

func (h *Handlers) googleStart(w http.ResponseWriter, r *http.Request) error {
	state := web.NewUUID()
	http.SetCookie(w, h.cookie(state, 600))
	http.Redirect(w, r, h.Google.AuthorizationURL(state), http.StatusFound)
	return nil
}

// googleCallback: Google redirects here; the browser goes back to the frontend with a one-time code, never a token.
func (h *Handlers) googleCallback(w http.ResponseWriter, r *http.Request) error {
	http.SetCookie(w, h.cookie("", 0))
	q := r.URL.Query()
	code, state, oauthErr := q.Get("code"), q.Get("state"), q.Has("error")
	if oauthErr || code == "" || !h.stateMatches(state, r) {
		reason := "failed"
		if oauthErr {
			reason = "cancelled"
		}
		h.frontendRedirect(w, r, "login_error", reason)
		return nil
	}
	user, err := h.Google.FetchUser(r.Context(), code)
	if err != nil {
		slog.WarnContext(r.Context(), "Google sign-in failed", "error", err)
		h.frontendRedirect(w, r, "login_error", "failed")
		return nil
	}
	if !user.EmailVerified || user.Sub == "" || user.Email == "" {
		h.frontendRedirect(w, r, "login_error", "unverified")
		return nil
	}
	id, err := h.Platform.LoginOrRegisterWithGoogle(r.Context(), user.Sub, user.Email, user.Name)
	if err == nil {
		var loginCode string
		if loginCode, err = h.Platform.IssueLoginCode(r.Context(), id); err == nil {
			h.frontendRedirect(w, r, "login_code", loginCode)
			return nil
		}
	}
	slog.WarnContext(r.Context(), "Google sign-in failed", "error", err)
	h.frontendRedirect(w, r, "login_error", "failed")
	return nil
}

func (h *Handlers) googleExchange(w http.ResponseWriter, r *http.Request) error {
	var body struct {
		Code *string `json:"code"`
	}
	if err := web.Decode(r, &body); err != nil {
		return err
	}
	s, err := h.Platform.RedeemLoginCode(r.Context(), body.Code)
	if err != nil {
		return err
	}
	return web.JSON(w, s)
}

func (h *Handlers) stateMatches(state string, r *http.Request) bool {
	if state == "" {
		return false
	}
	for _, c := range r.Cookies() {
		if c.Name == stateCookie && subtle.ConstantTimeCompare([]byte(c.Value), []byte(state)) == 1 {
			return true
		}
	}
	return false
}

func (h *Handlers) cookie(value string, maxAge int) *http.Cookie {
	c := &http.Cookie{Name: stateCookie, Value: value, Path: h.StateCookiePath, HttpOnly: true, Secure: h.Google.UsesHTTPS(),
		SameSite: http.SameSiteLaxMode, MaxAge: maxAge}
	if maxAge == 0 {
		c.MaxAge = -1 // Max-Age=0: delete now
		c.Expires = time.Unix(0, 0)
	} else {
		c.Expires = time.Now().Add(time.Duration(maxAge) * time.Second)
	}
	return c
}

func (h *Handlers) frontendRedirect(w http.ResponseWriter, r *http.Request, param, value string) {
	http.Redirect(w, r, strings.TrimRight(h.FrontendURL, "/")+"/?"+param+"="+url.QueryEscape(value), http.StatusFound)
}

// ---- /api/v1/account ----

func (h *Handlers) photos(w http.ResponseWriter, r *http.Request) error {
	list, err := h.Photos.List(r.Context(), web.Me(r).ID)
	if err != nil {
		return err
	}
	return web.JSON(w, list)
}

const maxPhotoBytes = 5 << 20

func (h *Handlers) upload(w http.ResponseWriter, r *http.Request) error {
	data, err := FormFile(r, "photo", 8<<20)
	if err != nil {
		return err
	}
	if len(data) > maxPhotoBytes {
		return web.Errorf(http.StatusRequestEntityTooLarge, "The photo must be 5 MB or smaller.")
	}
	photo, err := h.Photos.Add(r.Context(), web.Me(r).ID, data)
	if err != nil {
		return err
	}
	return web.JSON(w, photo)
}

// FormFile reads one multipart file part (Java: @RequestPart MultipartFile). A missing part is a 400.
func FormFile(r *http.Request, field string, limit int64) ([]byte, error) {
	r.Body = http.MaxBytesReader(nil, r.Body, limit)
	if err := r.ParseMultipartForm(limit); err != nil {
		if strings.Contains(err.Error(), "too large") {
			return nil, web.Errorf(http.StatusRequestEntityTooLarge, "Maximum upload size exceeded")
		}
		return nil, web.BadRequest("Required part '" + field + "' is not present.")
	}
	f, _, err := r.FormFile(field)
	if err != nil {
		return nil, web.BadRequest("Required part '" + field + "' is not present.")
	}
	defer f.Close()
	return io.ReadAll(f)
}

func (h *Handlers) removePhoto(w http.ResponseWriter, r *http.Request) error {
	if err := h.Photos.Remove(r.Context(), web.Me(r).ID, r.PathValue("id")); err != nil {
		return err
	}
	return web.NoContent(w)
}

func (h *Handlers) makeFirst(w http.ResponseWriter, r *http.Request) error {
	if err := h.Photos.MakeFirst(r.Context(), web.Me(r).ID, r.PathValue("id")); err != nil {
		return err
	}
	return web.NoContent(w)
}

func (h *Handlers) photo(w http.ResponseWriter, r *http.Request) error {
	b, err := h.Photos.Bytes(r.Context(), web.Me(r).ID, r.PathValue("id"))
	if err != nil {
		return err
	}
	return web.PrivateJPEG(w, b)
}

func (h *Handlers) export(w http.ResponseWriter, r *http.Request) error {
	data, err := h.Accounts.Export(r.Context(), web.Me(r).ID)
	if err != nil {
		return err
	}
	w.Header().Set("Content-Disposition", `attachment; filename="deepwater-data-`+time.Now().UTC().Format("2006-01-02")+`.json"`)
	w.Header().Set("Cache-Control", "no-store")
	return web.JSON(w, data)
}

func (h *Handlers) signOutEverywhere(w http.ResponseWriter, r *http.Request) error {
	n, err := h.Accounts.SignOutEverywhere(r.Context(), web.Me(r).ID)
	if err != nil {
		return err
	}
	return web.JSON(w, map[string]int{"sessionsEnded": n})
}
