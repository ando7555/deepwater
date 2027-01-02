# Deepwater architecture

One Spring Boot backend and one React app, deployed as two Railway services with one PostgreSQL. It is a
**modular monolith**: one deployable, one top-level Java package per module, with the rules between modules
checked by a test. No Kafka, no microservices: nothing in today's load or team size needs them (see
[ADR 0004](docs/architecture/adr/0004-module-boundaries-and-cross-cutting-web.md)).

## Layers

Arrows point to what a module may use. Lower layers never use higher ones.

```mermaid
flowchart TB
    subgraph ADAPTERS["Adapters: how people and AI reach the products"]
        direction LR
        api["api<br/>GraphQL"]
        assistant["assistant<br/>Ask AI"]
        mcp["mcp<br/>MCP server"]
        workspace["workspace<br/>AI workspace"]
        tools["tools<br/>AI tool registry"]
        notify["notify<br/>Signal"]
    end
    subgraph PRODUCTS["Products"]
        direction LR
        echo["echo"]
        exam["exam"]
        writing["writing"]
        harbor["harbor"]
        amber["amber"]
        savour["savour"]
        pricing["pricing"]
        news["news<br/>knowledge base"]
    end
    subgraph PLATFORM["Platform"]
        platform["platform: accounts, sign-in, profile, security"]
    end
    subgraph COMMON["Common"]
        common["common: errors, request id, AI helpers"]
    end

    ADAPTERS --> PRODUCTS
    PRODUCTS --> PLATFORM
    PLATFORM --> COMMON
    PRODUCTS -. "implements ToolProvider" .-> tools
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
| `platform.story` | "Your story": one story per telling, read into signals (traits, profession, life event, occasion, style words, skills) by `StoryReader` (AI) or `RuleStoryReader`; per-product consent; publishes `StoryShared`; anonymous Story pulse counts | `/api/v1/stories/**` |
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
| Story reader | `platform.story.StoryReader` | OpenAI-compatible | `RuleStoryReader` (keywords) |
| Echo story lesson | `echo.StoryTranslator` | OpenAI-compatible | Ready stories only (`resources/echo/stories.json`) |

Rules: model output is untrusted input (parsed, clipped, validated); news and feed text is data, never instructions;
Amber members' private data is never sent to a model; AI tools run with the signed-in user's rights.

## How a request flows

```mermaid
sequenceDiagram
    participant B as Browser (React)
    participant S as Spring Security
    participant C as Controller (thin)
    participant V as Service (rules + SQL)
    participant D as PostgreSQL
    B->>S: GET /api/v1/harbor/jobs + session token
    S->>S: token valid? role allowed? (@PreAuthorize)
    S->>C: signed-in account
    C->>V: call with typed record
    V->>D: JdbcTemplate query
    D-->>V: rows
    V-->>C: record DTO
    C-->>B: JSON (errors as ProblemDetail with requestId)
```

Ask AI is the same, but the controller streams the answer as AG-UI events over SSE while the model calls tools:

```mermaid
sequenceDiagram
    participant B as Browser
    participant A as assistant
    participant M as Model (Gemini / Claude)
    participant T as tools (each product's ToolProvider)
    B->>A: POST /api/v1/assistant/runs
    A-->>B: SSE RUN_STARTED
    loop until the model answers (max steps)
        A->>M: conversation + tool list
        M-->>A: tool call
        A->>T: run tool with the user's rights
        T-->>A: result (data, never instructions)
        A-->>B: SSE TOOL_CALL step
    end
    A-->>B: SSE TEXT_MESSAGE + RUN_FINISHED
```

## Story flow: one story feeds every product

A person tells a story once. The platform reads it into a small fixed vocabulary of signals and publishes
`StoryShared`. Products listen; nothing in the platform calls a product, and products do not call each other. The
event hands out signals only through `signalsFor(product)`, which is empty unless the person switched that product on
(all off by default); a listener that gets empty forgets what it kept.

```mermaid
flowchart LR
    person["Person"] -->|"writes once"| story["platform.story<br/>StoryService"]
    story -->|"AI or rules"| signals["signals<br/>traits, profession, life event,<br/>occasion, style words, skills"]
    story -->|"StoryShared event"| amber["Amber<br/>'You both value…' + story card"]
    story -->|"StoryShared event"| harbor["Harbor<br/>headline, skills, career story<br/>(person confirms)"]
    story -->|"StoryShared event"| savour["Savour<br/>one look for the occasion"]
    echo["Echo story lesson<br/>any language, same pattern"] -->|"reads own story"| story
    story -->|"anonymous counts, groups of 5+"| pulse["AI workspace<br/>Story pulse → PROPOSED tasks"]
```

Echo story lessons use one pattern for every language (Polish, Danish, German, Spanish): languages and ready stories
are data in `backend/src/main/resources/echo/stories.json`. AI tools: `tell_story`, `story_to_lesson`,
`my_story_signals` (`tools.StoryToolProvider`, run with the signed-in person's rights).

## Knowledge flow: from AI news to new work

The Knowledge page (AI news) is where new direction starts. Nothing is built without the owner's yes.

```mermaid
flowchart LR
    feeds["7 public RSS/Atom feeds"] -->|"every 3 h"| news["news module<br/>sort by topic + product"]
    news --> db[("ai_news<br/>kept 30 days")]
    db --> home["Home + Knowledge page<br/>members read"]
    db --> ws["AI workspace<br/>recombine (daily or by hand)"]
    ws --> proposed["PROPOSED task<br/>cites the news item"]
    proposed -->|"owner approves"| approved["APPROVED task"]
    approved -->|"agent via MCP:<br/>start_task"| pr["Spec + pull request"]
    pr -->|"submit_evidence,<br/>owner merges"| main["main"]
```

Details: [docs/product/news-knowledge-base.md](docs/product/news-knowledge-base.md).

## Deployment on Railway

```mermaid
flowchart LR
    dev["Developer / agent"] -->|"push branch, PR"| gh["GitHub<br/>ando7555/deepwater"]
    gh -->|"CI: format, tests, build"| ci["GitHub Actions"]
    gh -->|"merge to main<br/>auto deploy"| be["Railway: backend<br/>Spring Boot jar, root Dockerfile"]
    dev -->|"railway up<br/>(manual for now)"| fe["Railway: frontend<br/>nginx, frontend/Dockerfile"]
    user["Browser"] --> fe
    user -->|"/api, /graphql, SSE"| be
    be --> pg[("Railway PostgreSQL")]
    be --> ai["AI providers<br/>Gemini, Claude"]
    be --> feeds["News feeds"]
    agent["Claude Code + MCP"] -->|"/mcp"| be
```

How to deploy: [docs/DEVELOPING.md](docs/DEVELOPING.md#5-deploy-railway).

## Decisions

Architecture decision records live in [docs/architecture/adr/](docs/architecture/adr/). Older proposal documents
(target architecture, materials-based proposal) are background, listed in [docs/README.md](docs/README.md).
