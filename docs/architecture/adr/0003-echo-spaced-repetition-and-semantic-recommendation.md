# ADR-0003: Echo spaced repetition and semantic recommendation algorithm selection

## Status

Proposed (2026-11-30). Amended 2026-12-20: grammar-map semantic search (§6) after the owner
approved the grammar map design; open question 2 answered (Gemini).

## Context

Echo has two algorithm-driven features:

1. **Card review scheduling** (`EchoCardService`) — a Leitner system with six boxes and
   intervals `[0, 1, 3, 7, 14, 30]` days. A miss moves a card back one box, not to the start,
   so a poor session does not erase prior progress.
2. **Skill mastery and review scheduling** (`EchoService`) — a fixed mastery step (±0.2 per
   attempt, clamped to [0.0, 1.0]) and streak-based review intervals `[1, 3, 7, 14]` days.
3. **Audio lesson recommendation** (`EchoService.chooseAudioRecommendation`) — a deterministic
   scorer that counts keyword overlaps between the learner's stated goal and each lesson's title,
   topic, and topic tags, then adds a band-match bonus (100 points) for lessons whose editorial
   level matches the learner's self-reported familiarity.

Product documents describe a future "explainable choice loop" where semantic similarity improves
recommendations beyond keyword overlap. `STATUS.md` defers vector retrieval beyond the
content-reviewed MVP, but names it as the next step.

Algorithm developers need an authoritative guide covering:

- which algorithms are active, and why,
- which port interfaces they must target when writing new implementations,
- the exact fallback chain when the vector store is absent or unhealthy,
- the performance budgets and model boundary rules they must respect.

This ADR provides that guide. No code changes in this ticket; ports and new adapters are
implemented in separate issues.

## Decision drivers

- KISS: the simplest algorithm that fits the current dataset is preferred.
- YAGNI: SM-2, FSRS, and a dedicated vector database are not justified at MVP scale.
- Testability: every algorithm must be testable without an external service or model call.
- Explainability: the reason string shown to the learner must be truthful about the method used.
- Privacy: learner PII and Amber member data are never sent to any model.

## Decisions

### 1. Spaced repetition — cards

**Retain the Leitner implementation in `EchoCardService`.**

The six-box schedule with the softened-miss rule (back one box, not to the start) already provides
the main benefit of spaced practice at a data volume where per-card difficulty factors add
complexity without measurable accuracy gain. The implementation is deterministic, fully tested,
and has no external dependencies.

Introduce a `ReviewScheduler` port (inbound: card and grade; outbound: next review instant and
new box). The existing Leitner logic registers as the default implementation. Future algorithm
developers implement the same port; no service or adapter code changes.

### 2. Spaced repetition — skill mastery

**Retain the fixed-step streak scheduler in `EchoService.updateSkillState`.**

Fixed ±0.2 mastery steps and streak-based intervals are equivalent to SM-2 for learners with
fewer than roughly 50 active skills and fewer than 50 reviews per skill. The MVP lesson catalogue
is small (dozens of published skills per language). SM-2 computes per-item ease factors that
converge meaningfully only after 100+ reviews; requiring that much history before the scheduler
improves would delay any benefit by weeks.

**Re-evaluate SM-2 when any of the following thresholds are reached:**

- Average active skills per learner exceeds 50.
- Average reviews per skill exceeds 50.
- Learner-reported "review feels too soon / too late" feedback exceeds 20 % of sessions.

Introduce a `ReviewScheduler` port shared with card scheduling, or a separate
`SkillReviewScheduler` port if the input/output shapes diverge (open question, see §7).

### 3. Lesson recommendation — primary algorithm

**Retain keyword-overlap + level-band scoring as the primary (and fallback) algorithm.**

The scorer requires no external service, runs in a single pass over the lesson list, and returns
an explainable reason string. It is the default when the vector adapter is absent, unavailable,
or returns an error.

Introduce a `LessonRecommender` port (inbound: learner profile + candidate lesson list; outbound:
recommended lesson ID + reason string). `KeywordLessonRecommender` is the default adapter.

### 4. Lesson recommendation — vector similarity adapter

**Add `VectorSimilarityLessonRecommender` as an optional adapter behind the `LessonRecommender`
port when a vector store is available.**

Algorithm:
1. At lesson publish time (async, not blocking publication): embed `title + topic + objective`
   using the configured `TextEmbeddingPort`. Store the vector alongside the lesson record.
2. At recommendation time: embed the learner's goal statement using the same model and dimension.
   Compute cosine similarity between the goal vector and each lesson vector.
   Re-rank by level-band proximity as a tiebreaker.
3. Return the top-ranked lesson ID and an explanation that names the method.

