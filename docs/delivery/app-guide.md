# App guide: Deepwater, product by product

> Read by the deepwater-developer role skills (`role-product-manager`, `role-business-analyst`,
> `role-ai-architect`, `role-software-architect`, `role-ux-designer`, `role-qa-engineer`) and by
> `grill-me`, so every role judges a change against the product it touches. The skills are generic;
> everything Deepwater-specific is here. Status words: **confirmed** (owner's decision),
> **proposal** (written, not confirmed), **open** (owner must decide). Measures are proposals until
> the owner confirms them. Product scope details live in `docs/product/<product>/README.md` and
> [STATUS.md](../../STATUS.md); when this file and those disagree, those win and this file is fixed.

## The family

Deepwater is the parent brand (confirmed). Products share one account, one profile, one design
system (Deepwater blue, shared `frontend/src/ui` components; a product does not get its own colours,
confirmed for Amber 2026-11-18), one AI approach (ports with fallbacks) and one platform (security,
payments, notifications). The story that links them (owner, 2026-11-08): *learn a language → find a
job abroad → move → meet people → feel good in your style*.

Cross-product rules for every role:

- A capability needed by two products goes to the platform once (profile, AI ports, payments, mail).
- A product may read another's data only through an opt-in the person switched on (example: Amber
  shows Echo languages only when both people enable it).
- No Duolingo-style streaks, hearts, leagues or guilt (confirmed for Echo; proposal for all).
- Every AI feature works, honestly labelled, with no key set.

## Echo: languages, by pattern

| | |
| --- | --- |
| User | Adults learning Danish, German or Polish, often to pass a state exam (PD3, B1) for work or residence; often on a phone, often in a second language |
| Job | "When I have 15 minutes, I want to practise exactly what I'm weak at, so I pass the exam and can work and live there" |
| Today | Courses (lessons, phrase cards with Leitner boxes, Today/Practice/My cards/Progress), exam practice with 5 tests each, handwritten writing check (photo → AI check → teacher verifies) |
| Non-negotiables | Learn through context and patterns (core idea, confirmed); no streaks/hearts; AI marking always labelled, teacher verifies writing (confirmed 2026-11-30); course content is the owner's or licensed: paid materials are used for structure only, never copied |
| Measures (proposal) | Mock exams completed per learner per week; part scores improving over 4 weeks; learners reaching "B1 ready" |
| Open | Core learning algorithm (discussion only until owner says); memory model fixes in the roadmap; review day boundary (learner time zone vs UTC); publishing draft A1 lessons |

Role questions: *PM* which exam part blocks most learners? *AI architect* how is marking evaluated
against teacher grades? *UX* can a learner finish a practice set one-handed on a phone? *QA*
æ ø å, ą ę ł, ß in every input and comparison.

## Harbor: find the job, plan the move

| | |
| --- | --- |
| User | People moving (or wanting to move) to Denmark, Sweden, Norway or Switzerland for work |
| Job | "When I look for work abroad, I want to see which jobs fit me *and* which I may legally take, so I apply only where I have a real chance" |
| Today | CV → rule-based talent profile → jobs scored 0-100 with reasons, visa and local-language filters, application tracker, country guides, CV check, "Move to Denmark" plan |
| Non-negotiables | Visa status never changes the match score; permit guides link official sources and say "not legal advice"; Harbor never sends anything to employers; CV and profile private and deletable |
| Measures (proposal) | Profiles completed; applications tracked per active user; share of shown jobs the person may legally take |
| Open | Product name "Harbor" not confirmed by owner; job sources and their terms |

Role questions: *BA* where does each visa rule come from, and its date? *AI architect* does a model
add anything over the rules here, measured? *QA* PDFs in odd formats, CVs in Polish/Danish.

## Amber: meet people, both say yes first

| | |
| --- | --- |
| User | Adults (18+) looking for dating, new friends or a language partner, often new in town |
| Job | "When I'm new somewhere, I want to meet people who share my intent, safely, without endless swiping" |
| Today | One shared Deepwater profile, explained suggestions, mutual-yes chat, block/report, new in town, language partner, safe meet link, scam guard |
| Non-negotiables | Chat only after mutual yes; every suggestion explains itself (no hidden score); members' private data **never** sent to an AI model; joinable without Echo; Deepwater colours only |
| Measures (proposal) | Mutual-yes rate; conversations that reach a reply; reports per 1,000 chats (lower is better) |
| Open | Photo moderation, age check, who reviews reports, message retention. Public launch waits on moderation (scope doc) |

Role questions: *PM* what is the abuse case of this feature? *BA* what happens on block, report,
delete account? *QA* cross-member access on every Amber endpoint, rate limits. *UX* are safety
tools visible where people meet?

## Savour: looks from the clothes you own

| | |
| --- | --- |
| User | People who want to feel good in what they wear without buying more (proposal; owner named the product 2026-12-12) |
| Job | "When I get dressed for an occasion, I want a look from my own wardrobe that fits my style" |
| Today | First section: AI stylist (wardrobe items, occasion, style → suggested look); `RuleStylist` fallback without a key |
| Non-negotiables | Mood from the teaser work: relaxed, attractive, deep, not tiring; tagline meaning "savour life", not "add colour"; no symbols in brand visuals; teaser claims no features, dates or prices that do not exist |
| Measures (proposal) | Looks generated per wardrobe; looks saved/worn |
| Open | Audience, business model and the next sections; photo handling and privacy for wardrobe images |

Role questions: *AI architect* rules vs model: what does the model add, by evaluation? *UX* calm,
image-led screens on phone. *PM* what is the smallest thing worth paying for?

## Platform and owner tools

**Ask AI** (assistant with tools, AG-UI events over SSE, MCP server at `/mcp`): tools run with the
signed-in user's rights; every step shown. **Knowledge / AI news**: new direction starts here as a
proposed workspace task citing the item (owner rule, see
[news-knowledge-base.md](../product/news-knowledge-base.md)). **AI workspace** (owner only): five role
agents propose, the owner approves; voice talk is very important to the owner. **Payments**: Stripe
Payment Links; does not yet unlock access automatically. **Deploy**: Railway; nothing is merged,
deployed or published without the owner's explicit word.

Role questions for any platform change: which products depend on it, and is it backwards
compatible for each? Does it keep working with no AI key?
