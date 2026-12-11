// Package mcp is Deepwater's MCP server (Model Context Protocol) in its simplest, stateless "Streamable HTTP" form:
// the client POSTs one JSON-RPC 2.0 message to /mcp and gets one JSON answer back. Authentication is the Deepwater
// session token as "Authorization: Bearer <token>", checked on every request (Java: McpController).
package mcp

import (
	"context"
	"encoding/json"
	"io"
	"net/http"
	"slices"

	"github.com/ando7555/deepwater/backend-go/internal/store"
	"github.com/ando7555/deepwater/backend-go/internal/tools"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

var protocolVersions = []string{"2025-11-25", "2025-06-18", "2025-03-26"}

type Server struct {
	Tools   *tools.Registry
	Version string
}

func (s *Server) Routes(mux *http.ServeMux) {
	mux.HandleFunc("POST /mcp", s.handle)
	notAllowed := func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Allow", "POST")
		w.WriteHeader(http.StatusMethodNotAllowed)
	}
	mux.HandleFunc("GET /mcp", notAllowed) // no server-to-client stream in this version; the spec allows 405
	mux.HandleFunc("DELETE /mcp", notAllowed)
}

type message struct {
	JSONRPC string          `json:"jsonrpc"`
	ID      json.RawMessage `json:"id"`
	Method  *string         `json:"method"`
	Params  json.RawMessage `json:"params"`
}

func (s *Server) handle(w http.ResponseWriter, r *http.Request) {
	// web.WithAccount already resolved the Bearer token for every path; /mcp answers 401 itself, in JSON-RPC form.
	me := web.AccountFrom(r.Context())
	if me == nil {
		w.Header().Set("WWW-Authenticate", `Bearer realm="deepwater"`)
		write(w, http.StatusUnauthorized, failure(nil, -32001, "Send your Deepwater session token as Authorization: Bearer <token>."))
		return
	}
	raw, _ := io.ReadAll(io.LimitReader(r.Body, 1<<20))
	var m message
	if json.Unmarshal(raw, &m) != nil || m.JSONRPC != "2.0" || m.Method == nil {
		write(w, http.StatusBadRequest, failure(nil, -32600, "Send one JSON-RPC 2.0 request."))
		return
	}
	// Notifications (no id), such as notifications/initialized, need no answer.
	if len(m.ID) == 0 || string(m.ID) == "null" {
		w.WriteHeader(http.StatusAccepted)
		return
	}
	ctx, account := r.Context(), me.ID
	var answer *store.Ordered
	switch *m.Method {
	case "initialize":
		answer = result(m.ID, s.initialize(m.Params))
	case "ping":
		answer = result(m.ID, map[string]any{})
	case "tools/list":
		answer = result(m.ID, map[string]any{"tools": s.Tools.ListFor(ctx, account)})
	case "tools/call":
		answer = s.call(ctx, m.ID, account, m.Params)
	default:
		answer = failure(m.ID, -32601, "Unknown method: "+*m.Method)
	}
	write(w, http.StatusOK, answer)
}

func (s *Server) initialize(params json.RawMessage) *store.Ordered {
	var p struct {
		ProtocolVersion string `json:"protocolVersion"`
	}
	_ = json.Unmarshal(params, &p)
	chosen := protocolVersions[0]
	if slices.Contains(protocolVersions, p.ProtocolVersion) {
		chosen = p.ProtocolVersion
	}
	return (&store.Ordered{}).Set("protocolVersion", chosen).
		Set("capabilities", map[string]any{"tools": map[string]any{"listChanged": false}}).
		Set("serverInfo", map[string]any{"name": "deepwater", "title": "Deepwater", "version": s.Version}).
		Set("instructions", "Tools for the signed-in Deepwater member: Echo language learning (overview, phrase cards, "+
			"adding a card), Harbor jobs (matched jobs, application tracker), Polish B1 practice results, and their own "+
			"Amber profile. Every tool sees only this member's data.")
}

func (s *Server) call(ctx context.Context, id json.RawMessage, account string, params json.RawMessage) *store.Ordered {
	var p struct {
		Name      string         `json:"name"`
		Arguments map[string]any `json:"arguments"`
	}
	_ = json.Unmarshal(params, &p)
	// A tool this account may not see is "unknown", the same as in tools/list.
	t := s.Tools.Find(p.Name)
	if t == nil || !s.Tools.VisibleTo(ctx, t, account) {
		return failure(id, -32602, "Unknown tool: "+p.Name)
	}
	out := s.Tools.Call(ctx, account, t, p.Arguments)
	return result(id, map[string]any{"content": []map[string]any{{"type": "text", "text": out.Text}}, "isError": out.Error})
}

func result(id json.RawMessage, v any) *store.Ordered {
	return (&store.Ordered{}).Set("jsonrpc", "2.0").Set("id", id).Set("result", v)
}

func failure(id json.RawMessage, code int, msg string) *store.Ordered {
	var idv any = id
	if id == nil {
		idv = nil
	}
	return (&store.Ordered{}).Set("jsonrpc", "2.0").Set("id", idv).Set("error", map[string]any{"code": code, "message": msg})
}

func write(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(v)
}
