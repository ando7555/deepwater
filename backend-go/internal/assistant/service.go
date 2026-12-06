package assistant

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log/slog"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"github.com/anthropics/anthropic-sdk-go/v2"

	"github.com/ando7555/deepwater/backend-go/internal/ai"
	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/text"
	"github.com/ando7555/deepwater/backend-go/internal/tools"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// OffMessage is what the assistant says when no AI model is configured.
const OffMessage = "The AI assistant is switched off on this server (no AI model is configured). " +
	"Your data is safe and nothing was sent anywhere."

// LimitReached is the RUN_ERROR code when the AI provider refuses because a usage limit is reached.
const LimitReached = "LIMIT_REACHED"

// Settings are the assistant's limits (Java: AssistantSettings). Zero values fall back to the defaults.
type Settings struct {
	MaxSteps, MaxHistory, MaxMessageChars, RunsPerHour int
	SystemPrompt                                       string
	Suggestions                                        []string
}

func (s Settings) withDefaults() Settings {
	pos := func(v, d int) int {
		if v < 1 {
			return d
		}
		return v
	}
	s.MaxSteps = pos(s.MaxSteps, 6)
	s.MaxHistory = pos(s.MaxHistory, 20)
	s.MaxMessageChars = pos(s.MaxMessageChars, 2000)
	s.RunsPerHour = pos(s.RunsPerHour, 30)
	if strings.TrimSpace(s.SystemPrompt) == "" {
		s.SystemPrompt = "classpath:assistant/system-prompt.md"
	}
	var sugg []string
	for _, x := range s.Suggestions {
		if x = strings.TrimSpace(x); x != "" {
			sugg = append(sugg, x)
		}
	}
	if len(sugg) == 0 {
		sugg = []string{"Which cards should I review today?", "Find jobs in Denmark that are open to me", "Am I ready for Polish B1?"}
	}
	s.Suggestions = sugg
	return s
}

// Service is the orchestrator: it sends the question and the tools to the model, runs each tool the model asks for
// as the signed-in person (the account never comes from the model), and repeats until the model answers.
type Service struct {
	Model    Model
	Tools    *tools.Registry
	Settings Settings
	prompt   string

	mu     sync.Mutex
	recent map[string][]time.Time
}

// NewService reads the system prompt. resources is the folder that "classpath:" points to.
func NewService(model Model, registry *tools.Registry, s Settings, resources string) (*Service, error) {
	s = s.withDefaults()
	prompt, err := readPrompt(s.SystemPrompt, resources)
	if err != nil {
		return nil, err
	}
	return &Service{Model: model, Tools: registry, Settings: s, prompt: prompt, recent: map[string][]time.Time{}}, nil
}

func readPrompt(location, resources string) (string, error) {
	var path string
	switch {
	case strings.HasPrefix(location, "classpath:"):
		path = filepath.Join(resources, strings.TrimPrefix(location, "classpath:"))
	case strings.HasPrefix(location, "file:"):
		path = strings.TrimPrefix(location, "file:")
	default:
		path = location
	}
	b, err := os.ReadFile(path)
	if err != nil {
		return "", fmt.Errorf("assistant system prompt: %w", err)
	}
	return string(b), nil
}

// SystemPrompt is the default prompt, for other callers (the workspace voice room builds its own).
func (s *Service) SystemPrompt() string { return s.prompt }

// Enabled says whether a model is configured.
func (s *Service) Enabled() bool { return s.Model.Enabled() }

// SharesDataWith is the outside AI company that would receive the person's data, or "".
func (s *Service) SharesDataWith() string {
	if !s.Model.Enabled() {
		return ""
	}
	return s.Model.SharesDataWith()
}

type ToolTitle struct {
	Name  string `json:"name"`
	Title string `json:"title"`
}

type Status struct {
	Enabled         bool
	Model           string
	Tools           []ToolTitle
	Suggestions     []string
	MaxMessageChars int
}

