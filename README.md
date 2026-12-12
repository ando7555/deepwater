# Deepwater

Deepwater is one app with several AI products for people who move abroad: learn the language, find the job,
meet people, look good doing it. One account, one profile, one backend.

| Product | Category | What it does | Code |
| --- | --- | --- | --- |
| **Echo** | Learn | Danish, German and Polish lessons, phrase cards with spaced repetition, exam practice (Danish PD3, German B1, Polish B1) with an AI examiner | `backend/.../echo`, `exam`, `writing` · `frontend/src` (Echo screens), `course/`, `writing/` |
| **Harbor** | Work & move | CV upload → talent profile → matched jobs with visa and language filters, application tracker, "Move to Denmark" plan | `backend/.../harbor` · `frontend/src/Harbor*.jsx` |
| **Amber** | People | Dating and new friends: every suggestion says why, chat opens only after a mutual yes, safety tools | `backend/.../amber` · `frontend/src/amber/` |
| **Savour** | Style | AI stylist (the "AI Fashion" product): looks from the clothes you own, for the place, weather and mood | `backend/.../savour` · `frontend/src/savour/` |
| **Ask AI** | All | One assistant that can use every product's tools (AG-UI events over SSE, MCP server at `/mcp`) | `backend/.../assistant`, `tools`, `mcp` · `frontend/src/AskDeepwater.jsx` |
| **AI news** | All | The knowledge base: latest AI news for software engineering, sorted by topic and product. **Future direction starts here.** | `backend/.../news` · `frontend/src/news/` |
| **AI workspace** | Build (owner only) | Board for the owner's five AI roles; turns news into task proposals; voice talk | `backend/.../workspace` · `frontend/src/workspace/` · [`ai-workspace/`](ai-workspace/README.md) |

Live: frontend <https://frontend-production-3165.up.railway.app>, backend
<https://backend-production-c912.up.railway.app> (Railway).

## Start here

| You are… | Read, in this order |
| --- | --- |
| A new developer | this page → [ARCHITECTURE.md](ARCHITECTURE.md) → [docs/DEVELOPING.md](docs/DEVELOPING.md) → [CONTRIBUTING.md](CONTRIBUTING.md) |
| An AI agent (Claude Code, Codex, …) | [AGENTS.md](AGENTS.md) (rules + commands, one page) |
| The product owner | [STATUS.md](STATUS.md) (what is live, what waits on you) → [docs/product/news-knowledge-base.md](docs/product/news-knowledge-base.md) |
| Looking for a document | [docs/README.md](docs/README.md) (map of every doc) |

## Run it in two minutes

Needs Java 25 and Node.js 22.

```bash
./gradlew :backend:bootRun                 # API on http://127.0.0.1:8081 (Windows: gradlew.bat)
cd frontend && npm ci && npm run dev       # app on http://127.0.0.1:5173, proxies /api and /graphql to 8081
```

Open <http://127.0.0.1:5173>, create an account, and you land on **Home**: products grouped by category plus the
latest AI news. Without any API keys everything works; AI features fall back to rule-based answers that say so.
Details, environment variables, tests and deploy: [docs/DEVELOPING.md](docs/DEVELOPING.md).

## How it is built, in one picture

```
 Browser (React 19 + Vite, one page app)
   Home · Echo · Harbor · Amber · Savour · Ask AI · AI news · Workspace
          │  REST /api/v1/**  ·  GraphQL /graphql (Echo)  ·  SSE (Ask AI)
          ▼
 Spring Boot 4 backend, Java 25 — ONE deployable, a modular monolith
   common ◄ platform ◄ products (echo, exam, writing, harbor, amber, savour, pricing, news)
                         ◄ adapters (tools, assistant, mcp, workspace, api, notify)
          │                                   │
          ▼                                   ▼
   PostgreSQL (H2 file locally)        AI providers behind ports
                                       (Gemini via OpenAI-compatible API, Claude optional)
```

Module rules are enforced by a test (`ModuleBoundariesTest`). Why and how: [ARCHITECTURE.md](ARCHITECTURE.md).
