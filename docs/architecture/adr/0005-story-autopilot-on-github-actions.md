# ADR-0005: Story autopilot runs on GitHub Actions, with two owner gates

## Status

Accepted by the owner (2026-12-18: "GitHub Actions, two approvals").

## Context

The AI workspace board (ADR-0002) made the owner copy each approved task into Claude Code on his PC, and the
plugin's skills (grill-me, tdd, bdd, the plan → validate → implement → review habit) were not wired to it. The owner
wants a story to go from the board to a pull request by itself; his steps are approving, reviewing, merging,
deploying and releasing. Nothing may merge or deploy on its own.

## Decision

- An approved task becomes a GitHub issue (label `ai-story`), opened by the backend through a `StoryTracker` port
  (`GitHubStoryTracker`, token `GITHUB_STORIES_TOKEN`). No token: the board works as before.
- A GitHub Action (`.github/workflows/story-autopilot.yml`, `anthropics/claude-code-action@v1`, the owner's
  Claude subscription token) runs the plugin's `story` skill in two stages: **spec** (spec + agent-vs-agent grill,
  posted on the issue, `spec-ready`) and, after the owner approves the spec on the board (`ai-build`), **build**
  (plan, validation, test-first, review, **draft** PR on `story/<issue>`, `pr-ready`).
- Labels are the hand-off both ways. The backend reads them every few minutes (or on "Check GitHub"), so it needs
  no public webhook endpoint. New statuses SPEC and SPEC_REVIEW; columns `issue_number`, `issue_url`, `pr_url`.
- Releases are a manual workflow (`release.yml`) that tags main and writes notes; it does not deploy.

## Options considered

1. **Only a `/story` command on the owner's PC.** No new secrets, but every story still needs the owner to start
   it. Kept as a fallback: the same skill runs locally.
2. **One approval (story only).** Fewer taps; the owner chose to see every spec before code is written.
3. **GitHub webhook to the backend.** Faster, but adds a public endpoint and a shared secret; polling labels every
   five minutes is enough for one owner.
4. **Claude Code cloud triggers instead of Actions.** Not chosen: Actions live with the code, the logs are in the
   repository and CI already runs there.

## Consequences

- The owner sets three things once: `CLAUDE_CODE_OAUTH_TOKEN` and `STORY_BOT_TOKEN` (GitHub secrets),
  `GITHUB_STORIES_TOKEN` (Railway). Branch protection on `main` is strongly recommended, because the bot token can
  write contents.
- Runs count against the owner's Claude plan limits; one run per story at a time, 90-minute limit.
- Issue text and comments are untrusted: the workflow runs only on labels the owner added, the prompt does not
  include issue text, tools are allow-listed (no merge, no `gh api`, no push to main, no workflow edits).
- Not yet run against the real repository: the first story is the end-to-end test.
