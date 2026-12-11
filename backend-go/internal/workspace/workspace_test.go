package workspace

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestOnlyTheDrawnMovesAreAllowed(t *testing.T) {
	allowed := map[[2]Status]bool{
		{Proposed, Approved}: true, {Proposed, Rejected}: true, {Approved, InProgress}: true, {Approved, Proposed}: true,
		{InProgress, InReview}: true, {InReview, Done}: true, {InReview, InProgress}: true,
	}
	all := []Status{Proposed, Approved, Rejected, InProgress, InReview, Done}
	for _, from := range all {
		for _, to := range all {
			if got := from.CanMoveTo(to); got != allowed[[2]Status{from, to}] {
				t.Errorf("%s -> %s = %v", from, to, got)
			}
		}
	}
}

func TestTheRepositoryRolesLoadAndNoneCanApprove(t *testing.T) {
	roles, err := LoadRoles("../../../ai-workspace/roles.json")
	if err != nil {
		t.Fatal(err)
	}
	if len(roles.All()) != 5 || roles.Find("product-manager") == nil {
		t.Fatalf("roles = %+v", roles.All())
	}
	if roles.Allows("product-manager", "workspace_start_task") || !roles.Allows("ai-architect", "workspace_start_task") {
		t.Error("tool rights differ from roles.json")
	}
	bad := filepath.Join(t.TempDir(), "roles.json")
	_ = os.WriteFile(bad, []byte(`[{"id":"x","tools":["workspace_approve_task"]}]`), 0o644)
	if _, err := LoadRoles(bad); err == nil || !strings.Contains(err.Error(), "approve") {
		t.Errorf("an approve tool must be refused: %v", err)
	}
}

func TestApprovalIsBoundToTheExactText(t *testing.T) {
	a := TaskInput{"Write the guide", "PLATFORM", "ai-architect", "Explain Go", []string{"It compiles"}}
	b := a
	b.AcceptanceCriteria = []string{"It compiles", "It runs"}
	if hashInput(a) != hashInput(a) || hashInput(a) == hashInput(b) {
		t.Error("hash must change with the text and only with the text")
	}
}

func TestHandoffTellsTheAgentWhatToCall(t *testing.T) {
	h := Handoff("t1", "Write the guide", "PLATFORM", "ai-architect", "Explain Go", []string{"It compiles"}, "AI architect")
	for _, want := range []string{"/deepwater-developer:feature Write the guide", "working as the AI architect agent (ai-architect)",
		"- It compiles\n", "workspace_start_task with taskId t1 and roleId ai-architect", "Do not merge or deploy."} {
		if !strings.Contains(h, want) {
			t.Errorf("handoff misses %q:\n%s", want, h)
		}
	}
}

func TestVoiceToolsHideTheRoleID(t *testing.T) {
	s := NewTools(nil).tools[1].InputSchema
	out := withoutRoleID(s)
	if _, ok := out["properties"].(map[string]any)["roleId"]; ok {
		t.Error("roleId still in properties")
	}
	for _, r := range out["required"].([]string) {
		if r == "roleId" {
			t.Error("roleId still required")
		}
	}
	if _, ok := s["properties"].(map[string]any)["roleId"]; !ok {
		t.Error("the original schema must not change")
	}
}
