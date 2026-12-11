package web

import (
	"context"
	"net/http"
	"strings"
)

// Role is a coarse permission. Every signed-in person is a LEARNER; TEACHER and OWNER come from settings.
type Role string

const (
	Learner Role = "LEARNER"
	Teacher Role = "TEACHER"
	Owner   Role = "OWNER"
)

// Account is the person behind a request, like the Java record SignedInAccount.
type Account struct {
	ID    string
	Roles map[Role]bool
}

// Has reports whether the account holds the role.
func (a *Account) Has(r Role) bool { return a != nil && a.Roles[r] }

// Resolver finds the account for an "Authorization: Bearer <token>" header, or nil.
type Resolver func(ctx context.Context, authorization string) *Account

// WithAccount puts the signed-in account (if any) into the context and enforces sign-in on /api/** paths,
// except the public ones. This is SessionTokenFilter + SecurityConfiguration in one function.
func WithAccount(resolve Resolver, next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var acc *Account
		if h := r.Header.Get("Authorization"); h != "" {
			acc = resolve(r.Context(), h)
		}
		if acc == nil && r.Method != http.MethodOptions && needsSignIn(r) {
			Problem(w, r, http.StatusUnauthorized, "Sign in to continue.")
			return
		}
		if acc != nil {
			r = r.WithContext(context.WithValue(r.Context(), accountKey, acc))
		}
		next.ServeHTTP(w, r)
	})
}

// needsSignIn mirrors the rules in the Java SecurityConfiguration.
func needsSignIn(r *http.Request) bool {
	p := r.URL.Path
	switch {
	case strings.HasPrefix(p, "/api/v1/auth/"), p == "/api/v1/pricing", strings.HasPrefix(p, "/api/v1/pricing/"):
		return false
	case r.Method == http.MethodGet && isPublicGet(p):
		return false
	case p == "/actuator/health" || strings.HasPrefix(p, "/actuator/health/"):
		return false
	case strings.HasPrefix(p, "/api/") || strings.HasPrefix(p, "/actuator/"):
		return true
	}
	return false
}

func isPublicGet(p string) bool {
	parts := strings.Split(strings.TrimPrefix(p, "/"), "/")
	// /api/v1/harbor/companies/{id}/logo
	if len(parts) == 6 && parts[0] == "api" && parts[2] == "harbor" && parts[3] == "companies" && parts[5] == "logo" {
		return true
	}
	// /api/v1/amber/safety-links/{token}
	return len(parts) == 5 && parts[0] == "api" && parts[2] == "amber" && parts[3] == "safety-links"
}

// Me returns the signed-in account. On paths that need sign-in it is never nil.
func Me(r *http.Request) *Account { return AccountFrom(r.Context()) }

// AccountFrom returns the account stored in ctx, or nil.
func AccountFrom(ctx context.Context) *Account {
	a, _ := ctx.Value(accountKey).(*Account)
	return a
}

// ContextWithAccount stores an account in ctx (used by GraphQL, MCP and tests).
func ContextWithAccount(ctx context.Context, a *Account) context.Context {
	return context.WithValue(ctx, accountKey, a)
}

// Require returns a 403 problem unless the signed-in account has the role (Java: @PreAuthorize("hasRole(..)")).
func Require(r *http.Request, role Role) (*Account, error) {
	me := Me(r)
	if me == nil {
		return nil, Unauthorized()
	}
	if !me.Has(role) {
		return nil, Forbidden("Your account does not have access to this.")
	}
	return me, nil
}

// BearerToken extracts the token from an Authorization header, or "".
func BearerToken(authorization string) string {
	if !strings.HasPrefix(authorization, "Bearer ") {
		return ""
	}
	return strings.TrimSpace(authorization[7:])
}
