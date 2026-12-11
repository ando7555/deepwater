// Package web is the HTTP plumbing every module shares: one error shape (RFC 9457 problem details with the
// request id), a request id per call, CORS, JSON helpers and the signed-in account in the request context.
//
// Java equivalents: ProblemDetailsAdvice, RequestIdFilter, SecurityConfiguration, SessionTokenFilter and
// Spring MVC's @RequestBody/@ResponseBody conversion. In Go these are a few small functions around net/http.
package web

import (
	"context"
	"crypto/rand"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"regexp"
	"strings"
)

// Error is an expected failure with an HTTP status and a message for the person, like Spring's
// ResponseStatusException. Handlers return it; Handle turns it into a problem detail.
type Error struct {
	Status int
	Detail string
}

func (e *Error) Error() string { return fmt.Sprintf("%d %s", e.Status, e.Detail) }

// Errorf builds an Error. Use the helpers below for the common statuses.
func Errorf(status int, format string, args ...any) *Error {
	return &Error{Status: status, Detail: fmt.Sprintf(format, args...)}
}

func BadRequest(detail string) *Error  { return &Error{http.StatusBadRequest, detail} }
func NotFound(detail string) *Error    { return &Error{http.StatusNotFound, detail} }
func Conflict(detail string) *Error    { return &Error{http.StatusConflict, detail} }
func Forbidden(detail string) *Error   { return &Error{http.StatusForbidden, detail} }
func Unauthorized() *Error             { return &Error{http.StatusUnauthorized, "Sign in to continue."} }
func TooMany(detail string) *Error     { return &Error{http.StatusTooManyRequests, detail} }
func Unavailable(detail string) *Error { return &Error{http.StatusServiceUnavailable, detail} }

// HandlerFunc is a handler that may fail. Returning an error instead of writing it keeps every error in one shape.
type HandlerFunc func(w http.ResponseWriter, r *http.Request) error

// Handle adapts a HandlerFunc to http.Handler and writes any returned error as a problem detail.
func Handle(fn HandlerFunc) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if err := fn(w, r); err != nil {
			WriteError(w, r, err)
		}
	})
}

// WriteError writes err as an RFC 9457 problem detail. Unknown errors become a 500 that reveals nothing; the cause
// goes to the log under the request id.
func WriteError(w http.ResponseWriter, r *http.Request, err error) {
	var e *Error
	if !errors.As(err, &e) {
		slog.ErrorContext(r.Context(), "unhandled error", "error", err, "path", r.URL.Path)
		e = &Error{http.StatusInternalServerError,
			"Something went wrong on our side. Try again, and quote the request id if it keeps happening."}
	}
	// Java's ProblemDetailsAdvice writes these fields in alphabetical order (Jackson sorts ProblemDetail's
	// properties) and leaves out the default type, so the Go answer does the same.
	body := adviceProblem{Detail: e.Detail, Instance: r.URL.Path, Status: e.Status, Title: http.StatusText(e.Status),
		RequestID: RequestID(r.Context())}
	w.Header().Set("Content-Type", "application/problem+json")
	w.WriteHeader(e.Status)
	_ = json.NewEncoder(w).Encode(body)
}

type adviceProblem struct {
	Detail    string `json:"detail"`
	Instance  string `json:"instance"`
	Status    int    `json:"status"`
	Title     string `json:"title"`
	RequestID string `json:"requestId,omitempty"`
}

// Problem writes the sign-in problem the way the Java security entry point does: type, title, status, detail,
// instance and requestId.
func Problem(w http.ResponseWriter, r *http.Request, status int, detail string) {
	body := orderedProblem{Type: "about:blank", Title: http.StatusText(status), Status: status, Detail: detail,
		Instance: r.URL.Path, RequestID: RequestID(r.Context())}
	w.Header().Set("Content-Type", "application/problem+json")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(body)
}

type orderedProblem struct {
	Type      string `json:"type"`
	Title     string `json:"title"`
	Status    int    `json:"status"`
	Detail    string `json:"detail"`
	Instance  string `json:"instance"`
	RequestID string `json:"requestId,omitempty"`
}

