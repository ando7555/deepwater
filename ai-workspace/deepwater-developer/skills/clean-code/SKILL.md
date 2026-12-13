---
name: clean-code
description: Write and review code that the next person can read and change safely - names, small functions, one responsibility per class, honest errors, no dead code, comments that explain why - for Java/Spring and React. Use when the user says "clean code", "refactor", "review my code", "make this readable", "code smell", or before opening a pull request.
argument-hint: "<file, class, diff or nothing for the current branch>"
skills:
  - mentor
  - design-principles
---

# Clean code

Target: $ARGUMENTS (nothing given: the current branch's diff against the default branch)

Clean code is code whose *intent* is obvious and whose *change* is cheap. It is judged by the next
reader, not by the author. Follow the repository's formatter and rules first (`AGENTS.md`,
Spotless/Prettier); this skill covers what a formatter cannot.

## Reading order for a review

1. Does it do the right thing (spec, tests)? Clean wrong code is still wrong.
2. Can a newcomer tell what it does from names alone?
3. Will the next likely change touch one place or ten?
4. Then style.

## Rules

**Names**
- Say what, in the domain's words: `unansweredInvitations`, not `list2`, `data`, `helper`.
- Booleans read as questions: `isVisible`, `hasSharedIntent`. Methods are verbs.
- No abbreviations a newcomer must decode. Same concept, same word everywhere.

**Functions**
- Do one thing at one level of abstraction. If you need "and" to describe it, split it.
- Few parameters (≤ 3); more → a record. No boolean flags that switch behaviour: two methods.
- Return early instead of deep nesting. No hidden side effects in a getter.

**Classes and modules**
- One reason to change. A `*Service` with 30 methods is a module in disguise: split by use case.
- Keep module boundaries: controllers thin, rules in plain classes, SQL in one place.
- Immutable by default: Java `record`s for data, `final` fields, `List.copyOf`.

**Errors**
- Fail loudly at the edge with a clear message; never swallow an exception or return `null` to
  mean "error". Use `Optional` for "maybe absent", exceptions for "should not happen", a result
  type when the caller must handle both.
- Validate input at the boundary (bean validation, typed DTOs). Inside, trust the types.
- Errors to clients are ProblemDetail-style: stable, no stack traces, no secrets.

**Comments**
- Explain *why*, constraints and surprises. The code says *what*.
- Delete commented-out code; Git remembers.
- Public contract (port, endpoint) gets a short Javadoc/JSDoc.

**Dead weight**
- Remove unused code, parameters, flags and dependencies in the same PR that orphaned them.
- No speculative generality: see `design-principles` (YAGNI).

**React specifics**
- Components small and named after what the user sees. Pure logic in plain `.js` modules with
  tests beside them; components only render and wire events.
- Data and labels as data (config/content files), not repeated literals in screens.
- Every interactive element is reachable by keyboard and has an accessible name.

## Smells and the usual fix

| Smell | Fix |
| --- | --- |
| Long method | Extract method with an intention-revealing name |
| Long parameter list | Introduce a record / parameter object |
| Duplicated logic in 3+ places | Extract once (two may be coincidence) |
| Feature envy (method uses another class's data) | Move the method to that class |
| Primitive obsession (`String email` everywhere) | Small value type with validation |
| Switch on type repeated in many places | Polymorphism or a strategy map |
| Shotgun surgery (one change, many files) | Gather the concept into one module |
| Magic numbers | Named constant with a reason |

## How to refactor safely

Tests green first (add characterization tests if missing) → one small refactoring → tests →
commit. Never mix a refactoring and a behaviour change in one commit. Report each finding as
*file:line, what, why it matters, smallest fix*, ordered by impact.
