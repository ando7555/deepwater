# ADR-0003: Enforced module boundaries and shared cross-cutting web concerns

## Status

Proposed (PR "refactor(architecture): enforce module boundaries, one error format, request ids")

## Context

The backend is a modular monolith with one top-level package per module. The owner asked for the architecture
to be improved end to end against a checklist of common enterprise patterns: layered modules with one dependency
direction, shared cross-cutting concerns instead of copies per module, RFC 9457 errors, request correlation in
logs, enforced formatting and commit conventions, coverage, real-database integration tests and architecture tests.

Verified state before this change (main at 98acf1b):

- Module dependencies were not checked. `tools` and `workspace` depended on each other (a cycle), `platform`
  (accounts) imported `echo`, and `amber` called a static method on a `platform` controller.
- Eight controllers each had an identical `@ExceptionHandler` that turned `ResponseStatusException` into a problem
  detail. Spring MVC's own errors (malformed JSON, wrong method) and unexpected errors used other shapes.
- Logs had no request id, so the lines of one failing call could not be found together.
- No formatter, no coverage report, no architecture tests. All 33 test classes ran on H2 in PostgreSQL mode, while
  production runs on PostgreSQL.

## Decision

1. **Layers** (checked by `ModuleBoundariesTest`, ArchUnit):
   `common` (no module dependencies) ← `platform` (accounts, sign-in, shared person profile) ← products
   (`echo, amber, harbor, exam, writing, pricing`) ← AI and API adapters (`tools, assistant, mcp, workspace, api,
   notify`). No cycles between modules. Controllers run no SQL and are not used by other modules.
2. **Tools are offered, not collected by import**: a module offers AI tools by implementing `tools.ToolProvider`;
   the registry receives every provider bean. A provider can hide its tools from some accounts (the owner's
   workspace tools) and keep them out of Ask Deepwater. MCP `tools/call` now refuses a tool the caller cannot see,
   in addition to the service's own check.
3. **One error format**: `common.web.ProblemDetailsAdvice` answers every REST error with an RFC 9457 problem detail
   plus `requestId`. Unexpected errors become a generic 500 and are logged with the stack trace.
4. **One request id**: `common.web.RequestIdFilter` keeps a safe incoming `X-Request-Id` or makes one, puts it in the
   MDC (shown in every log line) and in the response header.
5. **Build**: Spotless with Palantir Java Format, ratcheted from `origin/main` (only changed files), checked in CI;
   JaCoCo report (no threshold yet; 88% instruction coverage measured on this branch); a Testcontainers PostgreSQL
   test that applies `schema.sql` and walks a signed-in journey (skipped without Docker, runs in CI);
   Conventional Commits for PR titles (CI) and an optional local hook (`git config core.hooksPath .githooks`).

## Alternatives considered

- **Spring Modulith** instead of ArchUnit: gives module events and documentation, but adds a framework and
  conventions (internal sub-packages) we do not need yet. ArchUnit rules are plain tests and easy to read.
- **Reformat the whole code base at once**: one large noisy diff that conflicts with every open branch. The ratchet
  formats files as they are touched; a one-time full reformat can be done when no branches are open.
- **MapStruct** for DTO mapping: useful with JPA entities. Deepwater uses JdbcTemplate row mappers and records, so
  the planned step is typed response records instead of `Map<String, Object>`, not a mapping library.
- **OpenTelemetry tracing**: not justified for one deployable; the request id gives correlation now. Revisit when a
  second service or an external trace backend exists.

## Consequences

- A change that adds a cycle or reaches across layers fails the build, with the rule's reason in the message.
- Touching a Java file reformats it; review the logic commit separately from the `style:` commit.
- The frontend already reads `detail` from error bodies, so the unified format needs no frontend change.

## Follow-up decisions (same branch, separate commits)

- **AI calls** (`common.ai.AiCalls`): Spring Framework 7's built-in `RetryTemplate` instead of Resilience4j (no new
  dependency). Two retries with backoff and jitter for 429, 502/503/504 and refused connections; never for other 4xx
  or read timeouts. Micrometer `deepwater.ai.calls` (timer, outcome) and `deepwater.ai.tokens` (input/output),
  tagged by feature, provider and model. Google sign-in calls got timeouts.
- **Security** (`platform.security`): Spring Security with Deepwater's existing opaque session tokens, not JWT. There
  is no outside identity provider, and a token looked up in `user_sessions` can be revoked at once ("sign out
  everywhere"); a JWT could not without a deny list. Roles LEARNER/TEACHER/OWNER become authorities. `/api/**` needs
  a sign-in in one filter chain; public paths are listed in `SecurityConfiguration`. Role checks use `@PreAuthorize`;
  row-level checks stay in the services, always scoped to `SignedInAccount.id()`. The assistant's streaming thread
  carries the caller's security context, and a tool refuses to act for another account than the signed-in one.
  `accountId` is in the MDC next to `requestId`.
- **Typed responses**: records instead of `Map<String, Object>` for every endpoint (same JSON), enforced by an
  ArchUnit rule. The MCP controller keeps maps because JSON-RPC payloads are the protocol itself; the account export
  keeps a map because it is a data dump.

## Later, when justified

- OpenTelemetry tracing once there is a second service or a trace backend.
- A coverage threshold once the baseline is agreed (88% instructions measured on 2026-12-02).
- AI evaluation in CI with a recorded dataset and an LLM judge (today: `AssistantEvalTest`, run by hand with a key).
