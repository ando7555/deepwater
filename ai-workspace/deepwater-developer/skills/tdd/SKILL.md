---
name: tdd
description: Build code test-first - red, green, refactor in very small steps, with the test list written before the code, so every line exists because a test needed it. Use when the user says "TDD", "test first", "red green refactor", when implementing a rule, calculation, parser or bug fix, or when coaching someone to write tests before code.
argument-hint: "<behaviour, rule or bug to build test-first>"
skills:
  - mentor
---

# Test-driven development

Behaviour: $ARGUMENTS

TDD is a design technique that leaves tests behind. Writing the test first forces you to decide
the API from the caller's side, keeps steps small enough to never be lost, and makes "done" a fact.

## The loop

1. **Test list.** Before any code, write the list of behaviours as test names, simplest first,
   edge cases and errors last. Show it to the person. It is the plan; add to it as you learn.
2. **Red.** Pick one item. Write one failing test. Run it and *see it fail for the right reason*
   (an assertion, not a compile error you did not expect). A test you never saw red proves nothing.
3. **Green.** Write the least code that passes. Hard-coding is allowed; the next test will force
   the general version ("triangulation").
4. **Refactor.** With all tests green, remove duplication and improve names in test and
   production code. Run the tests after each change. No new behaviour in this step.
5. Cross the item off, pick the next. Commit at green when it is a meaningful step.

Steps should take minutes. If you are red for more than about ten minutes, the step was too big:
revert to green and take a smaller one.

## Good practice

- Test **behaviour through the public API**, not private methods. If you want to test a private
  method, it is probably a missing class.
- One concept per test. Arrange / act / assert. Name: what happens under which condition.
- Start with the **domain rule** in plain Java (no Spring); add the controller and database after
  the rule is solid. This gives the fastest loop.
- **Bug fix = test first.** Reproduce the bug as a failing test, then fix. The test stays forever.
- Fakes for ports (model, clock, mail) so tests are deterministic. Inject `Clock` instead of
  calling `now()`.
- Keep the test list visible; unfinished items become TODOs in the spec, not silent gaps.

## When not to insist on strict TDD

Spikes and UI layout experiments: explore without tests, then throw the spike away and rebuild
test-first, or add characterization tests before keeping it. Existing code with no tests: first
write **characterization tests** that pin today's behaviour, then change it.

## Coaching the person

Let them type the test. Ask "what is the simplest next test?" and "what would make this fail?".
Point out when production code got ahead of the tests. Show the red and green output each cycle.
