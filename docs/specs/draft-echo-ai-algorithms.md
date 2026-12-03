# Feature plan: Echo AI — spaced repetition and semantic recommendation algorithm selection

## 1. Ticket metadata

- Ticket: workspace task `6b26d6c2-c1f3-4744-a91e-82919069de12` (ECHO)
- Title: Draft ADR for Echo spaced repetition and semantic recommendation algorithms
- Owner: ai-architect agent
- Product/domain owner: Deepwater owner
- Target release: before any algorithm-developer implementation work starts
- Status: `DRAFT`
- Related tickets/MRs: ADR-0003 `docs/architecture/adr/0003-echo-spaced-repetition-and-semantic-recommendation.md`

## 2. Business outcome

### Problem

Echo has two live algorithm-driven features (card review scheduling, audio lesson recommendation) and
a roadmap item for vector-based semantic recommendation. There is no written record of which
algorithms were chosen, why alternatives were rejected, or what the upgrade path is. Algorithm
developers therefore have no authoritative guide when they start work on SM-2, FSRS, or vector
similarity.

### Desired outcome

After this change, any algorithm developer can read ADR-0003 and know:
- which spaced repetition and recommendation algorithms are active today and why,
- what port interfaces bound algorithm code from service and adapter code,
- what the exact fallback chain is when the vector store is unavailable,
- what performance budgets and model boundary rules they must respect.

### Scope

- Write ADR-0003 at `docs/architecture/adr/0003-echo-spaced-repetition-and-semantic-recommendation.md`
- Document current algorithm choices (Leitner cards, streak-based skill scheduling, keyword + band recommendation)
- Document `ReviewScheduler` and `LessonRecommender` port interfaces for algorithm developers to target
- State fallback mechanism: keyword matching when vector store is absent or unhealthy
- State performance and model boundary rules

### Out of scope

- Implementing SM-2, FSRS, or any new algorithm (separate tickets)
- Implementing the `TextEmbeddingPort` or a real vector adapter (separate tickets)
- Changing any existing service, test, or database schema
- Amber data, Kafka, model grading, deployment

## 3. Actors, interfaces, and authorization

- Actors: algorithm-developer agent (reader), ai-architect agent (author)
- Required interface(s): none — this is a documentation change
- Required scope(s)/role(s): ai-architect (author); any team member (reader)
- Data classification: `INTERNAL`
- Confirmation required for side effects: `NO`

## 4. Existing-system discovery

### Repository evidence

- Modules/packages inspected: `backend/src/main/java/com/deepwater/echo/`
- Existing entry points: `DeepwaterGraphQlController`, REST per product `/api/v1/...`
- Existing application services/use cases: `EchoService`, `EchoCardService`
- Existing domain rules/validators: Leitner intervals in `EchoCardService.BOX_INTERVAL_DAYS`, streak intervals in `EchoService.REVIEW_INTERVALS`, keyword/band scorer in `EchoService.chooseAudioRecommendation`
- Existing outbound integrations: none for algorithms — all deterministic SQL-backed
- Existing API/interface contracts: `backend/src/main/resources/graphql/schema.graphqls`
- Existing tests: `EchoCardsTest.java` (Leitner behaviour), `EchoTest` (practice/mastery), implicitly integration-level
- Existing architecture/security rules: `docs/delivery/repository-mapping.md`, `ARCHITECTURE.md`

### Compatibility constraints

- Existing behavior to preserve: all existing spaced repetition and recommendation behavior must continue unchanged
- Backward-compatibility requirement: `YES` — no schema or API change
- Migration or deprecation requirement: none for this ADR; future algorithm swaps require their own migration plan

### Reuse decision

| Component | Decision | Evidence/reason | Required regression test |
|---|---|---|---|
| `EchoCardService` (Leitner) | REUSE | Algorithm stays; port design wraps it | `EchoCardsTest` must keep passing |
| `EchoService.updateSkillState` | REUSE | Streak intervals stay | Existing practice tests must keep passing |
| `EchoService.chooseAudioRecommendation` | EXTEND | Becomes keyword fallback adapter behind `LessonRecommender` port | Existing recommendation tests |
| `LessonRecommender` port | NEW | No suitable abstraction exists | New unit tests for port contract |
| `ReviewScheduler` port | NEW | No suitable abstraction exists | New unit tests for port contract |

## 5. Specification

### Business rules

1. The active spaced repetition algorithm for cards is Leitner with intervals `[0,1,3,7,14,30]` days; a miss moves the card back one box, not to the start.
2. The active skill review scheduler uses fixed mastery steps (±0.2) and streak-based intervals `[1,3,7,14]` days.
3. The active lesson recommendation algorithm is keyword-overlap + level-band scoring; it requires no external service.
4. When a vector similarity adapter is configured and healthy, it takes precedence over the keyword adapter for lesson recommendation.
5. When the vector adapter is unavailable or not configured, recommendation falls back silently to the keyword adapter.
6. No learner free text, PII, or Amber member data is passed to any embedding or language model.
7. Embedding generation for a lesson is asynchronous and must not block lesson publication.
8. Recommendation response (including fallback) must complete within the application's GraphQL response budget.

