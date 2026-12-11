// Package tools is the one list of things an AI may do for a signed-in member (Java: com.deepwater.tools). The MCP
// server and the "Ask Deepwater" assistant both call these tools; other modules add theirs through Provider.
package tools

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"regexp"
	"slices"
	"strconv"
	"strings"

	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// Handler runs a tool for one account. A *web.Error is a business answer the model can read.
type Handler func(ctx context.Context, accountID string, args map[string]any) (any, error)

// Tool is one tool: name, what it does (the model reads this), the JSON Schema of its arguments, and the code.
type Tool struct {
	Name        string
	Title       string
	Description string
	InputSchema map[string]any
	ReadOnly    bool
	Handler     Handler
}

// Descriptor is the MCP tools/list entry.
func (t *Tool) Descriptor() map[string]any {
	return map[string]any{"name": t.Name, "title": t.Title, "description": t.Description, "inputSchema": t.InputSchema,
		"annotations": map[string]any{"readOnlyHint": t.ReadOnly, "destructiveHint": false, "openWorldHint": false}}
}

// Provider lets another module add tools (the Java ToolProvider SPI, which broke a module cycle).
type Provider interface {
	Tools() []*Tool
	// VisibleTo says whether this account may see and call the tools over MCP.
	VisibleTo(ctx context.Context, accountID string) bool
	// OfferedToAssistant says whether Ask Deepwater may offer the tools.
	OfferedToAssistant() bool
}

// Registry holds every tool in order, and which provider added each.
type Registry struct {
	order      []string
	tools      map[string]*Tool
	providerOf map[string]Provider
}

// Outcome is one call's result as text for a model: the JSON, or the reason it failed.
type Outcome struct {
	Text  string
	Error bool
}

// NewRegistry adds the built-in tools, then each provider's, then keeps only `enabled` (empty = all).
func NewRegistry(builtIn []*Tool, providers []Provider, enabled []string) (*Registry, error) {
	r := &Registry{tools: map[string]*Tool{}, providerOf: map[string]Provider{}}
	for _, t := range builtIn {
		r.add(t)
	}
	for _, p := range providers {
		for _, t := range p.Tools() {
			r.add(t)
			r.providerOf[t.Name] = p
		}
	}
	if len(enabled) > 0 {
		var unknown []string
		for _, n := range enabled {
			if r.tools[n] == nil {
				unknown = append(unknown, n)
			}
		}
		if len(unknown) > 0 {
			return nil, fmt.Errorf("DEEPWATER_TOOLS_ENABLED names unknown tools: %v", unknown)
		}
		r.order = slices.DeleteFunc(r.order, func(n string) bool { return !slices.Contains(enabled, n) })
	}
	return r, nil
}

func (r *Registry) add(t *Tool) {
	if r.tools[t.Name] == nil {
		r.order = append(r.order, t.Name)
	}
	r.tools[t.Name] = t
}

// Find returns an enabled tool, or nil.
func (r *Registry) Find(name string) *Tool {
	if !slices.Contains(r.order, name) {
		return nil
	}
	return r.tools[name]
}

func (r *Registry) VisibleTo(ctx context.Context, t *Tool, accountID string) bool {
	p := r.providerOf[t.Name]
	return p == nil || p.VisibleTo(ctx, accountID)
}

// ListFor is the MCP tools/list answer for one account.
func (r *Registry) ListFor(ctx context.Context, accountID string) []map[string]any {
	out := []map[string]any{}
	for _, n := range r.order {
		if t := r.tools[n]; r.VisibleTo(ctx, t, accountID) {
			out = append(out, t.Descriptor())
		}
	}
	return out
}

// ForAssistant is every tool a provider has not kept out of Ask Deepwater (the owner's workspace tools are).
func (r *Registry) ForAssistant() []*Tool {
	var out []*Tool
	for _, n := range r.order {
		if p := r.providerOf[n]; p == nil || p.OfferedToAssistant() {
			out = append(out, r.tools[n])
		}
	}
	return out
}

// Call runs a tool as accountID. Business refusals come back as an error outcome the model can explain;
// unexpected failures are logged, not leaked.
func (r *Registry) Call(ctx context.Context, accountID string, t *Tool, args map[string]any) Outcome {
	// A signed-in caller can only run tools for their own account (Java checked the SecurityContext).
	if me := web.AccountFrom(ctx); me != nil && me.ID != accountID {
		slog.Warn("tool refused: called for another account than the signed-in one", "tool", t.Name)
		return Outcome{"This tool can only be used for your own account.", true}
	}
	if args == nil {
		args = map[string]any{}
	}
	result, err := t.Handler(ctx, accountID, args)
	if err != nil {
		var we *web.Error
		if errors.As(err, &we) {
			if we.Status == 403 {
				return Outcome{"Your account does not have access to this tool.", true}
			}
			return Outcome{we.Detail, true}
		}
		slog.Warn("tool failed", "tool", t.Name, "error", err)
		return Outcome{"The tool failed on the Deepwater side. Try again later.", true}
	}
	b, err := store.Marshal(result)
	if err != nil {
		return Outcome{"The tool failed on the Deepwater side. Try again later.", true}
	}
	return Outcome{string(b), false}
}

// ---------------------------------------------------------------- argument helpers (Java: ToolArgs)

// Schema builds an object schema that allows no other properties.
func Schema(properties map[string]any, required ...string) map[string]any {
	s := map[string]any{"type": "object", "properties": properties, "additionalProperties": false}
	if len(required) > 0 {
		s["required"] = required
	}
	return s
}

func Prop(typ, description string) map[string]any {
	return map[string]any{"type": typ, "description": description}
}

// Text reads a required string; a missing value is a 400 the model can read and correct.
func Text(args map[string]any, name string) (string, error) {
	if s, ok := args[name].(string); ok && strings.TrimSpace(s) != "" {
		return s, nil
	}
	return "", web.BadRequest(`"` + name + `" is required.`)
}

func Optional(args map[string]any, name string) string {
	if s, ok := args[name].(string); ok && strings.TrimSpace(s) != "" {
		return s
	}
	return ""
}

func Strings(args map[string]any, name string) ([]string, error) {
	list, ok := args[name].([]any)
	if !ok {
		return nil, web.BadRequest(name + " must be a list of strings.")
	}
	out := make([]string, len(list))
	for i, v := range list {
		out[i] = fmt.Sprint(v)
	}
	return out, nil
}

var intText = regexp.MustCompile(`^-?\d{1,9}$`)

// Integer accepts numbers and numbers sent as text (small local models do that).
func Integer(args map[string]any, name string) *int {
	switch v := args[name].(type) {
	case float64:
		n := int(v)
		return &n
	case int64:
		n := int(v)
		return &n
	case string:
		if t := strings.TrimSpace(v); intText.MatchString(t) {
			n, _ := strconv.Atoi(t)
			return &n
		}
	}
	return nil
}

func Bool(args map[string]any, name string) *bool {
	switch v := args[name].(type) {
	case bool:
		return &v
	case string:
		if strings.EqualFold(v, "true") || strings.EqualFold(v, "false") {
			b := strings.EqualFold(v, "true")
			return &b
		}
	}
	return nil
}
