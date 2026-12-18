---
name: bdd
description: Behaviour-driven development - agree on behaviour with examples in Given/When/Then before building, in the language of the users and the product owner, and turn those examples into acceptance tests. Use when the user says "BDD", "Given When Then", "acceptance criteria", "scenarios", "example mapping", or when a spec needs testable acceptance criteria that a non-developer can read.
argument-hint: "<feature, story or ticket>"
skills:
  - mentor
---

# Behaviour-driven development

Feature: $ARGUMENTS

BDD is a conversation first and a test format second. Product owner, developer and tester agree on
*concrete examples* of behaviour before code, in words a user would recognise. The examples become
acceptance criteria in the spec and acceptance tests in the code.

## 1. Example mapping (15 minutes, before the spec is final)

Work through the story with the person, one card type at a time:

- **Story**: as a <who>, I want <what>, so that <why>. One line.
- **Rules**: the business rules the story implies ("only adults", "a match needs a shared intent").
- **Examples**: for each rule, 1-3 concrete examples, including the edge and the "no" case.
- **Questions**: anything nobody can answer now. These go to the product owner, not into code.

Too many rules → split the story. Too many questions → it is not ready to build.

## 2. Write scenarios

```gherkin
Scenario: A suggestion explains why
  Given Ana and Ben both chose "New friends"
  And both live in "Aarhus"
  When Ana opens her suggestions
  Then she sees Ben
  And the reason says "You both want new friends" and "Same area: Aarhus"
```

Rules for good scenarios:

- **Declarative, not clicks.** "When Ana opens her suggestions", not "When she clicks the third
  button". UI steps change; behaviour does not.
- **Domain words only.** Use the product's own vocabulary (keep a small glossary in the spec).
- **One behaviour per scenario**, 3-7 steps. Concrete values, not "some user".
- **Cover the unhappy path**: refused, empty, too many, not allowed, offline, model unavailable.
- Each scenario gets an id (`AC-<PRODUCT>-<n>`) so tests, spec and PR can point at it.

## 3. Automate

Cucumber is optional; the format is what matters. In a JUnit project, the cheapest route is one
test per scenario, named after it, with the Given/When/Then visible as comments or helper methods:

```java
@Test // AC-AMBER-2: a suggestion explains why
void suggestionExplainsSharedIntentAndArea() {
    var ana = member("Ana").intent(FRIENDS).area("Aarhus");   // Given
    var ben = member("Ben").intent(FRIENDS).area("Aarhus");
    var suggestions = amber.suggestionsFor(ana);               // When
    assertThat(suggestions).singleElement()                    // Then
        .satisfies(s -> assertThat(s.reasons()).contains("You both want new friends", "Same area: Aarhus"));
}
```

Run scenarios at the lowest level that still proves them (domain rule → plain test; journey
across security and database → full-context test). Add Cucumber only when non-developers will
edit the feature files themselves.

## 4. Done means

Every scenario in the spec has a passing test that names its id, and the PR lists them. A scenario
without a test is marked *not automated*, with the reason.
