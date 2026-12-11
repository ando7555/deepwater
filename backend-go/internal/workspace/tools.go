package workspace

import (
	"context"
	"log/slog"

	"github.com/ando7555/deepwater/backend-go/internal/tools"
)

// Tools lets the owner's AI roles read tasks, propose new ones, start their own task and hand in evidence. There
// is deliberately no tool to approve, reject or accept. Only the owner sees these over MCP, and Ask Deepwater never
// offers them (Java: WorkspaceTools, a ToolProvider).
type Tools struct {
	Workspace *Service
	tools     []*tools.Tool
}

func NewTools(w *Service) *Tools {
	role := tools.Prop("string",
		"Your role id: product-manager, ai-architect, ml-engineer, reliability-engineer or algorithm-developer.")
	taskID := tools.Prop("string", "The task id.")
	return &Tools{Workspace: w, tools: []*tools.Tool{
		{
			Name:  "workspace_tasks",
			Title: "AI workspace tasks",
			Description: "The owner's AI workspace tasks, newest first, each with status, role, objective, acceptance criteria and, " +
				"for approved work, the hand-off text. Filter by status: PROPOSED, APPROVED, IN_PROGRESS, IN_REVIEW, DONE, REJECTED.",
			InputSchema: tools.Schema(map[string]any{
				"status": tools.Prop("string", "Only tasks with this status, for example APPROVED."),
			}),
			ReadOnly: true,
			Handler: func(ctx context.Context, account string, args map[string]any) (any, error) {
				return w.Tasks(ctx, account, tools.Optional(args, "status"))
			},
		},
		{
			Name:        "workspace_propose_task",
			Title:       "Propose a workspace task",
			Description: "Proposes a new task for the owner to approve. It does nothing until the owner approves it in the workspace.",
			InputSchema: tools.Schema(map[string]any{
				"roleId":    role,
				"title":     tools.Prop("string", "Short, verb first, under 120 characters."),
				"product":   map[string]any{"type": "string", "enum": Products},
				"assignTo":  tools.Prop("string", "The role that should do the work. Default: yourself."),
				"objective": tools.Prop("string", "What the task should achieve and why."),
				"acceptanceCriteria": map[string]any{"type": "array", "items": map[string]any{"type": "string"},
					"description": "Testable criteria, Given/When/Then where possible."},
			}, "roleId", "title", "product", "objective", "acceptanceCriteria"),
			Handler: func(ctx context.Context, account string, args map[string]any) (any, error) {
				in, me, err := proposal(args)
				if err != nil {
					return nil, err
				}
				return w.Propose(ctx, account, Agent(me), in)
			},
		},
		{
			Name:        "workspace_start_task",
			Title:       "Start a workspace task",
			Description: "Marks an approved task of your role as in progress. Call it before changing code.",
			InputSchema: tools.Schema(map[string]any{"roleId": role, "taskId": taskID}, "roleId", "taskId"),
			Handler: func(ctx context.Context, account string, args map[string]any) (any, error) {
				me, err := tools.Text(args, "roleId")
				if err != nil {
					return nil, err
				}
				id, err := tools.Text(args, "taskId")
				if err != nil {
					return nil, err
				}
				return w.Start(ctx, account, Agent(me), id)
			},
		},
		{
			Name:  "workspace_submit_evidence",
			Title: "Hand in a workspace task for review",
			Description: "Sends your in-progress task to the owner for review, with evidence: the pull request link and the real test " +
				"result lines. Never claim tests you did not run.",
			InputSchema: tools.Schema(map[string]any{
				"roleId": role, "taskId": taskID, "evidence": tools.Prop("string", "Pull request link and test result lines."),
			}, "roleId", "taskId", "evidence"),
			Handler: func(ctx context.Context, account string, args map[string]any) (any, error) {
				var v [3]string
				for i, name := range []string{"roleId", "taskId", "evidence"} {
					s, err := tools.Text(args, name)
					if err != nil {
						return nil, err
					}
					v[i] = s
				}
				return w.SubmitEvidence(ctx, account, Agent(v[0]), v[1], v[2])
			},
		},
	}}
}

func proposal(args map[string]any) (*TaskInput, string, error) {
	var v [4]string
	for i, name := range []string{"roleId", "title", "product", "objective"} {
		s, err := tools.Text(args, name)
		if err != nil {
			return nil, "", err
		}
		v[i] = s
	}
	criteria, err := tools.Strings(args, "acceptanceCriteria")
	if err != nil {
		return nil, "", err
	}
	assignee := tools.Optional(args, "assignTo")
	if assignee == "" {
		assignee = v[0]
	}
	return &TaskInput{v[1], v[2], assignee, v[3], criteria}, v[0], nil
}

func (t *Tools) Tools() []*tools.Tool { return t.tools }

func (t *Tools) VisibleTo(ctx context.Context, accountID string) bool {
	ok, err := t.Workspace.IsOwner(ctx, accountID)
	if err != nil {
		slog.Warn("workspace owner check failed", "error", err)
	}
	return ok
}

func (t *Tools) OfferedToAssistant() bool { return false }
