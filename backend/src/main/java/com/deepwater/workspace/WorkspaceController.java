package com.deepwater.workspace;

import com.deepwater.platform.security.SignedInAccount;
import com.deepwater.workspace.WorkspaceService.Actor;
import com.deepwater.workspace.WorkspaceService.TaskInput;
import com.deepwater.workspace.WorkspaceService.TaskView;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * The owner's AI workspace screen. Every move here is the owner's own, so this is the only door that can approve,
 * reject, accept or send back. AI roles reach the workspace through the MCP tools instead (see DeepwaterTools).
 */
@RestController
@RequestMapping("/api/v1/workspace")
public class WorkspaceController {
    private static final String AUTH = "Authorization";
    private final WorkspaceService workspace;
    private final AgentRoles roles;
    private final WorkspaceVoice voice;
    private final WorkspaceNews news;
    private final StoryAutopilot autopilot;

    public WorkspaceController(
            WorkspaceService workspace,
            AgentRoles roles,
            WorkspaceVoice voice,
            WorkspaceNews news,
            StoryAutopilot autopilot) {
        this.workspace = workspace;
        this.autopilot = autopilot;
        this.roles = roles;
        this.voice = voice;
        this.news = news;
    }

    /** The AI news knowledge base as the owner sees it: with which items were recombined and how each feed did. */
    @GetMapping("/news")
    @PreAuthorize("hasRole('OWNER')")
    WorkspaceNews.Overview news(
            @AuthenticationPrincipal SignedInAccount me,
            @RequestParam(required = false) String topic,
            @RequestParam(required = false) String product) {
        return news.overview(me.id(), topic, product);
    }

    /** Reads the feeds again now, in the background. */
    @PostMapping("/news/refresh")
    @PreAuthorize("hasRole('OWNER')")
    Message refreshNews(@AuthenticationPrincipal SignedInAccount me) {
        return new Message(news.refresh(me.id()));
    }

    /** One role turns news items into task proposals (they wait for approval on the board). */
    @PostMapping("/news/recombine")
    @PreAuthorize("hasRole('OWNER')")
    WorkspaceNews.Recombined recombine(
            @AuthenticationPrincipal SignedInAccount me, @RequestBody RecombineRequest body) {
        return news.recombine(me.id(), body == null ? null : body.roleId(), body == null ? null : body.newsIds());
    }

    record RecombineRequest(String roleId, List<String> newsIds) {}

    record Message(String message) {}

    /**
     * One turn in the voice room. The browser sends what the owner said (as text, from speech recognition) with the
     * recent conversation; the role answers in a few spoken sentences, which the browser reads aloud.
     */
    @PostMapping("/roles/{roleId}/talk")
    @PreAuthorize("hasRole('OWNER')")
    WorkspaceVoice.Reply talk(
            @AuthenticationPrincipal SignedInAccount me, @PathVariable String roleId, @RequestBody TalkRequest body) {
        return voice.talk(me.id(), roleId, body == null ? null : body.messages(), body == null ? null : body.text());
    }

    /** {@code text}: what the owner just said, continuing the saved conversation. {@code messages}: a full context instead. */
    record TalkRequest(List<com.deepwater.assistant.AssistantService.ChatMessage> messages, String text) {}

    /** The saved conversation with one role, so it can be continued later. */
    @GetMapping("/roles/{roleId}/talk")
    @PreAuthorize("hasRole('OWNER')")
    Conversation conversation(@AuthenticationPrincipal SignedInAccount me, @PathVariable String roleId) {
        return new Conversation(voice.conversation(me.id(), roleId));
    }

    /** Starts a new conversation with one role. */
    @org.springframework.web.bind.annotation.DeleteMapping("/roles/{roleId}/talk")
    org.springframework.http.ResponseEntity<Void> forget(
            @AuthenticationPrincipal SignedInAccount me, @PathVariable String roleId) {
        voice.forget(me.id(), roleId);
        return org.springframework.http.ResponseEntity.noContent().build();
    }

    /** Whether the signed-in account may open the workspace; the app shows the entry point only when true. */
    @GetMapping("/access")
    Access access(@AuthenticationPrincipal SignedInAccount me) {
        return new Access(me.has(SignedInAccount.Role.OWNER));
    }

    @GetMapping("/roles")
    @PreAuthorize("hasRole('OWNER')")
    List<AgentRoles.AgentRole> roles(@AuthenticationPrincipal SignedInAccount me) {
        workspace.requireOwner(me.id());
        return roles.all();
    }

    @GetMapping("/tasks")
    @PreAuthorize("hasRole('OWNER')")
    List<TaskView> tasks(@AuthenticationPrincipal SignedInAccount me, @RequestParam(required = false) String status) {
        return workspace.tasks(me.id(), status);
    }

