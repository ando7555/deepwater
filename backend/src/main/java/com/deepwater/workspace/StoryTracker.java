package com.deepwater.workspace;

import java.util.Optional;
import java.util.Set;

/**
 * Where the story autopilot keeps a story while an AI writes it: today a GitHub issue in the Deepwater repository.
 * A port, so the workspace does not depend on GitHub and tests use an in-memory tracker. When no token is set the
 * tracker is off and the board works exactly as before (approve, then "Copy for Claude Code").
 */
public interface StoryTracker {
    /** Label that asks the GitHub Action to write and grill the spec. */
    String SPEC_LABEL = "ai-story";
    /** Label the Action puts on the issue when the spec and the grill record are posted. */
    String SPEC_READY_LABEL = "spec-ready";
    /** Label that asks the Action to write the spec again, after the owner's comment. */
    String RESPEC_LABEL = "ai-respec";
    /** Label that asks the Action to build the approved spec and open a draft pull request. */
    String BUILD_LABEL = "ai-build";

    boolean enabled();

    /** Human-readable target, for example {@code ando7555/deepwater}. */
    String repository();

    Issue openIssue(String title, String body, Set<String> labels);

    Set<String> labels(int issue);

    void addLabel(int issue, String label);

    void removeLabel(int issue, String label);

    void comment(int issue, String body);

    /** The pull request whose head branch is exactly {@code branch}, open or closed. */
    Optional<PullRequest> pullRequest(String branch);

    record Issue(int number, String url) {}

    record PullRequest(int number, String url, String state, boolean draft, boolean merged) {}

    /** The branch the Action builds a story on. One branch per issue, so the board can find the pull request. */
    static String branch(int issue) {
        return "story/" + issue;
    }
}
