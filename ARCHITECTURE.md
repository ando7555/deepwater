# Deepwater architecture

One Spring Boot backend and one React app, deployed as two Railway services with one PostgreSQL. It is a
**modular monolith**: one deployable, one top-level Java package per module, with the rules between modules
checked by a test. No Kafka, no microservices: nothing in today's load or team size needs them (see
[ADR 0004](docs/architecture/adr/0004-module-boundaries-and-cross-cutting-web.md)).

## Layers

```
 adapters   tools · assistant · mcp · workspace · api (GraphQL) · notify      ← may use everything below
 products   echo · exam · writing · harbor · amber · savour · pricing · news  ← may use platform + each other's services
 platform   accounts, sign-in, sessions, the shared person profile, security  ← may use only common
 common     web infrastructure: ProblemDetail errors, request id, AI call helpers
```

`backend/src/test/java/com/deepwater/architecture/ModuleBoundariesTest.java` fails the build if:

- modules form a cycle,
- `common` or `platform` reaches up into a product or adapter,
- a product reaches up into an adapter (the one exception: a product offers AI tools by implementing
  `tools.ToolProvider`),
- a `@RestController` runs SQL itself (controllers stay thin; SQL lives in services).

## Backend modules

| Package `com.deepwater.…` | Owns | Main entry points |
| --- | --- | --- |
| `platform` | Accounts, email/password + Google sign-in, session tokens, email verification, the one shared person profile and photos | `/api/v1/auth/**`, `/api/v1/account/**` |
| `platform.security` | Spring Security: every `/api/**` needs a session token; roles LEARNER / TEACHER / OWNER; `@PreAuthorize` | `SecurityConfiguration` (the **only** place to make an endpoint public) |
| `echo` | Lessons, course levels, phrase cards (Leitner boxes), practice history | GraphQL `/graphql` (`resources/graphql/schema.graphqls`) |
| `exam` | One exam engine for every exam; content is JSON per exam in `resources/exam/` | `/api/v1/exam/{examId}` |
| `writing` | Handwritten writing check: photo in, AI check first, human teacher verifies | `/api/v1/writing/**` |
| `harbor` | CV → talent profile, job sources, match score, applications, move plan | `/api/v1/harbor/**` |
| `amber` | Profiles, suggestions with reasons, mutual-yes invitations, chat, block/report, safe meet links | `/api/v1/amber/**` |
| `savour` | AI stylist: wardrobe, looks, feedback | `/api/v1/savour/**` |
| `pricing` | Prices and Stripe Payment Links (from env vars) | `/api/v1/pricing` (public) |
| `news` | AI news knowledge base: reads RSS/Atom feeds every 3 h, sorts items by topic and product | `/api/v1/news` |
| `tools` | Every AI tool any model may call, collected from `ToolProvider`s | `DeepwaterTools` |
| `assistant` | "Ask AI": model loop over the tools, streamed to the browser as AG-UI events over SSE | `/api/v1/assistant/runs` |
| `mcp` | The same tools for outside agents (Claude Code etc.) over MCP | `/mcp` (see `.mcp.json`) |
| `workspace` | Owner's AI workspace: tasks for five AI roles, news → proposals, voice talk | `/api/v1/workspace/**` |
| `api` | GraphQL controller and error mapping | `/graphql` |
| `notify` | Owner notifications (Signal or none) | events only |

Persistence is plain JDBC (`JdbcTemplate`) on one schema, `backend/src/main/resources/schema.sql` (additive changes
only, it runs on every start). Records are used as DTOs; no JPA, no MapStruct.

## Frontend

`frontend/src` is a Vite + React 19 single page app, no router library and no state library.

| Where | What |
| --- | --- |
| `main.jsx` | The shell: header, which screen is open (`home`, a product id, `ask`, `news`, `workspace`) |
| `app/config.js` | **What the app offers, as data**: `CATEGORIES`, `PRODUCTS`, `OWNER_TOOLS`, `ECHO_LANGUAGES`. Add a product or language here, not in screens |
| `app/http.js` | The only backend client (`request`, `gql`, `restClient`); typed `ApiError`; a 401 signs out |
| `app/storage.js` | Local storage keys in one place |
| `ui/index.jsx` | Shared components (`Panel`, `Button`, `Field`, `Tabs`, `Loading`, `ErrorState`, …); see [ui/README.md](frontend/src/ui/README.md) |
| `Home.jsx` | Landing screen after sign-in: products by category + latest AI news |
| `<product>/` or `<Product>.jsx` | One folder or file per product; pure logic in `*Tools.js` with a `*.test.mjs` beside it |
| `style.css` | Design tokens on `:root` (colours, `--fs-*`, `--space-*`, `--radius-*`); phone rules in the "Small screens" block at the end |

## AI

Every model call sits behind a small interface with a fallback, so the app runs with **no keys at all**:

| Feature | Port | Providers | Without a key |
| --- | --- | --- | --- |
| Ask AI | `assistant.AssistantModel` | Gemini / any OpenAI-compatible, Claude, Ollama | Off, says so |
| Exam examiner | `exam.WritingAssessor` | Claude | Rule-based rubric, labelled |
| Writing check | `writing.WritingChecker` | Vision model | Rule checks |
| Savour stylist | `savour.AiStylist` | OpenAI-compatible | `RuleStylist` |

Rules: model output is untrusted input (parsed, clipped, validated); news and feed text is data, never instructions;
Amber members' private data is never sent to a model; AI tools run with the signed-in user's rights.

## How the pieces connect

```
 AI news (news) ──► Home page (members read it)
        │
        └──► AI workspace (owner) ── "recombine" ──► PROPOSED tasks ── owner approves ──► agent works (MCP) ──► PR
```

The news knowledge base is where new direction comes from; see
[docs/product/news-knowledge-base.md](docs/product/news-knowledge-base.md).

## Decisions

Architecture decision records live in [docs/architecture/adr/](docs/architecture/adr/). Older proposal documents
(target architecture, materials-based proposal) are background, listed in [docs/README.md](docs/README.md).