// JSON writes v with status 200.
func JSON(w http.ResponseWriter, v any) error { return JSONStatus(w, http.StatusOK, v) }

// JSONStatus writes v as JSON with the given status.
func JSONStatus(w http.ResponseWriter, status int, v any) error {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	enc := json.NewEncoder(w)
	enc.SetEscapeHTML(false) // "&" stays "&", as Jackson writes it
	return enc.Encode(v)
}

// NoContent answers 204.
func NoContent(w http.ResponseWriter) error {
	w.WriteHeader(http.StatusNoContent)
	return nil
}

// Decode reads a JSON request body into v. A malformed body is a 400, as in Spring MVC.
func Decode(r *http.Request, v any) error {
	body, err := io.ReadAll(io.LimitReader(r.Body, 10<<20))
	if err != nil {
		return BadRequest("Failed to read request")
	}
	if len(strings.TrimSpace(string(body))) == 0 {
		return BadRequest("Failed to read request")
	}
	if err := json.Unmarshal(body, v); err != nil {
		return BadRequest("Failed to read request")
	}
	return nil
}

// ---- request id ----

type ctxKey int

const (
	requestIDKey ctxKey = iota
	accountKey
)

var safeRequestID = regexp.MustCompile(`^[A-Za-z0-9._-]{8,64}$`)

// WithRequestID gives every call one id (a caller's safe X-Request-Id is kept), in the response header, the
// context (and so the logs) and every problem detail.
func WithRequestID(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		id := r.Header.Get("X-Request-Id")
		if !safeRequestID.MatchString(id) {
			id = NewUUID()
		}
		w.Header().Set("X-Request-Id", id)
		next.ServeHTTP(w, r.WithContext(context.WithValue(r.Context(), requestIDKey, id)))
	})
}

// RequestID returns the id of the call, or "" outside a request.
func RequestID(ctx context.Context) string {
	id, _ := ctx.Value(requestIDKey).(string)
	return id
}

// NewUUID returns a random (version 4) UUID, the same format as Java's UUID.randomUUID().
func NewUUID() string {
	var b [16]byte
	_, _ = rand.Read(b[:])
	b[6] = (b[6] & 0x0f) | 0x40
	b[8] = (b[8] & 0x3f) | 0x80
	return fmt.Sprintf("%x-%x-%x-%x-%x", b[0:4], b[4:6], b[6:8], b[8:10], b[10:16])
}

// ---- CORS ----

// WithCORS allows the local Vite dev servers plus the configured origins, any method and any header.
func WithCORS(extra []string, next http.Handler) http.Handler {
	allowed := map[string]bool{
		"http://127.0.0.1:5173": true, "http://localhost:5173": true,
		"http://127.0.0.1:5174": true, "http://localhost:5174": true,
	}
	for _, o := range extra {
		allowed[o] = true
	}
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		origin := r.Header.Get("Origin")
		if origin != "" && allowed[origin] {
			h := w.Header()
			h.Set("Access-Control-Allow-Origin", origin)
			h.Add("Vary", "Origin")
			if r.Method == http.MethodOptions && r.Header.Get("Access-Control-Request-Method") != "" {
				h.Set("Access-Control-Allow-Methods", r.Header.Get("Access-Control-Request-Method"))
				if hdr := r.Header.Get("Access-Control-Request-Headers"); hdr != "" {
					h.Set("Access-Control-Allow-Headers", hdr)
				}
				h.Set("Access-Control-Max-Age", "1800")
				w.WriteHeader(http.StatusOK)
				return
			}
		} else if origin != "" && r.Method == http.MethodOptions && r.Header.Get("Access-Control-Request-Method") != "" {
			w.WriteHeader(http.StatusForbidden)
			_, _ = w.Write([]byte("Invalid CORS request"))
			return
		}
		next.ServeHTTP(w, r)
	})
}

// PrivateJPEG answers a person's photo that only the viewer's browser may keep for five minutes.
func PrivateJPEG(w http.ResponseWriter, b []byte) error {
	w.Header().Set("Content-Type", "image/jpeg")
	w.Header().Set("Cache-Control", "max-age=300, private")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	_, err := w.Write(b)
	return err
}