// Status is what the chat panel needs to draw itself.
func (s *Service) Status() Status {
	offered := []ToolTitle{}
	if s.Tools != nil {
		for _, t := range s.Tools.ForAssistant() {
			offered = append(offered, ToolTitle{t.Name, t.Title})
		}
	}
	return Status{s.Model.Enabled(), s.Model.Description(), offered, s.Settings.Suggestions, s.Settings.MaxMessageChars}
}

// ChatMessage is one message from the screen; Role is "user" or "assistant".
type ChatMessage struct {
	Role    string `json:"role"`
	Content string `json:"content"`
}

// Validate checks the request before streaming starts, so mistakes come back as normal HTTP errors.
func (s *Service) Validate(accountID string, messages []*ChatMessage) error {
	maxHistory, maxChars := s.Settings.MaxHistory, s.Settings.MaxMessageChars
	if len(messages) == 0 || len(messages) > maxHistory {
		return web.BadRequest(fmt.Sprintf("Send 1–%d messages.", maxHistory))
	}
	for _, m := range messages {
		if m == nil || (m.Role != "user" && m.Role != "assistant") || strings.TrimSpace(m.Content) == "" ||
			text.Len(m.Content) > maxChars {
			return web.BadRequest(fmt.Sprintf("Each message needs role user or assistant and 1–%d characters.", maxChars))
		}
	}
	if messages[len(messages)-1].Role != "user" {
		return web.BadRequest("The last message must be the person's question.")
	}
	if s.Model.Enabled() {
		return s.takeRunSlot(accountID)
	}
	return nil
}

// takeRunSlot: AI calls cost money, so each person gets RunsPerHour questions per hour. Kept in memory.
func (s *Service) takeRunSlot(accountID string) error {
	now := time.Now()
	s.mu.Lock()
	defer s.mu.Unlock()
	runs := s.recent[accountID]
	for len(runs) > 0 && runs[0].Before(now.Add(-time.Hour)) {
		runs = runs[1:]
	}
	if len(runs) >= s.Settings.RunsPerHour {
		s.recent[accountID] = runs
		return web.TooMany("You have asked a lot this hour. Try again later.")
	}
	s.recent[accountID] = append(runs, now)
	return nil
}

// Profile is who the model is and which tools it gets for one run. Ask Deepwater uses the default; the workspace
// voice room passes one role's contract and that role's tools.
type Profile struct {
	SystemPrompt string
	Tools        []*tools.Tool
}

// DefaultProfile is the system prompt file and every tool offered to the assistant.
func (s *Service) DefaultProfile() Profile {
	var offered []*tools.Tool
	if s.Tools != nil {
		offered = s.Tools.ForAssistant()
	}
	return Profile{s.prompt, offered}
}

// Emit receives each AG-UI event.
type Emit func(event *store.Ordered)

func event(typ string, kv ...any) *store.Ordered {
	e := (&store.Ordered{}).Set("type", typ)
	for i := 0; i+1 < len(kv); i += 2 {
		e.Set(kv[i].(string), kv[i+1])
	}
	return e
}

// Run streams one conversation. It never fails: errors become a RUN_ERROR event.
func (s *Service) Run(ctx context.Context, accountID, threadID string, messages []*ChatMessage, p Profile, emit Emit) {
	runID := web.NewUUID()
	emit(event("RUN_STARTED", "threadId", threadID, "runId", runID))
	var err error
	if !s.Model.Enabled() {
		say(emit, OffMessage)
	} else {
		err = s.loop(ctx, accountID, messages, p, emit)
	}
	switch {
	case err == nil:
		emit(event("RUN_FINISHED", "threadId", threadID, "runId", runID))
	case tooManyRequests(err):
		slog.Warn("assistant run stopped: the AI provider's limit is reached", "error", err)
		emit(event("RUN_ERROR", "code", LimitReached,
			"message", "The AI model's free limit is used up for now. Please try again later."))
	default:
		slog.Warn("assistant run failed", "error", err)
		emit(event("RUN_ERROR", "message", "The assistant could not answer just now. Please try again."))
	}
}

func tooManyRequests(err error) bool {
	var s *ai.StatusError
	if errors.As(err, &s) {
		return s.Status == 429
	}
	var a *anthropic.Error
	return errors.As(err, &a) && a.StatusCode == 429
}

