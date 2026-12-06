// Package ai is the one way Deepwater calls a hosted AI model: a bounded retry for failures worth retrying and
// counters per feature, provider and model (Java: common/ai/AiCalls with Spring Retry and Micrometer).
package ai

import (
	"context"
	"errors"
	"expvar"
	"fmt"
	"log/slog"
	"math/rand/v2"
	"net"
	"strings"
	"time"
)

// Call names what is being called: the Deepwater feature, the company and the model.
type Call struct{ Feature, Provider, Model string }

func (c Call) key(suffix string) string {
	return strings.Join([]string{c.Feature, strings.ToLower(c.Provider), c.Model, suffix}, "|")
}

// StatusError is an HTTP answer from a model provider that was not 2xx.
type StatusError struct {
	Status int
	Body   string
}

func (e *StatusError) Error() string { return fmt.Sprintf("model provider answered %d", e.Status) }

// Metrics: deepwater.ai.calls (count per outcome) and deepwater.ai.tokens (per kind), as expvar maps. Go's expvar is
// the standard library's tiny metrics registry; nothing is exposed over HTTP unless /debug/vars is mounted.
var (
	calls  = expvar.NewMap("deepwater.ai.calls")
	tokens = expvar.NewMap("deepwater.ai.tokens")
)

// FirstDelay is the wait before the first retry (tests set it lower).
var FirstDelay = time.Second

// Do runs one model call with at most two retries (about 1 s, then 2 s, with jitter). Retried: 429, 502, 503, 504
// and a refused or reset connection. Not retried: other 4xx, and a timeout (the model may still be working).
func Do[T any](ctx context.Context, c Call, request func(context.Context) (T, error)) (T, error) {
	var result T
	var err error
	delay := FirstDelay
	for attempt := 0; attempt < 3; attempt++ {
		if attempt > 0 {
			jitter := time.Duration(rand.Int64N(int64(delay/4) + 1))
			select {
			case <-time.After(min(delay+jitter, 8*time.Second)):
			case <-ctx.Done():
				return result, ctx.Err()
			}
			delay *= 2
		}
		result, err = request(ctx)
		if err == nil || !WorthRetrying(err) {
			break
		}
	}
	outcome := "ok"
	if err != nil {
		outcome = "error"
		var s *StatusError
		if errors.As(err, &s) && s.Status == 429 {
			outcome = "rate-limited"
			slog.WarnContext(ctx, "AI call rate-limited after retries", "feature", c.Feature, "provider", c.Provider, "model", c.Model)
		}
	}
	calls.Add(c.key(outcome), 1)
	return result, err
}

// Tokens counts the tokens a provider reported for one call.
func Tokens(c Call, input, output int64) {
	if input > 0 {
		tokens.Add(c.key("input"), input)
	}
	if output > 0 {
		tokens.Add(c.key("output"), output)
	}
}

// WorthRetrying decides whether a failure may succeed when tried again.
func WorthRetrying(err error) bool {
	var s *StatusError
	if errors.As(err, &s) {
		return s.Status == 429 || s.Status == 502 || s.Status == 503 || s.Status == 504
	}
	if errors.Is(err, context.DeadlineExceeded) || errors.Is(err, context.Canceled) {
		return false
	}
	var ne net.Error
	if errors.As(err, &ne) && ne.Timeout() {
		return false
	}
	var op *net.OpError
	return errors.As(err, &op)
}
