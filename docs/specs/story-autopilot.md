# Story autopilot: from a board task to a draft pull request

Status: IMPLEMENTED in this PR, not yet run end to end on GitHub. Decision record: [ADR-0005](../architecture/adr/0005-story-autopilot-on-github-actions.md).

## 1. Problem

The owner approves tasks on the AI workspace board, then has to paste each one into Claude Code and run the skills
by hand. He wants the story to flow by itself and keep only the human steps: approve, review, merge, deploy, release.

## 2. Flow

```
Board (owner)                 Backend                         GitHub issue / Action
─────────────                 ───────                         ─────────────────────
Approve story ─────────────► open issue, label ai-story ────► spec stage: spec + grill, comment, spec-ready
                              sync sees spec-ready ◄───────────┘
SPEC_REVIEW: read the issue,
answer open decisions there
Approve spec ──────────────► label ai-build ────────────────► build stage: plan, validate, TDD, review,
  (or Redo spec + note ─────► comment + ai-respec ──────────►  spec stage again)          DRAFT PR, pr-ready
                              sync sees pr-ready + PR ◄────────┘
IN_REVIEW: review the PR,
merge, deploy, Accept ──► DONE  (Send back + note ─► comment + ai-build again)
Release button (Actions) ─► tag + release notes
```

## 3. Acceptance criteria (all covered by `StoryAutopilotApiTest` or `workspaceTools.test.mjs`)

1. Given the autopilot is on, when the owner approves a task, then a GitHub issue with the objective, criteria and
   label `ai-story` exists and the task is SPEC with the issue link.
2. Given a SPEC task, when the issue gets `spec-ready`, then the next sync moves it to SPEC_REVIEW.
3. Given SPEC_REVIEW, when the owner approves the spec, then `ai-build` is added, `spec-ready` removed and the task
   is IN_PROGRESS; approving a spec that is not ready is refused (409).
4. Given SPEC_REVIEW, when the owner asks for a redo with a note, then the note is on the issue, `ai-respec` is added
   and the task is SPEC; a redo without a note is refused.
5. Given IN_PROGRESS, when the issue has `pr-ready` and branch `story/<issue>` has a PR, then the task is IN_REVIEW
   with the PR link as evidence; a PR without `pr-ready` does not move it.
6. Given IN_REVIEW, when the owner sends it back with a note, then the note is on the issue and `ai-build` is added
   again.
7. Given GitHub fails at approval, then the task stays APPROVED, the failure is in the activity log, the manual
   hand-off still works, and "Send to autopilot" retries.
8. No endpoint, tool or workflow step merges, deploys, approves or releases by itself.

## 4. Setup (owner, once)

| Where | Name | Value |
| --- | --- | --- |
| GitHub > Settings > Secrets > Actions | `CLAUDE_CODE_OAUTH_TOKEN` | output of `claude setup-token` on your PC |
| GitHub > Settings > Secrets > Actions | `STORY_BOT_TOKEN` | fine-grained token, only `ando7555/deepwater`: Contents, Issues, Pull requests read/write |
| Railway > backend > Variables | `GITHUB_STORIES_TOKEN` | fine-grained token, only `ando7555/deepwater`: Issues read/write, Pull requests read |
| GitHub > Settings > Branches | rule for `main` | require a pull request and the CI checks |

Optional: `GITHUB_STORIES_REPO` (default `ando7555/deepwater`), `GITHUB_STORIES_SYNC_MINUTES` (default 5, 0 = only the
"Check GitHub" button).

## 5. Risks

- Prompt injection through issue comments: the workflow runs only on the owner's labels, the prompt does not
  contain issue text, the skill treats issue text as data and tools are allow-listed.
- Cost: each run uses the owner's Claude plan limits. One run per story, 90 minutes max, 200 turns max.
- The bot token can write to the repository: branch protection on `main` is what stops a mistaken push.