func (s *Service) loop(ctx context.Context, accountID string, messages []*ChatMessage, p Profile, emit Emit) (err error) {
	defer func() { // a panic in a provider or a tool ends the run with RUN_ERROR, like a Java RuntimeException
		if r := recover(); r != nil {
			err = fmt.Errorf("panic: %v", r)
		}
	}()
	specs := make([]ToolSpec, 0, len(p.Tools))
	for _, t := range p.Tools {
		specs = append(specs, ToolSpec{t.Name, t.Description, t.InputSchema})
	}
	transcript := make([]Entry, 0, len(messages)+2*s.Settings.MaxSteps)
	for _, m := range messages {
		content := m.Content
		if m.Role == "user" {
			transcript = append(transcript, Entry{UserText: &content})
		} else {
			transcript = append(transcript, Entry{AssistantText: &content})
		}
	}
	for range s.Settings.MaxSteps {
		step, err := s.Model.Next(ctx, Conversation{p.SystemPrompt, specs, transcript})
		if err != nil {
			return err
		}
		transcript = append(transcript, Entry{ModelStep: step})
		if finished(step, emit) {
			return nil
		}
		results := make([]ToolResult, 0, len(step.ToolCalls))
		for _, call := range step.ToolCalls {
			results = append(results, s.runTool(ctx, accountID, call, p, emit))
		}
		transcript = append(transcript, Entry{ToolResults: results})
	}
	say(emit, fmt.Sprintf("I stopped after %d steps without a final answer. Try asking a narrower question.", s.Settings.MaxSteps))
	return nil
}

// finished shows the step's text and says whether the run ends here.
func finished(step *Step, emit Emit) bool {
	if step.Stop == StopRefused {
		say(emit, "I can't help with that one. Ask me about your Echo learning, Harbor jobs or your own Amber profile.")
		return true
	}
	if strings.TrimSpace(step.Text) != "" {
		say(emit, step.Text)
	}
	if step.Stop == StopTools && len(step.ToolCalls) > 0 {
		return false
	}
	if step.Stop == StopCutOff {
		say(emit, "(The answer was cut short.)")
	}
	return true
}

func (s *Service) runTool(ctx context.Context, accountID string, call ToolCall, p Profile, emit Emit) ToolResult {
	args, _ := json.Marshal(orEmpty(call.Input))
	emit(event("TOOL_CALL_START", "toolCallId", call.ID, "toolCallName", call.Name))
	emit(event("TOOL_CALL_ARGS", "toolCallId", call.ID, "delta", string(args)))
	emit(event("TOOL_CALL_END", "toolCallId", call.ID))
	// The account comes from the session, never from the model's arguments, and only this run's tools can run.
	var tool *tools.Tool
	for _, t := range p.Tools {
		if t.Name == call.Name {
			tool = t
			break
		}
	}
	outcome := tools.Outcome{Text: "Unknown tool: " + call.Name, Error: true}
	if tool != nil {
		outcome = s.Tools.Call(ctx, accountID, tool, call.Input)
	}
	if outcome.Error {
		slog.Info("assistant tool error", "tool", call.Name, "error", text.Truncate(outcome.Text, 300))
	} else {
		slog.Info("assistant tool ok", "tool", call.Name)
	}
	emit(event("TOOL_CALL_RESULT", "messageId", web.NewUUID(), "toolCallId", call.ID, "role", "tool",
		"content", outcome.Text, "isError", outcome.Error))
	return ToolResult{call.ID, call.Name, outcome.Text, outcome.Error}
}

func orEmpty(m map[string]any) map[string]any {
	if m == nil {
		return map[string]any{}
	}
	return m
}

func say(emit Emit, msg string) {
	id := web.NewUUID()
	emit(event("TEXT_MESSAGE_START", "messageId", id, "role", "assistant"))
	emit(event("TEXT_MESSAGE_CONTENT", "messageId", id, "delta", msg))
	emit(event("TEXT_MESSAGE_END", "messageId", id))
}
