# Documentation map

Every document, grouped by what you need. **Current** documents describe the code as it is; **background**
documents are older proposals and research, kept for the reasoning behind decisions.

## Start

| Document | For |
| --- | --- |
| [../README.md](../README.md) | What Deepwater is, products, run in two minutes |
| [../AGENTS.md](../AGENTS.md) | Rules and commands for AI agents (Claude Code loads it through `CLAUDE.md`) |
| [../ARCHITECTURE.md](../ARCHITECTURE.md) | Diagrams (layers, request flow, Ask AI, knowledge flow, Railway), modules, frontend, AI ports |
| [DEVELOPING.md](DEVELOPING.md) | Run, environment variables, test, where to add a feature, deploy |
| [../CONTRIBUTING.md](../CONTRIBUTING.md) | Commits, format, tests |
| [../STATUS.md](../STATUS.md) | What is live, what waits on the owner |

## Products (current)

| Product | Document |
| --- | --- |
| AI news, the knowledge base | [product/news-knowledge-base.md](product/news-knowledge-base.md) |
| Echo exams | [product/polish-b1/](product/polish-b1/README.md), [product/danish-pd3/](product/danish-pd3/README.md), [product/german-b1/](product/german-b1/README.md) |
| Echo course publishing (teacher) | [guides/teacher-guide.md](guides/teacher-guide.md) |
| Harbor | [product/harbor/README.md](product/harbor/README.md) |
| Amber | [product/amber/README.md](product/amber/README.md), [competitor pain points](product/amber/competitor-pain-points.md) |
| Savour (AI Fashion) | Code: `backend/src/main/java/com/deepwater/savour`, `frontend/src/savour` |
| AI workspace | [../ai-workspace/README.md](../ai-workspace/README.md), [specs/53-ai-workspace.md](specs/53-ai-workspace.md), story autopilot [specs/story-autopilot.md](specs/story-autopilot.md) |
| Ask AI + MCP server | [architecture/AI_ASSISTANT_AND_MCP.md](architecture/AI_ASSISTANT_AND_MCP.md) |
| UI components | [../frontend/src/ui/README.md](../frontend/src/ui/README.md) |

## Decisions and plans

| Document | Status |
| --- | --- |
| [architecture/adr/](architecture/adr/) | Accepted decisions (0001 plugin, 0002 AI workspace in the monolith, 0003 Echo algorithm, 0004 module boundaries) |
| [specs/](specs/) | Feature plans, one per issue |
| [delivery/repository-mapping.md](delivery/repository-mapping.md) | How the `deepwater-developer` plugin maps to this repo |
| [product/ROADMAP.md](product/ROADMAP.md) | Echo roadmap, proposal |

## Operations

| Document | For |
| --- | --- |
| [operations/payments.md](operations/payments.md) | Stripe Payment Links |
| [operations/email-and-notifications.md](operations/email-and-notifications.md) | Email providers, Signal |

## Background (older; read for context, not as current truth)

| Document | Why it is kept |
| --- | --- |
| [product/DEEPWATER_MATERIALS_BASED_PROPOSAL.md](product/DEEPWATER_MATERIALS_BASED_PROPOSAL.md) | Original Echo method from the Danish materials (Sept 2026) |
| [product/DEEPWATER_PRODUCT_SCOPE_AND_ACCEPTANCE.md](product/DEEPWATER_PRODUCT_SCOPE_AND_ACCEPTANCE.md) | First acceptance criteria |
| [architecture/DEEPWATER_TARGET_ARCHITECTURE.md](architecture/DEEPWATER_TARGET_ARCHITECTURE.md) | Early target architecture (Kafka, Cosmos DB were options, not chosen) |
| [product/research/](product/research/) | Competitor algorithm research |
| [product/ui/2026-11-15-ui-quality-pass.md](product/ui/2026-11-15-ui-quality-pass.md) | UI audit |
| [archive/architecture-inspiration.md](archive/architecture-inspiration.md) | Lessons from earlier, discontinued projects |
| [demo/](demo/) | Screenshots and clips |

The backend is Java only. A Go rewrite was tried on a separate draft branch and dropped (December 2026); nothing
of it is in `main`.
