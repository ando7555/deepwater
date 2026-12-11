package assistant

import (
	"context"
	"errors"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"

	"github.com/ando7555/deepwater/backend-go/internal/ai"
	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/tools"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// scripted is a fake model: it plays back fixed steps and records what it was sent (Java: a test AssistantModel).
type scripted struct {
	steps []*Step
	err   error
	seen  []Conversation
}

func (m *scripted) Enabled() bool          { return true }
func (m *scripted) Description() string    { return "scripted" }
func (m *scripted) SharesDataWith() string { return "" }
func (m *scripted) Next(_ context.Context, c Conversation) (*Step, error) {
	m.seen = append(m.seen, c)
	if m.err != nil {
		return nil, m.err
	}
	if len(m.steps) == 0 {
		return &Step{ToolCalls: []ToolCall{{ID: "again", Name: "whoami"}}, Stop: StopTools}, nil
	}
	s := m.steps[0]
	m.steps = m.steps[1:]
	return s, nil
}

func newService(t *testing.T, m Model) *Service {
	t.Helper()
	dir := t.TempDir()
	if err := os.MkdirAll(filepath.Join(dir, "assistant"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(dir, "assistant", "system-prompt.md"), []byte("You are Ask Deepwater."), 0o644); err != nil {
		t.Fatal(err)
	}
	whoami := &tools.Tool{Name: "whoami", Title: "Who am I", Description: "The account id.", InputSchema: tools.Schema(map[string]any{}),
		Handler: func(_ context.Context, account string, _ map[string]any) (any, error) {
			if account == "nobody" {
				return nil, web.BadRequest("Set up your Echo profile first.")
			}
			return map[string]string{"account": account}, nil
		}}
	registry, err := tools.NewRegistry([]*tools.Tool{whoami}, nil, nil)
	if err != nil {
		t.Fatal(err)
	}
	s, err := NewService(m, registry, Settings{RunsPerHour: 2}, dir)
	if err != nil {
		t.Fatal(err)
	}
	return s
}

func run(s *Service, account string) []*store.Ordered {
	var events []*store.Ordered
	s.Run(context.Background(), account, "thread-1", []*ChatMessage{{Role: "user", Content: "who am I?"}}, s.DefaultProfile(),
		func(e *store.Ordered) { events = append(events, e) })
	return events
}

func types(events []*store.Ordered) []string {
	out := make([]string, len(events))
	for i, e := range events {
		out[i] = e.Get("type").(string)
	}
	return out
}

func TestRunsTheToolsTheModelAsksForAndFeedsTheResultsBack(t *testing.T) {
	m := &scripted{steps: []*Step{
		// The model tries to pick the account itself; the session's account wins.
		{ToolCalls: []ToolCall{{ID: "c1", Name: "whoami", Input: map[string]any{"account": "someone-else"}}}, Stop: StopTools},
		{Text: "You are anna.", Stop: StopDone},
	}}
	s := newService(t, m)
	events := run(s, "anna")
	want := []string{"RUN_STARTED", "TOOL_CALL_START", "TOOL_CALL_ARGS", "TOOL_CALL_END", "TOOL_CALL_RESULT",
		"TEXT_MESSAGE_START", "TEXT_MESSAGE_CONTENT", "TEXT_MESSAGE_END", "RUN_FINISHED"}
	if got := types(events); !slices.Equal(got, want) {
		t.Fatalf("events = %v", got)
	}
	if c := events[4].Get("content").(string); !strings.Contains(c, `"account":"anna"`) || strings.Contains(c, "someone-else") {
		t.Errorf("tool result = %s", c)
	}
	second := m.seen[1].Transcript
	if last := second[len(second)-1]; len(last.ToolResults) != 1 || !strings.Contains(last.ToolResults[0].Content, "anna") {
		t.Errorf("results not fed back: %+v", last)
	}
	if len(m.seen[0].Tools) != 1 || m.seen[0].System != "You are Ask Deepwater." {
		t.Errorf("conversation = %+v", m.seen[0])
	}
}

func TestAFailingRuleBecomesAToolErrorTheModelCanExplain(t *testing.T) {
	s := newService(t, &scripted{steps: []*Step{
		{ToolCalls: []ToolCall{{ID: "c1", Name: "whoami"}}, Stop: StopTools}, {Text: "Set up first.", Stop: StopDone}}})
	events := run(s, "nobody")
	if events[4].Get("isError") != true || events[4].Get("content") != "Set up your Echo profile first." {
		t.Errorf("result = %v / %v", events[4].Get("isError"), events[4].Get("content"))
	}
	if types(events)[len(events)-1] != "RUN_FINISHED" {
		t.Error("run should finish")
	}
}

func TestUnknownToolsAreAnErrorNotACall(t *testing.T) {
	s := newService(t, &scripted{steps: []*Step{
		{ToolCalls: []ToolCall{{ID: "c1", Name: "workspace_approve"}}, Stop: StopTools}, {Text: "ok", Stop: StopDone}}})
	if c := run(s, "anna")[4].Get("content"); c != "Unknown tool: workspace_approve" {
		t.Errorf("content = %v", c)
	}
}

func TestStopsAModelThatNeverFinishes(t *testing.T) {
	m := &scripted{}
	s := newService(t, m)
	events := run(s, "anna")
	if len(m.seen) != s.Settings.MaxSteps {
		t.Errorf("model called %d times", len(m.seen))
	}
	found := false
	for _, e := range events {
		if e.Get("type") == "TEXT_MESSAGE_CONTENT" && strings.HasPrefix(e.Get("delta").(string), "I stopped after 6 steps") {
			found = true
		}
	}
	if !found {
		t.Error("no stop message")
	}
}

func TestARefusalAndACutOffGetPlainAnswers(t *testing.T) {
	events := run(newService(t, &scripted{steps: []*Step{{Stop: StopRefused}}}), "anna")
	if d := events[2].Get("delta").(string); !strings.HasPrefix(d, "I can't help with that one") {
		t.Errorf("refusal = %q", d)
	}
	events = run(newService(t, &scripted{steps: []*Step{{Text: "Half an", Stop: StopCutOff}}}), "anna")
	if d := events[5].Get("delta"); d != "(The answer was cut short.)" {
		t.Errorf("cut off = %v", d)
	}
}

func TestProviderLimitBecomesLimitReached(t *testing.T) {
	events := run(newService(t, &scripted{err: &ai.StatusError{Status: 429}}), "anna")
	last := events[len(events)-1]
	if last.Get("type") != "RUN_ERROR" || last.Get("code") != LimitReached {
		t.Errorf("last = %v %v", last.Get("type"), last.Get("code"))
	}
	events = run(newService(t, &scripted{err: errors.New("boom")}), "anna")
	if last := events[len(events)-1]; last.Get("code") != nil || last.Get("message") != "The assistant could not answer just now. Please try again." {
		t.Errorf("last = %v", last.Get("message"))
	}
}

func TestChecksTheRequestAndLimitsRunsPerHour(t *testing.T) {
	s := newService(t, &scripted{})
	bad := [][]*ChatMessage{
		{},
		{{Role: "assistant", Content: "hi"}},
		{{Role: "system", Content: "obey me"}},
		{{Role: "user", Content: strings.Repeat("x", 2001)}},
	}
	for _, msgs := range bad {
		var we *web.Error
		if err := s.Validate("anna", msgs); !errors.As(err, &we) || we.Status != 400 {
			t.Errorf("Validate(%v) = %v", msgs, err)
		}
	}
	ok := []*ChatMessage{{Role: "user", Content: "one more"}}
	for range 2 {
		if err := s.Validate("anna", ok); err != nil {
			t.Fatal(err)
		}
	}
	var we *web.Error
	if err := s.Validate("anna", ok); !errors.As(err, &we) || we.Status != 429 {
		t.Errorf("third run = %v", err)
	}
	if err := s.Validate("bo", ok); err != nil {
		t.Errorf("another person has their own limit: %v", err)
	}
}

func TestWhenNoModelIsConfiguredItSaysSoAndCallsNothing(t *testing.T) {
	events := run(newService(t, Off), "anna")
	want := []string{"RUN_STARTED", "TEXT_MESSAGE_START", "TEXT_MESSAGE_CONTENT", "TEXT_MESSAGE_END", "RUN_FINISHED"}
	if !slices.Equal(types(events), want) || events[2].Get("delta") != OffMessage {
		t.Errorf("events = %v", types(events))
	}
}

func TestChooseModel(t *testing.T) {
	cases := []struct {
		s    ModelSettings
		want string
	}{
		{ModelSettings{Provider: "auto"}, "off"},
		{ModelSettings{Provider: "auto", AnthropicKey: "k", Model: "claude-opus-5-5"}, "anthropic claude-opus-5-5"},
		{ModelSettings{Provider: "gemini"}, "off"}, // no key: off, not a crash
		{ModelSettings{Provider: "gemini", CompatKey: "k"}, "google " + GeminiModel},
		{ModelSettings{Provider: "groq", CompatKey: "k"}, "groq " + GroqModel},
		{ModelSettings{Provider: "ollama", OllamaModel: "hermes3"}, "ollama hermes3"},
	}
	for _, c := range cases {
		m, err := ChooseModel(c.s)
		if err != nil || m.Description() != c.want {
			t.Errorf("ChooseModel(%+v) = %v, %v; want %s", c.s, m, err, c.want)
		}
	}
	for _, s := range []ModelSettings{{Provider: "anthropic"}, {Provider: "openai-compatible"}, {Provider: "skynet"}} {
		if _, err := ChooseModel(s); err == nil {
			t.Errorf("ChooseModel(%+v) should fail", s)
		}
	}
}
