package app

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
	"time"

	"github.com/ando7555/deepwater/backend-go/internal/config"
)

// TestEndToEnd runs the whole backend against a real PostgreSQL, like the Java PostgresIntegrationTest. It needs
// TEST_DB_URL (for example postgres://localhost:5433/deepwater) and is skipped without it.
func TestEndToEnd(t *testing.T) {
	url := os.Getenv("TEST_DB_URL")
	if url == "" {
		t.Skip("TEST_DB_URL is not set")
	}
	t.Setenv("DB_URL", url)
	t.Setenv("DEEPWATER_RESOURCES", "../../../backend/src/main/resources")
	t.Setenv("DEEPWATER_WORKSPACE_ROLES", "../../../ai-workspace/roles.json")
	t.Setenv("MAIL_PROVIDER", "none")
	t.Setenv("HARBOR_COMPANY_JOBS_ENABLED", "false")
	t.Setenv("ASSISTANT_PROVIDER", "off")
	stamp := time.Now().UnixNano()
	owner := fmt.Sprintf("owner-%d@example.com", stamp)
	t.Setenv("DEEPWATER_WORKSPACE_OWNER_EMAIL", owner)

	a, err := New(context.Background(), config.Load())
	if err != nil {
		t.Fatal(err)
	}
	defer a.Close()
	srv := httptest.NewServer(a.Handler)
	defer srv.Close()

	call := func(method, path, token string, body any) (int, map[string]any, string) {
		t.Helper()
		var in bytes.Buffer
		if body != nil {
			_ = json.NewEncoder(&in).Encode(body)
		}
		req, _ := http.NewRequest(method, srv.URL+path, &in)
		req.Header.Set("Content-Type", "application/json")
		if token != "" {
			req.Header.Set("Authorization", "Bearer "+token)
		}
		res, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		defer res.Body.Close()
		var raw bytes.Buffer
		_, _ = raw.ReadFrom(res.Body)
		out := map[string]any{}
		_ = json.Unmarshal(raw.Bytes(), &out)
		return res.StatusCode, out, raw.String()
	}
	register := func(email string) string {
		code, out, raw := call("POST", "/api/v1/auth/register", "", map[string]string{
			"name": "Test", "email": email, "password": "correct horse battery"})
		if code != 200 {
			t.Fatalf("register %s: %d %s", email, code, raw)
		}
		return out["token"].(string)
	}

	if code, out, _ := call("GET", "/actuator/health", "", nil); code != 200 || out["status"] != "UP" {
		t.Fatalf("health: %d %v", code, out)
	}
	if code, out, _ := call("GET", "/api/v1/harbor/jobs", "", nil); code != 401 || out["requestId"] == nil {
		t.Fatalf("sign-in check: %d %v", code, out)
	}
	learner := register(fmt.Sprintf("learner-%d@example.com", stamp))
	boss := register(owner)

	// GraphQL with the Java schema
	if code, _, raw := call("POST", "/graphql", learner, map[string]string{"query": "{ echoHome { onboarded totalAttempts } }"}); code != 200 || !strings.Contains(raw, `"onboarded":false`) {
		t.Errorf("graphql: %d %s", code, raw)
	}
	// MCP: the owner sees the workspace tools, a learner does not
	countTools := func(token string) int {
		_, out, raw := call("POST", "/mcp", token, map[string]any{"jsonrpc": "2.0", "id": 1, "method": "tools/list"})
		result, ok := out["result"].(map[string]any)
		if !ok {
			t.Fatalf("tools/list: %s", raw)
		}
		return len(result["tools"].([]any))
	}
	if l, o := countTools(learner), countTools(boss); l != 9 || o != 13 {
		t.Errorf("tools: learner %d, owner %d", l, o)
	}
	// Workspace: owner only, and approving needs the version
	if code, _, _ := call("GET", "/api/v1/workspace/tasks", learner, nil); code != 403 {
		t.Errorf("learner workspace: %d", code)
	}
	code, task, raw := call("POST", "/api/v1/workspace/tasks", boss, map[string]any{"title": "Try the Go backend",
		"product": "platform", "roleId": "reliability-engineer", "objective": "Run it", "acceptanceCriteria": []string{"It starts"}})
	if code != 200 || task["status"] != "PROPOSED" {
		t.Fatalf("propose: %d %s", code, raw)
	}
	id := task["id"].(string)
	if code, _, _ := call("POST", "/api/v1/workspace/tasks/"+id+"/approve", boss, map[string]any{}); code != 400 {
		t.Errorf("approve without version: %d", code)
	}
	if code, out, _ := call("POST", "/api/v1/workspace/tasks/"+id+"/approve", boss, map[string]any{"version": 0}); code != 200 || out["handoff"] == nil {
		t.Errorf("approve: %d %v", code, out)
	}
	// Assistant: off, so the stream explains that and finishes
	if code, out, _ := call("GET", "/api/v1/assistant", learner, nil); code != 200 || out["enabled"] != false {
		t.Errorf("assistant status: %d %v", code, out)
	}
	code, _, raw = call("POST", "/api/v1/assistant/runs", learner, map[string]any{"messages": []map[string]string{{"role": "user", "content": "hi"}}})
	if code != 200 || !strings.Contains(raw, `"RUN_FINISHED"`) || !strings.Contains(raw, "switched off") {
		t.Errorf("assistant run: %d %s", code, raw)
	}
	// Pricing is public
	if code, _, _ := call("GET", "/api/v1/pricing", "", nil); code != 200 {
		t.Errorf("pricing: %d", code)
	}
}
