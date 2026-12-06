package assistant

import (
	"context"
	"encoding/json"
	"fmt"
	"log/slog"
	"net/http"
	"strings"
	"time"

	"github.com/ando7555/deepwater/backend-go/internal/ai"
	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// ---------------------------------------------------------------- consent (Java: AssistantConsent)

// Consent is the person's one-time "yes, send my questions and my Deepwater data to this AI company", stored per
// account and company, so switching company asks again.
type Consent struct{ DB *store.DB }

func (c Consent) Given(ctx context.Context, accountID, sharedWith string) (bool, error) {
	if sharedWith == "" {
		return true, nil
	}
	n, err := store.Count(ctx, c.DB, "select count(*) from assistant_consents where account_id=$1 and shared_with=$2",
		accountID, sharedWith)
	return n > 0, err
}

func (c Consent) Grant(ctx context.Context, accountID, sharedWith string) error {
	return c.DB.Tx(ctx, func(q store.Q) error {
		if _, err := q.Exec(ctx, "delete from assistant_consents where account_id=$1", accountID); err != nil {
			return err
		}
		_, err := q.Exec(ctx, "insert into assistant_consents(account_id, shared_with) values($1,$2)", accountID, sharedWith)
		return err
	})
}

func (c Consent) Withdraw(ctx context.Context, accountID string) error {
	_, err := c.DB.Exec(ctx, "delete from assistant_consents where account_id=$1", accountID)
	return err
}

// ---------------------------------------------------------------- HTTP (Java: AssistantController)

const runTimeout = 180 * time.Second

// Handler serves /api/v1/assistant. A run streams AG-UI events as server-sent events.
type Handler struct {
	Assistant *Service
	Consent   Consent
}

func (h Handler) Routes(mux *http.ServeMux) {
	mux.Handle("GET /api/v1/assistant", web.Handle(h.status))
	mux.Handle("PUT /api/v1/assistant/consent", web.Handle(func(w http.ResponseWriter, r *http.Request) error {
		if shared := h.Assistant.SharesDataWith(); shared != "" {
			if err := h.Consent.Grant(r.Context(), web.Me(r).ID, shared); err != nil {
				return err
			}
		}
		return web.JSON(w, map[string]bool{"consentGiven": true})
	}))
	mux.Handle("DELETE /api/v1/assistant/consent", web.Handle(func(w http.ResponseWriter, r *http.Request) error {
		if err := h.Consent.Withdraw(r.Context(), web.Me(r).ID); err != nil {
			return err
		}
		return web.NoContent(w)
	}))
	mux.Handle("POST /api/v1/assistant/runs", web.Handle(h.run))
}

func (h Handler) status(w http.ResponseWriter, r *http.Request) error {
	s := h.Assistant.Status()
	shared := h.Assistant.SharesDataWith()
	given, err := h.Consent.Given(r.Context(), web.Me(r).ID, shared)
	if err != nil {
		return err
	}
	var sharedJSON *string
	if shared != "" {
		sharedJSON = &shared
	}
	return web.JSON(w, (&store.Ordered{}).
		Set("enabled", s.Enabled).Set("model", s.Model).Set("tools", s.Tools).
		Set("suggestions", s.Suggestions).Set("maxMessageChars", s.MaxMessageChars).
		Set("sharesDataWith", sharedJSON).Set("consentGiven", given))
}

type runInput struct {
	ThreadID string         `json:"threadId"`
	Messages []*ChatMessage `json:"messages"`
}

func (h Handler) run(w http.ResponseWriter, r *http.Request) error {
	me := web.Me(r)
	shared := h.Assistant.SharesDataWith()
	given, err := h.Consent.Given(r.Context(), me.ID, shared)
	if err != nil {
		return err
	}
	if !given {
		return web.Forbidden("Ask Deepwater needs your permission first: your questions and your Deepwater data go to " +
			shared + " to answer them.")
	}
	var in runInput
	if r.ContentLength != 0 {
		if err := web.Decode(r, &in); err != nil {
			return err
		}
	}
	if err := h.Assistant.Validate(me.ID, in.Messages); err != nil {
		return err
	}
	threadID := in.ThreadID
	if strings.TrimSpace(threadID) == "" {
		threadID = web.NewUUID()
	}
	// Java answered on a virtual thread and copied the security context and log ids to it. In Go the handler's
	// own goroutine streams the answer, and the request context already carries the account and request id.
	ctx, cancel := context.WithTimeout(r.Context(), runTimeout)
	defer cancel()
	stream := NewSSE(w)
	h.Assistant.Run(ctx, me.ID, threadID, in.Messages, h.Assistant.DefaultProfile(), stream.Send)
	return nil
}

// SSE writes server-sent events: "data: <json>" then a blank line, flushed at once.
type SSE struct {
	w      http.ResponseWriter
	flush  *http.ResponseController
	closed bool
}

func NewSSE(w http.ResponseWriter) *SSE {
	h := w.Header()
	h.Set("Content-Type", "text/event-stream")
	h.Set("Cache-Control", "no-cache")
	h.Set("X-Accel-Buffering", "no")
	w.WriteHeader(http.StatusOK)
	return &SSE{w: w, flush: http.NewResponseController(w)}
}

// Send writes one event. After the client goes away it quietly stops writing.
func (s *SSE) Send(event *store.Ordered) {
	if s.closed {
		return
	}
	b, err := json.Marshal(event)
	if err == nil {
		_, err = fmt.Fprintf(s.w, "data:%s\n\n", b)
	}
	if err == nil {
		err = s.flush.Flush()
	}
	if err != nil {
		s.closed = true // the person closed the page mid-answer; nothing left to send to
	}
}

// ---------------------------------------------------------------- choosing the model (Java: AssistantConfiguration)

const (
	GeminiURL   = "https://generativelanguage.googleapis.com/v1beta/openai"
	GeminiModel = "gemini-3.5-flash-lite"
	GroqURL     = "https://api.groq.com/openai/v1"
	GroqModel   = "llama-3.3-70b-versatile"
)

// ModelSettings are the provider settings from the environment.
type ModelSettings struct {
	Provider, AnthropicKey, Model, Effort      string
	OllamaURL, OllamaModel                     string
	CompatURL, CompatKey, CompatModel, Company string
	Timeout                                    time.Duration
}

// ChooseModel picks the provider: auto (Claude when ANTHROPIC_API_KEY is set, else off), anthropic, gemini, groq,
// openai-compatible, ollama or off.
func ChooseModel(s ModelSettings) (Model, error) {
	choice := strings.ToLower(strings.TrimSpace(s.Provider))
	if choice == "" {
		choice = "auto"
	}
	var chosen Model
	switch choice {
	case "off":
		chosen = Off
	case "ollama":
		chosen = &Ollama{BaseURL: s.OllamaURL, Model: s.OllamaModel, HTTP: &http.Client{Timeout: s.Timeout}}
	case "groq":
		chosen = compatible(or(s.CompatURL, GroqURL), s.CompatKey, or(s.CompatModel, GroqModel), or(s.Company, "Groq"), s.Timeout)
	case "gemini":
		chosen = compatible(or(s.CompatURL, GeminiURL), s.CompatKey, or(s.CompatModel, GeminiModel), or(s.Company, "Google"), s.Timeout)
	case "openai-compatible":
		if strings.TrimSpace(s.CompatURL) == "" || strings.TrimSpace(s.CompatModel) == "" {
			return nil, fmt.Errorf("ASSISTANT_PROVIDER=openai-compatible needs OPENAI_COMPAT_BASE_URL and OPENAI_COMPAT_MODEL")
		}
		chosen = compatible(s.CompatURL, s.CompatKey, s.CompatModel, or(s.Company, "the AI provider"), s.Timeout)
	case "anthropic":
		if strings.TrimSpace(s.AnthropicKey) == "" {
			return nil, fmt.Errorf("ASSISTANT_PROVIDER=anthropic needs ANTHROPIC_API_KEY")
		}
		chosen = NewClaude(s.AnthropicKey, s.Model, s.Effort, s.Timeout)
	case "auto":
		chosen = Off
		if strings.TrimSpace(s.AnthropicKey) != "" {
			chosen = NewClaude(s.AnthropicKey, s.Model, s.Effort, s.Timeout)
		}
	default:
		return nil, fmt.Errorf("unknown ASSISTANT_PROVIDER '%s'. Use auto, anthropic, gemini, groq, openai-compatible, ollama or off", s.Provider)
	}
	slog.Info("Ask Deepwater model", "model", chosen.Description())
	return chosen, nil
}

func compatible(url, key, model, company string, timeout time.Duration) Model {
	if strings.TrimSpace(key) == "" {
		// A missing key must not stop the whole app: the assistant says it is off until the key is added.
		slog.Warn("OPENAI_COMPAT_API_KEY is not set, so the assistant stays off", "company", company)
		return Off
	}
	return &Compat{Client: ai.NewCompat(url, key, model, company, timeout)}
}

func or(v, fallback string) string {
	if strings.TrimSpace(v) == "" {
		return fallback
	}
	return v
}
