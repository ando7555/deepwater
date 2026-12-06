// Package assistant is "Ask Deepwater": an in-app chat that answers from the member's own data through the shared
// tools, streamed to the screen as AG-UI events over server-sent events (Java: com.deepwater.assistant).
package assistant

import (
	"context"
	"encoding/json"
	"strings"
)

// Model is one AI provider behind the assistant. Each provider adapts the same conversation to its own API.
type Model interface {
	Enabled() bool
	// Description is shown on the status endpoint, for example "anthropic claude-opus-5-5".
	Description() string
	// SharesDataWith is the outside company that receives the member's questions and data, or "" when nothing
	// leaves servers we run. When it is set the member must agree first (App Store guideline 5.1.2(i)).
	SharesDataWith() string
	// Next is one model step: read the conversation so far and answer with text, tool calls, or both.
	Next(ctx context.Context, c Conversation) (*Step, error)
}

type Conversation struct {
	System     string
	Tools      []ToolSpec
	Transcript []Entry
}

type ToolSpec struct {
	Name, Description string
	InputSchema       map[string]any
}

type ToolCall struct {
	ID, Name string
	Input    map[string]any
}

type ToolResult struct {
	ToolCallID, ToolName, Content string
	Error                         bool
}

type Stop int

const (
	StopDone Stop = iota
	StopTools
	StopRefused
	StopCutOff
)

// Step: Vendor is the adapter's own copy of the reply, sent back unchanged on the next step.
type Step struct {
	Text      string
	ToolCalls []ToolCall
	Stop      Stop
	Vendor    any
}

// Entry is one transcript entry. Java used a sealed interface with four records; Go uses a struct where exactly
// one field is set, and a switch on which.
type Entry struct {
	UserText      *string
	AssistantText *string
	ModelStep     *Step
	ToolResults   []ToolResult
}

// off is the model when none is configured: the assistant says so instead of guessing.
type off struct{}

func (off) Enabled() bool          { return false }
func (off) Description() string    { return "off" }
func (off) SharesDataWith() string { return "" }
func (off) Next(context.Context, Conversation) (*Step, error) {
	panic("the assistant is off")
}

// Off is the switched-off model.
var Off Model = off{}

// readArguments accepts tool arguments as a JSON object or as a JSON string holding one (providers differ).
func readArguments(raw any) map[string]any {
	switch v := raw.(type) {
	case map[string]any:
		return v
	case string:
		out := map[string]any{}
		if strings.TrimSpace(v) != "" {
			_ = json.Unmarshal([]byte(v), &out)
		}
		return out
	}
	return map[string]any{}
}
