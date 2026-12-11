package assistant

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"strings"
	"time"

	"github.com/anthropics/anthropic-sdk-go/v2"
	"github.com/anthropics/anthropic-sdk-go/v2/option"

	"github.com/ando7555/deepwater/backend-go/internal/ai"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// ---------------------------------------------------------------- OpenAI-compatible (Gemini, Groq, ...)

type Compat struct{ Client *ai.Compat }

func (c *Compat) Enabled() bool { return true }
func (c *Compat) Description() string {
	return strings.ToLower(c.Client.Company) + " " + c.Client.Model
}
func (c *Compat) SharesDataWith() string { return c.Client.Company }

func (c *Compat) Next(ctx context.Context, conv Conversation) (*Step, error) {
	reply, err := c.Client.Chat(ctx, "assistant", c.request(conv))
	if err != nil {
		return nil, err
	}
	if len(reply.Choices) == 0 {
		return nil, fmt.Errorf("%s returned no answer", c.Client.Company)
	}
	choice := reply.Choices[0]
	var calls []ToolCall
	for _, tc := range choice.Message.ToolCalls {
		id := tc.ID
		if id == "" {
			id = web.NewUUID()
		}
		calls = append(calls, ToolCall{id, tc.Function.Name, readArguments(tc.Function.Arguments)})
	}
	slog.Info("assistant step", "provider", c.Client.Company, "model", c.Client.Model, "finish", choice.FinishReason,
		"toolCalls", len(calls), "promptTokens", reply.Usage.PromptTokens, "outputTokens", reply.Usage.CompletionTokens)
	stop := StopDone
	switch {
	case len(calls) > 0:
		stop = StopTools
	case choice.FinishReason == "length":
		stop = StopCutOff
	case choice.FinishReason == "content_filter":
		stop = StopRefused
	}
	var vendor any
	if len(calls) > 0 { // sent back unchanged: Gemini 3 needs each tool call's thought signature
		vendor = reply.RawMessage
	}
	return &Step{choice.Message.Content, calls, stop, vendor}, nil
}

func (c *Compat) request(conv Conversation) map[string]any {
	messages := []map[string]any{{"role": "system", "content": conv.System}}
	for _, e := range conv.Transcript {
		switch {
		case e.UserText != nil:
			messages = append(messages, map[string]any{"role": "user", "content": *e.UserText})
		case e.AssistantText != nil:
			messages = append(messages, map[string]any{"role": "assistant", "content": *e.AssistantText})
		case e.ModelStep != nil:
			if raw, ok := e.ModelStep.Vendor.(map[string]any); ok && raw != nil {
				messages = append(messages, raw)
			} else {
				messages = append(messages, openAIStep(e.ModelStep, true))
			}
		default:
			for _, r := range e.ToolResults {
				messages = append(messages, map[string]any{"role": "tool", "tool_call_id": r.ToolCallID, "name": r.ToolName, "content": r.Content})
			}
		}
	}
	body := map[string]any{"model": c.Client.Model, "messages": messages}
	if len(conv.Tools) > 0 {
		body["tools"] = functions(conv.Tools)
	}
	return body
}

func functions(specs []ToolSpec) []map[string]any {
	out := make([]map[string]any, len(specs))
	for i, t := range specs {
		out[i] = map[string]any{"type": "function", "function": map[string]any{"name": t.Name, "description": t.Description, "parameters": t.InputSchema}}
	}
	return out
}

// openAIStep writes a model step back; OpenAI wants arguments as a JSON string, Ollama as an object.
func openAIStep(s *Step, argumentsAsText bool) map[string]any {
	m := map[string]any{"role": "assistant", "content": s.Text}
	if len(s.ToolCalls) > 0 {
		var calls []map[string]any
		for _, c := range s.ToolCalls {
			var args any = c.Input
			if argumentsAsText {
				b, _ := json.Marshal(c.Input)
				args = string(b)
			}
			fn := map[string]any{"name": c.Name, "arguments": args}
			if argumentsAsText {
				calls = append(calls, map[string]any{"id": c.ID, "type": "function", "function": fn})
			} else {
				calls = append(calls, map[string]any{"function": fn})
			}
		}
		m["tool_calls"] = calls
	}
	return m
}

// ---------------------------------------------------------------- Ollama (self-hosted: nothing leaves our servers)

type Ollama struct {
	BaseURL, Model string
	HTTP           *http.Client
}

func (o *Ollama) Enabled() bool          { return true }
func (o *Ollama) Description() string    { return "ollama " + o.Model }
func (o *Ollama) SharesDataWith() string { return "" }

