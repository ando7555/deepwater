---
name: spring-boot-testing
description: Test a Spring Boot application the right way - which kind of test to write (plain unit, slice, full context, Testcontainers with a real database, architecture rules), how to keep tests fast and isolated, and how to test security, GraphQL, REST, SSE and AI ports with fakes. Use when writing or reviewing Java/Spring tests, when a test is slow or flaky, when adding Testcontainers, or when the user asks "how do I test this in Spring".
argument-hint: "<class, feature or test to write or review>"
skills:
  - mentor
---

# Spring Boot testing

Target: $ARGUMENTS

First read the repository's test setup: the build file's test dependencies, one existing test of
each kind, and the verification commands in `docs/delivery/repository-mapping.md`. Copy the
project's style before inventing your own. Spring Boot 4 split test support into modules
(for example `spring-boot-starter-webmvc-test`, `spring-boot-resttestclient`) and moved some
annotation packages: take imports from the existing tests or the IDE, not from memory.

## Choose the smallest test that proves the behaviour

| Kind | Use for | Spring context | Speed |
| --- | --- | --- | --- |
| Plain JUnit + AssertJ | Rules, calculations, parsers, mappers, scoring, anything with no I/O | none | ms |
| Architecture test (ArchUnit) | Module boundaries, "controllers do not use JdbcTemplate", no cycles | none | ms |
| Slice test (`@WebMvcTest`, `@JdbcTest`, `@GraphQlTest`, `@JsonTest`) | One layer: request mapping and validation, SQL against a schema, JSON shape | partial | 1-3 s first, then cached |
| Full context (`@SpringBootTest`) | A user journey through security, controller, service and database | whole app | seconds; cache it |
| Testcontainers (`@Testcontainers`, `@ServiceConnection`) | Behaviour that differs on the real database or broker: SQL dialect, `schema.sql`, JSON columns, locking | whole app + Docker | 5-20 s |

Rule of thumb: most tests plain, a handful of slices, one journey per product in full context,
one Testcontainers test per real infrastructure you depend on. Push logic *down* into plain
classes so it can be tested without Spring.

## Rules that keep a suite fast and trustworthy

- **One reason to fail.** Name tests as behaviour: `rejectsInvitationWhenTenAreUnanswered()`.
  Arrange / act / assert, visibly separated.
- **Reuse the context.** Every different set of `@MockitoBean`s, properties or profiles creates a
  new Spring context. Prefer a few shared configurations over a unique one per class.
- **Isolate data, not contexts.** Create unique data per test (random email, UUID) instead of
  wiping the database. If a test needs a private database, give it its own in-memory URL.
- **No sleeps.** Poll with a timeout (Awaitility) or make time injectable (`Clock` bean).
- **No network in unit and slice tests.** AI models, mail, payment links and feeds sit behind a
  port; tests use a fake adapter. A fake is better than a mock when several tests share it.
- **Mock only what you own**, at the port, never deep inside a library. `@MockitoBean` replaces
  the old `@MockBean`.
- **Testcontainers must be visible when skipped.** `@Testcontainers(disabledWithoutDocker = true)`
  lets laptops without Docker run the suite; CI must have Docker so it really runs, and test
  logging should print skipped tests.
- **Pin image versions** (`postgres:17-alpine`), close to production.
- **Assert on the contract**, not on internals: status code, ProblemDetail fields, JSON shape,
  rows written. Do not assert on log text or private fields.

## Recipes

**Security.** Test the three answers for every protected endpoint: no token → 401, wrong role → 403,
right user → 200. Test that user A cannot read user B's data (the most common real bug).

**Validation and errors.** Bad input returns 400 with a ProblemDetail that names the field. A
missing resource returns 404, not 500.

**GraphQL.** Query through the HTTP tester with the same variables the frontend sends; assert on
`data` and on `errors`.

**SSE / streaming.** Collect the events and assert their order and types (start, steps, text,
finish); include the error event path.

**AI features.** Three tests at minimum: the fallback with no key, a fake model returning a good
answer, a fake model returning garbage or an injection attempt (output is parsed, clipped,
validated). Real model calls belong in a separate evaluation run, not in the unit suite.

**Database.** Schema changes are additive; a Testcontainers test applies the real schema file to
the real database version and walks one journey.

**Architecture.** When you add a module or rule, add or extend the ArchUnit test in the same PR.

## Review checklist

- [ ] The test fails without the change (you saw it red once).
- [ ] Smallest kind of test that proves the behaviour.
- [ ] No sleeps, no real network, no order dependence, unique data.
- [ ] Security: 401, 403 and cross-user access covered for new endpoints.
- [ ] The focused test class runs, then the full suite; paste the real result lines.