**Fallback:** if `VectorSimilarityLessonRecommender` throws or its vector store is unhealthy,
`LessonRecommenderService` catches the error, logs a warning (no stack trace at INFO level),
and delegates to `KeywordLessonRecommender`. The learner sees an explanation that reflects the
keyword method, not the failed vector call.

### 5. Fallback chain summary

```
LessonRecommenderService.recommend(profile, lessons)
  │
  ├─ VectorSimilarityLessonRecommender (if configured and healthy)
  │       TextEmbeddingPort → embedding model
  │
  └─ KeywordLessonRecommender (always available)
          keyword overlap count + level-band bonus
          no external call
```

No configuration change is needed to operate in fallback mode. The vector adapter is activated
only when `echo.recommendation.vector.enabled=true` is set and a `TextEmbeddingPort` bean is
present on the classpath.

### 6. Grammar-map semantic search (amendment, 2026-12-20)

Echo courses are now story-based, and every language has a grammar map in
`backend/src/main/resources/echo/grammar/<lang>.json` with the same shape: shared categories,
CEFR band, rule, examples, typical mistakes, keywords, and links to lessons and exam parts
(`examId:partId`). Semantic search finds the grammar point, story lesson and exam part that fit a
learner's mistake or question. Owner-approved design:
https://claude.ai/artifact/PcrSamTbQot5jiCXpt3o3f

**Primary (step 2, not built yet):** `GrammarVectorSearch` behind the same `TextEmbeddingPort`.
Grammar points (rule + examples + mistakes) and lessons (title, explanation, story episode) are
embedded at startup only when their text hash changed, stored in one additive table
`echo_grammar_vectors` (kind, ref_id, language_code, text_hash, model, dimension, vector), and
searched in memory with cosine similarity after filtering by language. No pgvector and no
separate database (§C still holds: a few hundred vectors per language).

**Fallback (built, step 1):** `GrammarSearch`, a weighted keyword match (keywords ×3, name and
typical mistakes ×2, examples and rule ×1, rarer words count more). It answers whenever the
vector path is disabled, has no vectors for the language yet, times out, returns an error or a
vector of the wrong dimension. Every result carries `how` = `VECTOR` or `KEYWORDS`, and the
screen says which one answered ("word match, not AI").

```
GrammarLookup.find(language, text)
  ├─ GrammarVectorSearch (echo.grammar.vector.enabled=true, vectors present, healthy)
  │       TextEmbeddingPort → Gemini embeddings (one call per query, 2 s timeout)
  └─ GrammarSearch (always available, in-process, no external call)
```

**Where it is used, in order:** handwritten writing check (each GRAMMAR/WORD mark gets a grammar
point and a lesson, step 1 done), wrong exercise answers, Ask Deepwater grammar questions, next
lesson pick, exam readiness by exam part.

**Evaluation gate:** 40 labelled learner mistakes per language (160). The vector path goes live
only if its top-3 hit rate beats the keyword baseline by 15 points or more; otherwise the keyword
search stays primary. The set runs as a backend test with a fake embedder; the live comparison
runs once by hand and its numbers go into the PR.

**Budgets for this path:** keyword search < 20 ms; vector search < 300 ms including the query
embedding; indexing at startup runs in the background and never blocks startup or a request.
A learner's text is embedded for one query and never stored or logged.

## Options considered

### A. SM-2 for all spaced repetition (rejected for MVP)

SM-2 tracks a per-item ease factor and an inter-repetition interval computed from the ease factor
and a performance rating (0–5). It converges to accurate intervals after roughly 100 reviews per
item. The Echo MVP has fewer than 20 published skills per language and typical learners will not
reach 50 reviews per skill in the first months of operation.

**Rejected** because: added state (ease factor), more complex interval formula, and no measurable
accuracy gain at the current data volume. Add when the usage thresholds in §2 are met.

### B. FSRS (Free Spaced Repetition Scheduler, rejected for MVP)

FSRS fits four per-learner parameters from review history using a gradient-descent procedure. It
is more accurate than SM-2 for experienced users with weeks of history, but requires at least
several weeks of data before parameter estimates are reliable. Cold-start behavior reverts to
SM-2-like defaults.

**Rejected** because: requires retention data that does not exist yet. Consider adding as an
optional `ReviewScheduler` once individual learners accumulate 200+ graded reviews.

### C. Dedicated vector database (rejected for MVP)

Pinecone, Qdrant, Weaviate, and pgvector each offer low-latency approximate-nearest-neighbour
search at large scale. The Echo lesson catalogue is expected to remain below 1000 items at MVP
scale; at that volume, in-process dot-product similarity over pre-fetched 768-dimensional vectors
runs in well under 10 ms.

