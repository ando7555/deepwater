package ai

import (
	"bytes"
	"context"
	"encoding/json"
	"io"
	"net/http"
	"strings"
	"time"
)

// Compat is a client for an OpenAI-style chat completions API (Google Gemini, Groq, OpenRouter …). Deepwater uses
// it for the free model the owner chose; the request and response are plain JSON, so no SDK is needed.
type Compat struct {
	BaseURL, APIKey, Model, Company string
	HTTP                            *http.Client
}

// Known OpenAI-compatible endpoints for the providers the settings name.
const (
	GeminiURL   = "https://generativelanguage.googleapis.com/v1beta/openai"
	GeminiModel = "gemini-3.5-flash-lite"
)

func NewCompat(baseURL, apiKey, model, company string, timeout time.Duration) *Compat {
	return &Compat{BaseURL: strings.TrimRight(baseURL, "/"), APIKey: apiKey, Model: model, Company: company,
		HTTP: &http.Client{Timeout: timeout}}
}

// ChatResponse is the part of a chat completion Deepwater reads.
type ChatResponse struct {
	Choices []struct {
		Message struct {
			Content   string     `json:"content"`
			ToolCalls []ToolCall `json:"tool_calls"`
		} `json:"message"`
		FinishReason string `json:"finish_reason"`
	} `json:"choices"`
	// RawMessage is the first choice's message exactly as it came, so a tool-using conversation can send it back
	// unchanged (Gemini 3 needs each tool call's thought signature returned).
	RawMessage map[string]any `json:"-"`
	Usage      struct {
		PromptTokens     int64 `json:"prompt_tokens"`
		CompletionTokens int64 `json:"completion_tokens"`
	} `json:"usage"`
}

// ToolCall is one function call the model asked for.
type ToolCall struct {
	ID       string `json:"id"`
	Type     string `json:"type"`
	Function struct {
		Name      string `json:"name"`
		Arguments string `json:"arguments"`
	} `json:"function"`
}

// Chat posts body to /chat/completions with retry (Do) and token counting.
func (c *Compat) Chat(ctx context.Context, feature string, body map[string]any) (*ChatResponse, error) {
	call := Call{Feature: feature, Provider: c.Company, Model: c.Model}
	payload, err := json.Marshal(body)
	if err != nil {
		return nil, err
	}
	resp, err := Do(ctx, call, func(ctx context.Context) (*ChatResponse, error) {
		req, _ := http.NewRequestWithContext(ctx, http.MethodPost, c.BaseURL+"/chat/completions", bytes.NewReader(payload))
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("Authorization", "Bearer "+c.APIKey)
		res, err := c.HTTP.Do(req)
		if err != nil {
			return nil, err
		}
		defer res.Body.Close()
		raw, _ := io.ReadAll(io.LimitReader(res.Body, 8<<20))
		if res.StatusCode/100 != 2 {
			return nil, &StatusError{Status: res.StatusCode, Body: string(raw)}
		}
		var out ChatResponse
		if err := json.Unmarshal(raw, &out); err != nil {
			return nil, err
		}
		var aux struct {
			Choices []struct {
				Message map[string]any `json:"message"`
			} `json:"choices"`
		}
		if json.Unmarshal(raw, &aux) == nil && len(aux.Choices) > 0 {
			out.RawMessage = aux.Choices[0].Message
		}
		return &out, nil
	})
	if err != nil {
		return nil, err
	}
	Tokens(call, resp.Usage.PromptTokens, resp.Usage.CompletionTokens)
	return resp, nil
}