func (o *Ollama) Next(ctx context.Context, conv Conversation) (*Step, error) {
	messages := []map[string]any{{"role": "system", "content": conv.System}}
	for _, e := range conv.Transcript {
		switch {
		case e.UserText != nil:
			messages = append(messages, map[string]any{"role": "user", "content": *e.UserText})
		case e.AssistantText != nil:
			messages = append(messages, map[string]any{"role": "assistant", "content": *e.AssistantText})
		case e.ModelStep != nil:
			messages = append(messages, openAIStep(e.ModelStep, false))
		default:
			for _, r := range e.ToolResults {
				messages = append(messages, map[string]any{"role": "tool", "content": r.Content, "tool_name": r.ToolName})
			}
		}
	}
	body, _ := json.Marshal(map[string]any{"model": o.Model, "messages": messages, "tools": functions(conv.Tools), "stream": false})
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, strings.TrimRight(o.BaseURL, "/")+"/api/chat", bytes.NewReader(body))
	if err != nil {
		return nil, err
	}
	req.Header.Set("Content-Type", "application/json")
	res, err := o.HTTP.Do(req)
	if err != nil {
		return nil, err
	}
	defer res.Body.Close()
	raw, _ := io.ReadAll(io.LimitReader(res.Body, 8<<20))
	if res.StatusCode/100 != 2 {
		return nil, &ai.StatusError{Status: res.StatusCode, Body: string(raw)}
	}
	var reply struct {
		Message struct {
			Content   string `json:"content"`
			ToolCalls []struct {
				ID       string `json:"id"`
				Function struct {
					Name      string `json:"name"`
					Arguments any    `json:"arguments"`
				} `json:"function"`
			} `json:"tool_calls"`
		} `json:"message"`
		DoneReason string `json:"done_reason"`
	}
	if err := json.Unmarshal(raw, &reply); err != nil {
		return nil, err
	}
	var calls []ToolCall
	for _, c := range reply.Message.ToolCalls {
		id := c.ID
		if id == "" {
			id = web.NewUUID()
		}
		calls = append(calls, ToolCall{id, c.Function.Name, readArguments(c.Function.Arguments)})
	}
	stop := StopDone
	if len(calls) > 0 {
		stop = StopTools
	} else if reply.DoneReason == "length" {
		stop = StopCutOff
	}
	return &Step{reply.Message.Content, calls, stop, nil}, nil
}

// ---------------------------------------------------------------- Claude (official Anthropic Go SDK)

type Claude struct {
	Client anthropic.Client
	Model  string
	Effort anthropic.OutputConfigEffort
}

func NewClaude(apiKey, model, effort string, timeout time.Duration) *Claude {
	e := anthropic.OutputConfigEffortMedium
	switch strings.ToLower(strings.TrimSpace(effort)) {
	case "low":
		e = anthropic.OutputConfigEffortLow
	case "high":
		e = anthropic.OutputConfigEffortHigh
	}
	return &Claude{anthropic.NewClient(option.WithAPIKey(apiKey), option.WithRequestTimeout(timeout)), model, e}
}

func (c *Claude) Enabled() bool          { return true }
func (c *Claude) Description() string    { return "anthropic " + c.Model }
func (c *Claude) SharesDataWith() string { return "Anthropic" }

func (c *Claude) Next(ctx context.Context, conv Conversation) (*Step, error) {
	params := anthropic.MessageNewParams{
		Model:        anthropic.Model(c.Model),
		MaxTokens:    16000,
		System:       []anthropic.TextBlockParam{{Text: conv.System}},
		OutputConfig: anthropic.OutputConfigParam{Effort: c.Effort},
		Thinking:     anthropic.ThinkingConfigParamUnion{OfAdaptive: &anthropic.ThinkingConfigAdaptiveParam{}},
	}
	for _, t := range conv.Tools {
		schema := anthropic.ToolInputSchemaParam{Properties: t.InputSchema["properties"],
			ExtraFields: map[string]any{"additionalProperties": false}}
		if req, ok := t.InputSchema["required"].([]string); ok {
			schema.Required = req
		}
		params.Tools = append(params.Tools, anthropic.ToolUnionParam{OfTool: &anthropic.ToolParam{
			Name: t.Name, Description: anthropic.String(t.Description), InputSchema: schema}})
	}
	for _, e := range conv.Transcript {
		switch {
		case e.UserText != nil:
			params.Messages = append(params.Messages, anthropic.NewUserMessage(anthropic.NewTextBlock(*e.UserText)))
		case e.AssistantText != nil:
			params.Messages = append(params.Messages, anthropic.NewAssistantMessage(anthropic.NewTextBlock(*e.AssistantText)))
		case e.ModelStep != nil:
			if m, ok := e.ModelStep.Vendor.(*anthropic.Message); ok {
				params.Messages = append(params.Messages, m.ToParam()) // thinking and tool_use blocks go back as they came
			} else {
				params.Messages = append(params.Messages, anthropic.NewAssistantMessage(anthropic.NewTextBlock(e.ModelStep.Text)))
			}
		default:
			var blocks []anthropic.ContentBlockParamUnion
			for _, r := range e.ToolResults {
				blocks = append(blocks, anthropic.NewToolResultBlock(r.ToolCallID, r.Content, r.Error))
			}
			params.Messages = append(params.Messages, anthropic.NewUserMessage(blocks...))
		}
	}
	call := ai.Call{Feature: "assistant", Provider: "Anthropic", Model: c.Model}
	reply, err := ai.Do(ctx, call, func(ctx context.Context) (*anthropic.Message, error) {
		return c.Client.Messages.New(ctx, params)
	})
	if err != nil {
		return nil, err
	}
	ai.Tokens(call, reply.Usage.InputTokens, reply.Usage.OutputTokens)
	slog.Info("assistant step", "model", reply.Model, "stop", reply.StopReason, "inputTokens", reply.Usage.InputTokens,
		"outputTokens", reply.Usage.OutputTokens)
	var text strings.Builder
	var calls []ToolCall
	for _, b := range reply.Content {
		switch v := b.AsAny().(type) {
		case anthropic.TextBlock:
			text.WriteString(v.Text)
		case anthropic.ToolUseBlock:
			input := map[string]any{}
			_ = json.Unmarshal(v.Input, &input)
			calls = append(calls, ToolCall{v.ID, v.Name, input})
		}
	}
	stop := StopDone
	switch reply.StopReason {
	case anthropic.StopReasonToolUse:
		stop = StopTools
	case anthropic.StopReasonRefusal:
		stop = StopRefused
	case anthropic.StopReasonMaxTokens:
		stop = StopCutOff
	}
	return &Step{text.String(), calls, stop, reply}, nil
}