**Rejected** because: adds an infrastructure dependency, an availability risk, and operational
cost without a performance benefit at current data volumes.

**Re-evaluate when** the lesson catalogue exceeds 1000 items or the in-process recommendation
path contributes more than 200 ms to the GraphQL response time. If pgvector is chosen, it
should be added to the existing PostgreSQL instance rather than as a separate service.

### D. Embedding at query time (rejected)

Computing an embedding for the learner goal on every recommendation request doubles the latency
and costs for the most common read path.

**Rejected** because: lesson vectors are stable (a lesson's metadata changes only on revision);
pre-computing at publish time amortizes the cost over all future queries. The goal embedding
is re-computed at query time only for the learner's current stated goal, which is short
(≤ 300 characters) and cached for the duration of the session.

## Performance and model boundary rules for algorithm developers

### Performance

| Concern | Budget | Notes |
|---|---|---|
| Recommendation response (keyword fallback) | < 50 ms | In-process, SQL-backed, no model call |
| Recommendation response (vector path) | < 500 ms total GraphQL budget | Includes one embedding call for the goal |
| Embedding generation per lesson | < 30 s | Async background task, not in the request path |
| In-process cosine similarity | < 10 ms | ≤ 1000 lessons at 768 dimensions |
| Maximum embedding dimension | 768 | Exceeding this requires a schema migration |

### Model boundaries

1. **The embedding model is an outbound port.** Algorithm code calls `TextEmbeddingPort.embed(text)`
   and receives a `float[]`. It never constructs an HTTP request, reads an API key, or references
   a provider by name. The adapter name and provider are set in application configuration.

2. **Amber member data is never sent to any model.** Any recommendation path that touches
   the learner profile must check the `amberMember` flag and refuse to call the embedding port
   if it is true. This is a hard invariant, not a configuration option.

3. **No learner free text or PII leaves the application through the recommendation path.**
   The only text sent to the embedding model is the learner's stated goal (a short, voluntary
   self-description) and lesson metadata (title, topic, objective — teacher-authored, not personal).

4. **Model output is untrusted numeric data.** Validate that the returned vector has exactly the
   expected dimension before storing or comparing it. A dimension mismatch is a hard error,
   not a silent truncation.

5. **Algorithm code is deterministic from the port's perspective.** `TextEmbeddingPort` has a
   fake/stub implementation used in all unit and integration tests. No test requires a live model.

6. **Never log vectors, embeddings, or the learner's goal text at INFO level or above.**
   These may appear in DEBUG logs for local development only.

## Consequences

- Algorithm developers target `ReviewScheduler` and `LessonRecommender` ports, never the
  `EchoCardService`, `EchoService`, or any database table directly.
- The `AudioRecommendation.reason` string must reflect the actual method used (keyword or vector),
  so learners see an honest explanation.
- Switching the default recommendation adapter in production requires a migration plan and
  owner approval; it is not a configuration-only change.
- Adding SM-2 or FSRS requires implementing the `ReviewScheduler` port and updating the Spring
  bean selection; existing service and adapter code is unchanged.
- Vector similarity can be enabled without changing the GraphQL schema, service interfaces, or
  any test that does not cover the recommendation path.
- The `KeywordLessonRecommender` fallback must remain in the codebase as long as a vector adapter
  is optional; it must not be deleted as "dead code".

## Open questions

1. Should `ReviewScheduler` be one port shared by cards and skills, or two separate ports?
   Cards use a box integer and a `Grade` enum; skills use a mastery double and a boolean for
   correctness. A shared port would need a richer input type. Assign to the algorithm developer
   before any port implementation ticket is started.

2. ~~Which embedding model is chosen for the first real `TextEmbeddingPort` adapter?~~
   Answered 2026-12-20: Gemini embeddings through the existing OpenAI-compatible endpoint and
   key (`/embeddings`, model `gemini-embedding-001`, output dimension requested as 768 to stay
   within the budget above; confirm the model name and free-tier limits on Google's docs before
   building). The model name and dimension are stored per vector, so a model change re-embeds
   instead of mixing vectors.

## Evidence

- `docs/specs/draft-echo-ai-algorithms.md` — feature plan for this ADR
- `EchoCardService.java` — Leitner implementation (`BOX_INTERVAL_DAYS`)
- `EchoService.java` — skill scheduler (`updateSkillState`) and keyword recommender (`chooseAudioRecommendation`)
- `EchoCardsTest.java` — Leitner regression tests
- `STATUS.md` — explicit deferral of vector retrieval beyond the MVP
- `GrammarMap.java`, `GrammarSearch.java`, `echo/grammar/*.json`, `GrammarMapTest.java` — grammar
  maps and the keyword fallback (§6)