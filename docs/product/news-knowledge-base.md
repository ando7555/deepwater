# AI news: the knowledge base Deepwater grows from

The **AI news** page is Deepwater's knowledge base. It collects the latest AI news for software engineering,
sorts it, and is the agreed starting point for future direction: new features, model choices and product ideas
are proposed from what this page shows, not invented from scratch.

## What it does today (built)

| Step | Where | Detail |
| --- | --- | --- |
| Read | `backend/.../news/NewsService.java` | Public RSS/Atom feeds, every 3 hours (first read 90 s after start). Owner can refresh by hand (at most every 10 min) |
| Sort | `news/NewsFeeds.java` | Topic: CODING, AGENTS, MODELS, INFRA, SECURITY or GENERAL. Products: ECHO, HARBOR, AMBER, AI_FASHION (Savour), ASK_DEEPWATER, PLATFORM, by whole-word keyword rules |
| Keep | `ai_news` table | 30 days |
| Show | `frontend/src/news/AiNewsFeed.jsx` | Home shows the latest items; "See all news" opens the full page with a topic filter. API (also filters by product): `GET /api/v1/news?topic=&product=&limit=` |
| Turn into ideas | `workspace/WorkspaceNews.java` | In the owner's AI workspace, "recombine" lets one AI role turn fresh items into **PROPOSED** tasks; a daily run does it once a day, using each item at most once |

Safety: feed text is internet data. The parser refuses DTDs and external entities, strips HTML and clips every
field; the AI roles treat it as data, never instructions. Recombining only proposes; nothing starts until the
owner approves.

## How to use it for new direction

```
 news item ──► proposed task (cites the item, names the product) ──► owner approves ──► spec in docs/specs/ ──► PR
```

1. Read the page filtered by the product you work on.
2. When an item suggests a change, propose it as a workspace task (in the app, or MCP `workspace_propose_task`)
   with the item's link, the product, the user problem it solves and how you would measure it.
3. The owner approves or rejects. Only approved tasks are built.
4. Larger changes get a short spec in `docs/specs/` and, if the decision lasts, an ADR.

## Configure

| Variable | Default |
| --- | --- |
| `AI_NEWS_ENABLED` | `true` |
| `AI_NEWS_FEEDS` | GitHub blog AI, InfoQ AI, The New Stack AI, Simon Willison, Hugging Face blog, TechCrunch AI, Hacker News AI (`Name\|https://url`, comma separated) |
| `WORKSPACE_DAILY_IDEAS` | `true` |

## Next steps (proposals, not built)

- Let members save an item to Echo cards (learn the English terms) or to a reading list.
- Per-product news on each product page (the API filter already exists).
- Score items by how often the owner approves ideas from them, to rank sources.
