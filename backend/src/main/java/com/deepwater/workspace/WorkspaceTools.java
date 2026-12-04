package com.deepwater.workspace;

import static com.deepwater.tools.ToolArgs.optional;
import static com.deepwater.tools.ToolArgs.prop;
import static com.deepwater.tools.ToolArgs.schema;
import static com.deepwater.tools.ToolArgs.strings;
import static com.deepwater.tools.ToolArgs.text;

import com.deepwater.tools.DeepwaterTools.Tool;
import com.deepwater.tools.ToolProvider;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.springframework.stereotype.Component;

/**
 * The owner's AI roles (deepwater-developer agents in Claude Code) read approved tasks, propose new ones, start
 * their own task and hand in evidence. There is deliberately no tool to approve, reject or accept: those are the
 * owner's moves in the workspace screen, so no AI role can approve its own work. Only the workspace owner sees these
 * tools over MCP, and Ask Deepwater never offers them.
 */
@Component
class WorkspaceTools implements ToolProvider {
    private final WorkspaceService workspace;
    private final List<Tool> tools;

    WorkspaceTools(WorkspaceService workspace) {
        this.workspace = workspace;
        var role = prop(
                "string",
                "Your role id: product-manager, ai-architect, ml-engineer, reliability-engineer or algorithm-developer.");
        this.tools = List.of(
                new Tool(
                        "workspace_tasks",
                        "AI workspace tasks",
                        "The owner's AI workspace tasks, newest first, each with status, role, objective, acceptance criteria and, "
                                + "for approved work, the hand-off text. Filter by status: PROPOSED, APPROVED, IN_PROGRESS, IN_REVIEW, DONE, REJECTED.",
                        schema(
                                Map.of("status", prop("string", "Only tasks with this status, for example APPROVED.")),
                                List.of()),
                        true,
                        (account, args) -> workspace.tasks(account, optional(args, "status"))),
                new Tool(
                        "workspace_propose_task",
                        "Propose a workspace task",
                        "Proposes a new task for the owner to approve. It does nothing until the owner approves it in the workspace.",
                        schema(
                                Map.of(
                                        "roleId",
                                        role,
                                        "title",
                                        prop("string", "Short, verb first, under 120 characters."),
                                        "product",
                                        Map.of(
                                                "type",
                                                "string",
                                                "enum",
                                                List.copyOf(new TreeSet<>(WorkspaceService.PRODUCTS))),
                                        "assignTo",
                                        prop("string", "The role that should do the work. Default: yourself."),
                                        "objective",
                                        prop("string", "What the task should achieve and why."),
                                        "acceptanceCriteria",
                                        Map.of(
                                                "type",
                                                "array",
                                                "items",
                                                Map.of("type", "string"),
                                                "description",
                                                "Testable criteria, Given/When/Then where possible.")),
                                List.of("roleId", "title", "product", "objective", "acceptanceCriteria")),
                        false,
                        (account, args) -> {
                            String me = text(args, "roleId");
                            String assignee = optional(args, "assignTo");
                            return workspace.propose(
                                    account,
                                    WorkspaceService.Actor.agent(me),
                                    new WorkspaceService.TaskInput(
                                            text(args, "title"),
                                            text(args, "product"),
                                            assignee == null ? me : assignee,
                                            text(args, "objective"),
                                            strings(args, "acceptanceCriteria")));
                        }),
                new Tool(
                        "workspace_start_task",
                        "Start a workspace task",
                        "Marks an approved task of your role as in progress. Call it before changing code.",
                        schema(
                                Map.of("roleId", role, "taskId", prop("string", "The task id.")),
                                List.of("roleId", "taskId")),
                        false,
                        (account, args) -> workspace.start(
                                account, WorkspaceService.Actor.agent(text(args, "roleId")), text(args, "taskId"))),
                new Tool(
                        "workspace_submit_evidence",
                        "Hand in a workspace task for review",
                        "Sends your in-progress task to the owner for review, with evidence: the pull request link and the real test "
                                + "result lines. Never claim tests you did not run.",
                        schema(
                                Map.of(
                                        "roleId",
                                        role,
                                        "taskId",
                                        prop("string", "The task id."),
                                        "evidence",
                                        prop("string", "Pull request link and test result lines.")),
                                List.of("roleId", "taskId", "evidence")),
                        false,
                        (account, args) -> workspace.submitEvidence(
                                account,
                                WorkspaceService.Actor.agent(text(args, "roleId")),
                                text(args, "taskId"),
                                text(args, "evidence"))));
    }

    @Override
    public List<Tool> tools() {
        return tools;
    }

    @Override
    public boolean visibleTo(String accountId) {
        return workspace.isOwner(accountId);
    }

    @Override
    public boolean offeredToAssistant() {
        return false;
    }
}
