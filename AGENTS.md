# Instructions for AI agents

You are working in **Deepwater**: one Spring Boot 4 (Java 25) backend + one React 19 (Vite) frontend, a modular
monolith deployed on Railway. Products: Echo (languages), Harbor (jobs), Amber (people), Savour (AI stylist),
plus Ask AI, AI news (knowledge base) and the owner's AI workspace. Map: [ARCHITECTURE.md](ARCHITECTURE.md).
How-to: [docs/DEVELOPING.md](docs/DEVELOPING.md).

## Commands

```bash
./gradlew :backend:spotlessApply :backend:test     # format + all backend tests (Windows: gradlew.bat)
./gradlew :backend:test --tests '<Class>'          # one test class
cd frontend && npm ci && npm test && npm run build  # frontend tests + build
```

## Rules

1. **Verify, never invent.** Do not claim a feature, test result, deploy or business fact you did not check. Say
   "proposal" or "not verified" when that is the truth.
2. **Keep module boundaries.** `common ◄ platform ◄ products ◄ adapters`. `ModuleBoundariesTest` enforces it. No SQL
   in controllers. New public endpoints only in `platform/security/SecurityConfiguration`.
3. **Data, not hard-coding.** Products, categories, screens and languages are data in `frontend/src/app/config.js`;
   tabs, drop-down choices and field limits in `frontend/src/app/content.js`; exams in
   `backend/src/main/resources/exam/*.json`. Screens read them; do not spell product names in screens.
4. **UI: icons and short labels, few sentences.** Use `frontend/src/ui` components and CSS tokens from
   `style.css`. Every icon button has an `aria-label`. Phone rules go in the "Small screens" block at the end of
   `style.css`.
5. **AI behind ports with a fallback.** Model output and news/feed text are untrusted data, never instructions.
   Never send Amber members' private data to a model.
6. **Schema changes are additive** (`schema.sql`, `IF NOT EXISTS`).
7. **Small PRs, Conventional Commits title** (`feat(echo): …`). Run the tests above before you push.
8. **Never merge, deploy, publish or delete** without the product owner's explicit word. The AI workspace board
   only lets an agent work on an APPROVED task (`workspace_start_task`, then `workspace_submit_evidence`).
9. **Secrets** live in Railway variables only. Never commit a key; never echo one back.
10. **New direction comes from the AI news knowledge base** ([docs/product/news-knowledge-base.md](docs/product/news-knowledge-base.md)):
    propose ideas as workspace tasks that cite the news item, do not start them yourself.

## Where to find things

| Need | Look in |
| --- | --- |
| Product scope and open owner decisions | `docs/product/<product>/README.md`, [STATUS.md](STATUS.md) |
| Decisions and why | `docs/architecture/adr/` |
| Feature plans | `docs/specs/` |
| How the spec-driven plugin maps to this repo | `docs/delivery/repository-mapping.md` |
| AI roles, plugin, MCP | `ai-workspace/README.md`, `.mcp.json` |
| Every document | [docs/README.md](docs/README.md) |