    @GetMapping("/tasks/{id}")
    @PreAuthorize("hasRole('OWNER')")
    TaskView task(@AuthenticationPrincipal SignedInAccount me, @PathVariable String id) {
        return workspace.task(me.id(), id);
    }

    @PostMapping("/tasks")
    @PreAuthorize("hasRole('OWNER')")
    TaskView propose(@AuthenticationPrincipal SignedInAccount me, @RequestBody TaskInput body) {
        return workspace.propose(me.id(), Actor.owner(), body);
    }

    @PutMapping("/tasks/{id}")
    @PreAuthorize("hasRole('OWNER')")
    TaskView edit(@AuthenticationPrincipal SignedInAccount me, @PathVariable String id, @RequestBody EditRequest body) {
        return workspace.edit(me.id(), id, version(body.version()), body.task());
    }

    @PostMapping("/tasks/{id}/approve")
    @PreAuthorize("hasRole('OWNER')")
    TaskView approve(
            @AuthenticationPrincipal SignedInAccount me, @PathVariable String id, @RequestBody MoveRequest body) {
        return autopilot.approve(me.id(), id, version(body.version()));
    }

    /** Whether approved tasks go to GitHub by themselves (story autopilot), and where. */
    @GetMapping("/autopilot")
    @PreAuthorize("hasRole('OWNER')")
    StoryAutopilot.Status autopilot(@AuthenticationPrincipal SignedInAccount me) {
        return autopilot.status(me.id());
    }

    /** Reads GitHub now instead of waiting for the next check. */
    @PostMapping("/autopilot/sync")
    @PreAuthorize("hasRole('OWNER')")
    Moved syncAutopilot(@AuthenticationPrincipal SignedInAccount me) {
        return new Moved(autopilot.sync(me.id()));
    }

    /** Opens the GitHub issue for an approved task (also the retry when GitHub failed at approval). */
    @PostMapping("/tasks/{id}/autopilot")
    @PreAuthorize("hasRole('OWNER')")
    TaskView openStory(@AuthenticationPrincipal SignedInAccount me, @PathVariable String id) {
        return autopilot.openStory(me.id(), id);
    }

    /** Second gate: the grilled spec is good; the autopilot may write code. */
    @PostMapping("/tasks/{id}/approve-spec")
    @PreAuthorize("hasRole('OWNER')")
    TaskView approveSpec(
            @AuthenticationPrincipal SignedInAccount me, @PathVariable String id, @RequestBody MoveRequest body) {
        return autopilot.approveSpec(me.id(), id, version(body.version()));
    }

    @PostMapping("/tasks/{id}/redo-spec")
    @PreAuthorize("hasRole('OWNER')")
    TaskView redoSpec(
            @AuthenticationPrincipal SignedInAccount me, @PathVariable String id, @RequestBody MoveRequest body) {
        return autopilot.redoSpec(me.id(), id, version(body.version()), body.note());
    }

    record Moved(int moved) {}

    @PostMapping("/tasks/{id}/reject")
    @PreAuthorize("hasRole('OWNER')")
    TaskView reject(
            @AuthenticationPrincipal SignedInAccount me, @PathVariable String id, @RequestBody MoveRequest body) {
        return workspace.reject(me.id(), id, version(body.version()), body.note());
    }

    @PostMapping("/tasks/{id}/start")
    @PreAuthorize("hasRole('OWNER')")
    TaskView start(@AuthenticationPrincipal SignedInAccount me, @PathVariable String id) {
        return workspace.start(me.id(), Actor.owner(), id);
    }

    @PostMapping("/tasks/{id}/evidence")
    @PreAuthorize("hasRole('OWNER')")
    TaskView evidence(
            @AuthenticationPrincipal SignedInAccount me, @PathVariable String id, @RequestBody MoveRequest body) {
        return workspace.submitEvidence(me.id(), Actor.owner(), id, body.note());
    }

    @PostMapping("/tasks/{id}/accept")
    @PreAuthorize("hasRole('OWNER')")
    TaskView accept(
            @AuthenticationPrincipal SignedInAccount me, @PathVariable String id, @RequestBody MoveRequest body) {
        return workspace.accept(me.id(), id, version(body.version()));
    }

    @PostMapping("/tasks/{id}/send-back")
    @PreAuthorize("hasRole('OWNER')")
    TaskView sendBack(
            @AuthenticationPrincipal SignedInAccount me, @PathVariable String id, @RequestBody MoveRequest body) {
        return autopilot.sendBack(me.id(), id, version(body.version()), body.note());
    }

    record MoveRequest(Integer version, String note) {}

    record EditRequest(Integer version, TaskInput task) {}

    private static int version(Integer version) {
        if (version == null)
            throw new ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST,
                    "Send the task version you saw, so a stale screen cannot overwrite a newer change.");
        return version;
    }

    record Conversation(List<WorkspaceVoice.Turn> turns) {}

    record Access(boolean owner) {}
}