### Input contract

Not applicable — this change produces a documentation artifact only.

### Successful output contract

Not applicable.

### Error contract

Not applicable.

## 6. Acceptance scenarios

```gherkin
Feature: Echo AI algorithm documentation

  Scenario: ADR-0003 is complete and merged
    Given a pull request is open for docs/architecture/adr/0003-...md
    When a reviewer reads the ADR
    Then every acceptance criterion is explicitly addressed in the document
    And the CI pipeline passes (no changed Java source, no test failures introduced)

  Scenario: ADR defines fallback
    Given a developer reads the fallback section of ADR-0003
    When the vector store is listed as unavailable
    Then the ADR specifies that keyword + band matching is used as the fallback
    And the fallback requires no configuration change

  Scenario: ADR defines model boundaries
    Given a developer reads the model boundaries section of ADR-0003
    Then Amber member data is listed as never sent to any model
    And embedding generation is listed as asynchronous, not in the request path
```

## 7. DDD and application design

- Bounded context: Echo learning
- Aggregate root(s): not applicable — ADR only
- Entities: not applicable
- Value objects: not applicable
- Invariants: not applicable
- Domain services: `LessonRecommender` port (future); `ReviewScheduler` port (future)
- Domain events: not applicable
- Command/query: not applicable
- Transaction boundary: not applicable

### Use case

Not applicable — no code is implemented in this ticket.

### Ports and adapters

```text
(future shape, defined by ADR-0003)
GraphQL adapter
    -> EchoService
    -> LessonRecommender port
        -> KeywordLessonRecommender (default, always available)
        -> VectorSimilarityLessonRecommender (optional, requires vector store)
    -> ReviewScheduler port
        -> LeitnerReviewScheduler (cards)
        -> StreakReviewScheduler (skills)
```

## 8. Interface contracts

Not applicable — no interface changes in this ticket.

## 9. AI and Spring AI behavior

- Classification: `AI_ASSISTED` (future) — `DETERMINISTIC` today
- Model/provider: not applicable for this ticket
- Fallback behavior: keyword + band matching (always available, deterministic)
- Evaluation cases: not applicable
- Token/cost limits: not applicable

## 10. Implementation plan

| Step | Files/modules | Evidence required | Owner |
|---|---|---|---|
| 1 | `docs/specs/draft-echo-ai-algorithms.md` (this file) | Spec committed | ai-architect |
| 2 | `docs/architecture/adr/0003-echo-spaced-repetition-and-semantic-recommendation.md` | ADR committed | ai-architect |
| 3 | PR open, CI green | PR link + test lines | ai-architect |

## 11. KISS, YAGNI, and DRY review

### KISS

- No code is changed; the ADR documents the simplest path forward.
- No new framework, pattern, or service is introduced by this ticket.

### YAGNI

- Port interfaces are described in the ADR as a design contract, not implemented here.
- Vector store infrastructure is not provisioned here.
- SM-2 and FSRS are explicitly deferred until usage data justifies them.

### DRY

- Not applicable — documentation change only.

## 12. Security, privacy, and resilience

- No runtime change; existing security model is unchanged.
- The ADR explicitly prohibits sending Amber member data or learner PII to embedding models.
- Fallback design means no external availability dependency is introduced for the MVP.

## 13. Observability and audit

- Not applicable — documentation change only.

## 14. Test plan and evidence

- [x] No Java source changed → existing test suite must be unaffected
- [ ] CI: `./gradlew :backend:test :backend:bootJar` passes on the PR

Commands/evidence:

```text
./gradlew :backend:compileJava :backend:compileTestJava
./gradlew :backend:test :backend:bootJar
```

## 15. ADR and migration

ADR required: `YES`

- ADR: `docs/architecture/adr/0003-echo-spaced-repetition-and-semantic-recommendation.md`
- Decision: Retain current deterministic algorithms; introduce `LessonRecommender` and `ReviewScheduler` ports as the boundary for future algorithm work; fall back to keyword matching when the vector store is absent
- Alternatives rejected: SM-2 (too early for MVP data volume), FSRS (requires weeks of history), dedicated vector database (not justified at MVP scale)

Brownfield migration: not applicable — no existing code is changed.

Rollback: not applicable — documentation only.

## 16. Risks and open questions

### Risks

| Risk | Impact | Mitigation | Owner |
|---|---|---|---|
| ADR describes ports that do not yet exist in code | LOW | The ADR is explicitly a design guide; ports are implemented in separate tickets | ai-architect |
| Algorithm developers implement outside the port boundary | MEDIUM | ADR is the authoritative contract; architecture tests to be added when ports are implemented | algorithm-developer |

### Open questions

- [ ] Should `ReviewScheduler` be a single port for both cards and skills, or two separate ports? — owner: ai-architect, due: before any port implementation ticket