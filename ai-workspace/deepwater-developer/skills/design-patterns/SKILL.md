---
name: design-patterns
description: Choose and apply design patterns that fit a Java/Spring + React modular monolith - ports and adapters, strategy, factory, decorator, template method, observer/domain events, outbox, specification, builder, anti-corruption layer, plus anti-patterns to avoid - always starting from the problem, never from the pattern. Use when the user asks "which pattern", "design patterns", "how should I structure this", or when a design has repeated switches, vendor lock-in, or tangled integrations.
argument-hint: "<the problem or code to structure>"
skills:
  - mentor
  - design-principles
---

# Design patterns

Problem: $ARGUMENTS

A pattern is a named solution to a recurring problem. Start from the problem in the code you have.
If no problem from the table below is present, the answer is "no pattern": write the plain code.

## Patterns that earn their place here

| Problem you actually have | Pattern | Spring / React shape |
| --- | --- | --- |
| Business code must not depend on a vendor (AI model, mail, payments, storage) | **Ports and adapters** (hexagonal) | Interface in the module (port), `@Component` per vendor (adapter), chosen by configuration; a fake for tests and a fallback when no key |
| Several interchangeable algorithms chosen at runtime (marking rubric per exam, matching per product, provider per config) | **Strategy** | `Map<String, Strategy>` injected by Spring, or an enum with behaviour |
| Creating the right implementation needs logic | **Factory** | `@Configuration` `@Bean` method that reads properties; static factory `of(...)` on records |
| Add retry, timing, caching, metrics or logging around a call without touching it | **Decorator** | Wrapper implementing the same port (`RetryingModel implements AssistantModel`) |
| Same steps, different details in each variant | **Template method** (or a function parameter) | Prefer passing a lambda over an abstract base class |
| Other modules must react to something without the source knowing them | **Observer / domain events** | `ApplicationEventPublisher` + `@EventListener` / `@TransactionalEventListener(AFTER_COMMIT)` |
| An event or message must not be lost if the process dies after commit | **Transactional outbox** | Write event row in the same transaction; a scheduled job publishes and marks sent; consumers idempotent |
| Query rules combine in many ways (filters) | **Specification** / query object | Small composable predicates or a criteria record that builds SQL safely |
| Many optional fields at construction | **Builder** | Records with a static builder or "wither" methods; test data builders |
| An external model leaks into your domain (job feeds, payment webhooks, model JSON) | **Anti-corruption layer** | A mapper at the edge translating to your records; validate everything |
| One request must call several steps and stop safely on failure | **Pipeline / chain of responsibility** | List of steps with a shared context; each step small and testable |
| The UI needs data shaped for one screen | **Backend for frontend / view model** | A query endpoint returning a screen-shaped DTO; pure mapping function in the frontend |
| Repeated retries hurt a failing dependency | **Circuit breaker + bounded retry with backoff** | A decorator or a library; always with a timeout and a fallback |

React: **container/presentational split** (logic hooks or pure modules + dumb components),
**composition** via `children` instead of prop-drilled flags, **config as data** for products,
tabs and options, **custom hooks** for shared stateful behaviour.

## Anti-patterns to catch in review

- **God service**: one class that knows every rule of a product. Split by use case.
- **Anemic pass-through layers**: controller → service → repository where the service only forwards. Remove the layer or give it the rules.
- **Pattern-first design**: abstract factories, visitors or generic repositories with one use.
- **Distributed monolith**: services that must deploy together. Keep the modular monolith until a real reason (independent scaling, team, failure isolation) appears.
- **Leaky adapter**: vendor types (SDK classes, HTTP clients) in domain signatures.
- **Event soup**: events used for synchronous request/response; hidden control flow nobody can trace.
- **Singleton state**: mutable static fields in a multi-threaded server.

## Output

For the problem given: name the forces (what varies, what must stay stable), propose at most two
options (one may be "no pattern"), show the smallest code sketch of the chosen one in the
repository's own style, list the tests it needs, and note whether it deserves an ADR.
