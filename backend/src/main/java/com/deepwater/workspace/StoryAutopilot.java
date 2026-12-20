package com.deepwater.workspace;

import com.deepwater.workspace.WorkspaceService.StoryState;
import com.deepwater.workspace.WorkspaceService.TaskView;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * The story autopilot: a board task goes from the owner's approval to a draft pull request without copy and paste,
 * with two owner gates (approve the story, approve the grilled spec) and the owner's review at the end.
 * <pre>
 * owner approves ─► GitHub issue, label ai-story ─► Action writes + grills the spec, label spec-ready ─► SPEC_REVIEW
 * owner approves spec ─► label ai-build ─► Action builds on story/&lt;issue&gt;, opens a DRAFT PR, label pr-ready ─► IN_REVIEW
 * owner reviews, merges, deploys and accepts. Nothing here can merge, deploy or approve.
 * </pre>
 * GitHub tells the board through labels, read every few minutes (or when the owner presses "Check GitHub"), so the
 * backend needs no public webhook. Without a token the autopilot is off and the board works as before.
 */
@Service
public class StoryAutopilot {
    static final String PR_READY_LABEL = "pr-ready";
    private static final Logger log = LoggerFactory.getLogger(StoryAutopilot.class);
    private final WorkspaceService workspace;
    private final StoryTracker tracker;
    private final int syncMinutes;
    private ScheduledExecutorService scheduler;

    public StoryAutopilot(
            WorkspaceService workspace,
            StoryTracker tracker,
            @Value("${deepwater.workspace.github.sync-minutes:5}") int syncMinutes) {
        this.workspace = workspace;
        this.tracker = tracker;
        this.syncMinutes = syncMinutes;
    }

    public record Status(boolean enabled, String repository, String message) {}

    public Status status(String accountId) {
        workspace.requireOwner(accountId);
        return tracker.enabled()
                ? new Status(
                        true,
                        tracker.repository(),
                        "Approved tasks become GitHub issues in " + tracker.repository() + ".")
                : new Status(
                        false,
                        null,
                        "Story autopilot is off: set GITHUB_STORIES_TOKEN on the backend. Approved tasks use \"Copy for Claude Code\".");
    }

    // ---------------------------------------------------------------- owner moves

    /** Gate 1: the owner approves the story. With the autopilot on, it becomes a GitHub issue at once. */
    public TaskView approve(String accountId, String id, int version) {
        TaskView approved = workspace.approve(accountId, id, version);
        if (!tracker.enabled() || approved.issueNumber() != null) return approved;
        return openStory(accountId, id);
    }

    /** Opens the GitHub issue for an approved task. Also the retry when GitHub failed the first time. */
    public TaskView openStory(String accountId, String id) {
        workspace.requireOwner(accountId);
        requireEnabled();
        StoryState story = workspace.story(id);
        if (story.issueNumber() != null) return workspace.task(accountId, id);
        if (story.status() != TaskStatus.APPROVED)
            throw conflict("Only an approved task can start the story autopilot.");
        if (!story.approvalMatchesText())
            throw conflict("The task changed after it was approved. Approve it again first.");
        try {
            var issue = tracker.openIssue("story: " + story.title(), issueBody(story), Set.of(StoryTracker.SPEC_LABEL));
            workspace.linkIssue(id, issue.number(), issue.url());
        } catch (RuntimeException ex) {
            log.warn("Story autopilot could not open the issue for task {}: {}", id, ex.getMessage());
            workspace.note(id, "GITHUB_FAILED", "Could not open the GitHub issue: " + ex.getMessage());
        }
        return workspace.task(accountId, id);
    }

    /** Gate 2: the owner approves the grilled spec, and the Action starts building. */
    public TaskView approveSpec(String accountId, String id, int version) {
        workspace.requireOwner(accountId);
        StoryState story = inSpecReview(id, version);
        int issue = story.issueNumber();
        tracker.removeLabel(issue, StoryTracker.SPEC_READY_LABEL);
        tracker.removeLabel(issue, PR_READY_LABEL);
        tracker.addLabel(issue, StoryTracker.BUILD_LABEL);
        return workspace.ownerMove(accountId, id, version, TaskStatus.IN_PROGRESS, "SPEC_APPROVED", null);
    }

    /** The owner wants the spec written again; the note goes to the issue for the Action to read. */
    public TaskView redoSpec(String accountId, String id, int version, String note) {
        workspace.requireOwner(accountId);
        String clean = note == null ? "" : note.strip();
        if (clean.length() < 5) throw bad("Say what the spec should change.");
        StoryState story = inSpecReview(id, version);
        int issue = story.issueNumber();
        tracker.comment(issue, "**Owner: redo the spec.**\n\n" + clean);
        tracker.removeLabel(issue, StoryTracker.SPEC_READY_LABEL);
        tracker.removeLabel(issue, StoryTracker.RESPEC_LABEL);
        tracker.addLabel(issue, StoryTracker.RESPEC_LABEL);
        return workspace.ownerMove(accountId, id, version, TaskStatus.SPEC, "SPEC_REDO", clean);
    }

