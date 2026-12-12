# Developing Deepwater

Everything you need day to day: run, test, add a feature, deploy. Read [ARCHITECTURE.md](../ARCHITECTURE.md) first
for the map.

## 1. Run locally

Needs **Java 25** and **Node.js 22**. Docker is optional (only for the PostgreSQL integration test).

```bash
# terminal 1: backend on :8081, H2 file database in backend/data (delete the folder to start fresh)
./gradlew :backend:bootRun            # Windows: gradlew.bat :backend:bootRun

# terminal 2: frontend on :5173, proxies /api, /graphql, /actuator to :8081
cd frontend
npm ci
npm run dev
```

To see the owner-only parts (AI workspace, course publishing), start the backend with your email as owner and
register with that email:

```bash
DEEPWATER_WORKSPACE_OWNER_EMAIL=you@example.com DEEPWATER_TEACHER_EMAIL=you@example.com ./gradlew :backend:bootRun
```

## 2. Environment variables

All optional locally. Defaults and comments are in `backend/src/main/resources/application.properties`.

| Group | Variables | Without them |
| --- | --- | --- |
| Database | `DB_URL`, `DB_USER`/`DB_PASSWORD` (falls back to `PGUSER`/`PGPASSWORD`) | H2 file database |
| Owner and teacher | `DEEPWATER_WORKSPACE_OWNER_EMAIL`, `DEEPWATER_TEACHER_EMAIL` | No owner/teacher tools |
| AI (Ask AI, Savour, writing) | `ASSISTANT_PROVIDER` (`auto`, `gemini`, `openai-compatible`, `anthropic`, `ollama`, `off`), `OPENAI_COMPAT_BASE_URL`, `OPENAI_COMPAT_API_KEY`, `OPENAI_COMPAT_MODEL`, `ANTHROPIC_API_KEY` | Rule-based fallbacks, labelled as such |
| AI news | `AI_NEWS_ENABLED`, `AI_NEWS_FEEDS` (`Name\|https://url,…`), `WORKSPACE_DAILY_IDEAS` | Seven default public feeds |
| Sign-in | `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`, `GOOGLE_REDIRECT_URI`, `FRONTEND_BASE_URL` | Email + password only |
| Email, Signal | `MAIL_PROVIDER`, `POSTMARK_SERVER_TOKEN`, `MAIL_FROM`, `SMTP_*`, `NOTIFY_CHANNEL`, `SIGNAL_*` | No email sent; see [operations/email-and-notifications.md](operations/email-and-notifications.md) |
| Payments | `PAYMENT_LINK_EXAM_PL`, `PAYMENT_LINK_EXAM_DA`, … | "Payments open soon"; see [operations/payments.md](operations/payments.md) |
| Web | `DEEPWATER_CORS_ALLOWED_ORIGINS`, `PORT` | localhost origins, port 8081 |

Never commit a key. Locally use your shell; in production use Railway variables.

## 3. Test

```bash
./gradlew :backend:spotlessApply                     # format Java (Palantir); CI runs spotlessCheck
./gradlew :backend:test                              # all backend tests incl. ModuleBoundariesTest
./gradlew :backend:test --tests '*HarborApiTest'     # one class while you work
cd frontend && npm test                              # node:test on src/**/*.test.mjs
cd frontend && npm run build                         # what the frontend CI job builds
```

CI (`.github/workflows/ci.yml`) runs on every push: backend format + tests + jar, frontend tests + build, and a
Conventional Commits check on the PR title. `PostgresIntegrationTest` needs Docker and is skipped without it.

## 4. Add a feature: where things go

| You want to… | Do this |
| --- | --- |
| Add a backend endpoint to a product | Controller in that product's package (thin, no SQL) → service with the logic and SQL → records as DTOs. Test next to the others in `backend/src/test/java/com/deepwater/<product>/` |
| Make an endpoint public (no sign-in) | Add it to `platform/security/SecurityConfiguration` `permitAll`. Everything else under `/api/**` needs a session |
| Change the database | Append to `backend/src/main/resources/schema.sql` with `CREATE … IF NOT EXISTS` / `ALTER … ADD COLUMN IF NOT EXISTS`. Never drop or rename in place |
| Give the AI a new ability | Implement `tools.ToolProvider` in your product; the tool appears in Ask AI and the MCP server. Check the user's rights inside the tool |
| Call a model | Add a port interface + a rule-based fallback, like `savour.AiStylist` / `RuleStylist`. Parse and validate the output |
| Add a new product | New package `com.deepwater.<id>` (add it to `PRODUCTS` in `ModuleBoundariesTest`), add an entry to `PRODUCTS` in `frontend/src/app/config.js` with a `category`, an `icon` (from `frontend/src/ui/icons.jsx`) and a short `tag`, add `frontend/src/<id>/` and render it in `main.jsx`. The nav, Home and the shared page header (icon, name, tag) all read `SCREENS` in config, so the product screen starts below the header with its `Tabs` (tab ids get icons from `TAB_ICONS`) |
| Add a screen that is not a product | Add it to `SCREENS` in `app/config.js` (`nav: false` keeps it out of the nav, `ownerOnly: true` shows it only to the owner) and render it in `main.jsx` |
| Add or rename a tab, a drop-down choice or a field limit | `frontend/src/app/content.js` (`TABS`, `OPTIONS`, `LIMITS`); screens read it. A new tab id also needs an icon in `TAB_ICONS` (`ui/icons.jsx`); `content.test.mjs` checks it. Keep `LIMITS` in step with the backend DTO validation |
| Add a language or exam | `ECHO_LANGUAGES` in `app/config.js`; exam content as JSON in `backend/src/main/resources/exam/<exam-id>.json` |
| Add course lessons | JSON files in `backend/src/main/resources/echo/catalog/` (imported as drafts) or upload in the app; see [guides/teacher-guide.md](guides/teacher-guide.md) |
| Add a news source | `AI_NEWS_FEEDS` variable; topic and product keyword rules in `news/NewsFeeds.java` |
| Add a UI element | Use `frontend/src/ui` components and `style.css` tokens; never a hex colour in a component. Prefer an icon + short label over a sentence |
| Write pure frontend logic | Put it in `<product>/<product>Tools.js` and test it in `<product>Tools.test.mjs` |

Bigger features: write a short spec first in `docs/specs/` (template from the `deepwater-developer` plugin,
`/deepwater-developer:spec`), and record lasting decisions as an ADR in `docs/architecture/adr/`.

## 5. Deploy (Railway)

| Service | URL | How it deploys |
| --- | --- | --- |
| backend | <https://backend-production-c912.up.railway.app> | **Automatically on every merge to `main`** (root `Dockerfile`) |
| frontend | <https://frontend-production-3165.up.railway.app> | **Manually** (`railway up` from `frontend/`, `frontend/Dockerfile`, nginx). It has no GitHub source link yet; link it in Railway → frontend → Settings → Source (repo, `main`, root `/frontend`) to make it automatic |
| Postgres | Railway add-on | `DB_URL` must be set on the backend, or data is lost on redeploy |

Health check: `GET /actuator/health`. A 401 from `/api/**` comes back as a ProblemDetail with a `requestId`; search
the backend logs for that id.

Rules: only the owner decides when to merge and deploy. A deploy of a branch that is not merged is replaced by the
next automatic backend deploy from `main`.

## 6. Conventions

See [CONTRIBUTING.md](../CONTRIBUTING.md): Conventional Commits (`feat(harbor): …`), Palantir format, one PR per
goal, tests for every behaviour change. Write user-facing text short and plain; numbers, not adjectives.
