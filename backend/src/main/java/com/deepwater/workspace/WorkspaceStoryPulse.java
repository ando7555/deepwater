package com.deepwater.workspace;

import com.deepwater.platform.story.StoryService;
import com.deepwater.platform.story.StoryService.Count;
import com.deepwater.platform.story.StoryService.Pulse;
import com.deepwater.platform.story.StorySignals;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * The owner's "Story pulse": anonymous counts of life events and professions in everyone's stories (no text, no
 * account ids, no group under {@link StoryService#MIN_GROUP} people), and one role (the product manager) that turns
 * the top themes into PROPOSED tasks. Rules, not a model, write the proposals; nothing starts or publishes until the
 * owner approves a task on the board.
 */
@Service
public class WorkspaceStoryPulse {
    static final String ROLE = "product-manager";
    static final int TOP = 3;
    /** Life events that come with something to dress for, and the Savour occasion it means. */
    private static final Map<String, String> DRESS_FOR = Map.of(
            "GRADUATION", "graduation day",
            "WEDDING", "a wedding",
            "NEW_JOB", "a first day at a new job",
            "LOST_JOB", "job interviews");

    private final StoryService stories;
    private final WorkspaceService workspace;

    public WorkspaceStoryPulse(StoryService stories, WorkspaceService workspace) {
        this.stories = stories;
        this.workspace = workspace;
    }

    public record Proposed(String roleId, List<WorkspaceService.TaskView> tasks, String message) {}

    public Pulse pulse(String accountId) {
        workspace.requireOwner(accountId);
        return stories.pulse(StoryService.MIN_GROUP);
    }

    /** Proposals for the top themes; a theme that already has a task (not rejected) is skipped. */
    public Proposed propose(String accountId) {
        Pulse pulse = pulse(accountId);
        Set<String> existing = new HashSet<>();
        workspace.tasks(accountId, null).stream()
                .filter(t -> t.status() != TaskStatus.REJECTED)
                .forEach(t -> existing.add(t.title()));
        List<WorkspaceService.TaskView> made = new ArrayList<>();
        for (WorkspaceService.TaskInput input : ideas(pulse)) {
            if (!existing.add(input.title())) continue;
            made.add(workspace.propose(accountId, WorkspaceService.Actor.agent(ROLE), input));
        }
        String message = made.isEmpty()
                ? (pulse.lifeEvents().isEmpty() && pulse.professions().isEmpty()
                        ? "No theme has " + pulse.minGroup() + " or more people yet."
                        : "Every top theme already has a task.")
                : made.size() + " proposals wait for your approval on the board.";
        return new Proposed(ROLE, made, message);
    }

    static List<WorkspaceService.TaskInput> ideas(Pulse pulse) {
        List<WorkspaceService.TaskInput> out = new ArrayList<>();
        for (Count event : pulse.lifeEvents().stream().limit(TOP).toList()) {
            String label = StorySignals.label(event.value());
            out.add(new WorkspaceService.TaskInput(
                    "New Echo lesson about " + label,
                    "ECHO",
                    ROLE,
                    event.people() + " people told stories about " + label + " (Story pulse, anonymous, groups of "
                            + pulse.minGroup()
                            + "+). Write a ready story lesson on this theme for every Echo language.",
                    List.of(
                            "A ready story in resources/echo/stories.json with a version in every Echo language",
                            "3-5 key chunks and past, future and third-person retellings per language",
                            "A teacher or native speaker checked each language before it ships")));
            String occasion = DRESS_FOR.get(event.value());
            if (occasion != null)
                out.add(new WorkspaceService.TaskInput(
                        "Savour look for " + occasion,
                        "AI_FASHION",
                        ROLE,
                        event.people() + " people told stories about " + label
                                + " (Story pulse). Make Savour's look for " + occasion
                                + " better: tips, missing-piece suggestions, and the right mood.",
                        List.of(
                                "Savour suggests a look titled for " + occasion + " from a shared story",
                                "Works with rules only, without an AI key",
                                "RuleStylistTest covers the new occasion")));
        }
        for (Count profession : pulse.professions().stream().limit(1).toList())
            out.add(new WorkspaceService.TaskInput(
                    "Echo work words for " + profession.value(),
                    "ECHO",
                    ROLE,
                    profession.people() + " people who told their story work as " + profession.value()
                            + " (Story pulse). Add a ready story lesson with the words they need at work.",
                    List.of(
                            "A ready story about a work day as " + profession.value() + " in every Echo language",
                            "Chunks include the phrases a job interview for this work would use")));
        return out;
    }
}