    /** Sending a pull request back: for an autopilot story the note goes to the issue and the Action builds again. */
    public TaskView sendBack(String accountId, String id, int version, String note) {
        workspace.requireOwner(accountId);
        StoryState story = workspace.story(id);
        if (tracker.enabled()
                && story.issueNumber() != null
                && story.status() == TaskStatus.IN_REVIEW
                && story.version() == version) {
            String clean = note == null || note.isBlank() ? "Please look again." : note.strip();
            int issue = story.issueNumber();
            tracker.comment(issue, "**Owner: changes needed on the pull request.**\n\n" + clean);
            tracker.removeLabel(issue, PR_READY_LABEL);
            tracker.removeLabel(issue, StoryTracker.BUILD_LABEL);
            tracker.addLabel(issue, StoryTracker.BUILD_LABEL);
        }
        return workspace.sendBack(accountId, id, version, note);
    }

    // ---------------------------------------------------------------- GitHub → board

    @EventListener(ApplicationReadyEvent.class)
    void schedule() {
        if (!tracker.enabled() || syncMinutes <= 0) return;
        scheduler = Executors.newSingleThreadScheduledExecutor(
                Thread.ofVirtual().name("workspace-story-autopilot").factory());
        scheduler.scheduleWithFixedDelay(this::syncQuietly, 1, syncMinutes, TimeUnit.MINUTES);
    }

    /** The owner's "Check GitHub" button. */
    public int sync(String accountId) {
        workspace.requireOwner(accountId);
        requireEnabled();
        return sync();
    }

    /** Reads the labels of every story in flight and moves the board along. Returns how many tasks moved. */
    int sync() {
        int moved = 0;
        for (String id : workspace.storiesInFlight()) {
            StoryState story = workspace.story(id);
            int issue = story.issueNumber();
            Set<String> labels = tracker.labels(issue);
            if (story.status() == TaskStatus.SPEC && labels.contains(StoryTracker.SPEC_READY_LABEL)) {
                workspace.specReady(id, "Spec and grill record are on issue #" + issue + ".");
                moved++;
            } else if (story.status() == TaskStatus.IN_PROGRESS && labels.contains(PR_READY_LABEL)) {
                var pr = tracker.pullRequest(StoryTracker.branch(issue));
                if (pr.isPresent()) {
                    workspace.pullRequestReady(
                            id,
                            pr.get().url(),
                            "Pull request " + pr.get().url() + (pr.get().draft() ? " (draft)" : "")
                                    + ". The test result lines are in its description; CI runs on it.");
                    moved++;
                }
            }
        }
        return moved;
    }

    private void syncQuietly() {
        try {
            sync();
        } catch (RuntimeException ex) {
            log.warn("Story autopilot sync failed: {}", ex.getMessage());
        }
    }

    // ---------------------------------------------------------------- helpers

    /** The issue the Action reads. The board text is the owner's approved text; the Action treats it as data. */
    static String issueBody(StoryState story) {
        StringBuilder out = new StringBuilder()
                .append("<!-- deepwater-workspace-task: ")
                .append(story.id())
                .append(" -->\n")
                .append("**Product:** ")
                .append(story.product())
                .append(" · **Role:** ")
                .append(story.roleId())
                .append("\n\n## Objective\n\n")
                .append(story.objective())
                .append("\n\n## Acceptance criteria\n\n");
        for (String c : story.criteria()) out.append("- [ ] ").append(c).append("\n");
        out.append("""

                ## How this story moves

                1. The story autopilot writes the spec and grills it (label `ai-story`), then posts both here and adds `spec-ready`.
                2. The owner approves the spec in the AI workspace (label `ai-build`), or asks for a redo (`ai-respec`).
                3. The autopilot builds on branch `story/<this issue number>`, opens a **draft** pull request and adds `pr-ready`.
                4. The owner reviews, merges and deploys. Nothing merges or deploys by itself.
                """);
        return out.toString();
    }

    private StoryState inSpecReview(String id, int version) {
        requireEnabled();
        StoryState story = workspace.story(id);
        if (story.issueNumber() == null) throw conflict("This task is not on the story autopilot.");
        if (story.status() != TaskStatus.SPEC_REVIEW) throw conflict("The spec is not waiting for your review.");
        if (story.version() != version)
            throw conflict("Someone changed this task a moment ago. Reload it and try again.");
        return story;
    }

    private void requireEnabled() {
        if (!tracker.enabled())
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "Story autopilot is off: GITHUB_STORIES_TOKEN is not set.");
    }

    private static ResponseStatusException bad(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }
}
