---
name: design-principles
description: Apply YAGNI, KISS, DRY, SOLID, separation of concerns, composition over inheritance and the "rule of three" with judgment - including when breaking a principle is right - so the design stays as simple as today's requirements allow. Use when the user mentions YAGNI, DRY, KISS, SOLID, over-engineering, "is this too complex", "should I abstract this", or when reviewing a design or pull request.
argument-hint: "<design, class or decision to judge>"
skills:
  - mentor
---

# Design principles

Subject: $ARGUMENTS

Principles are tools for one goal: **code that is cheap to change for the changes that actually
come**. Each principle below has a failure mode on both sides. Name the trade-off; do not quote
the principle as a rule.

## The core three

**YAGNI: You Aren't Gonna Need It.** Build for the requirement you have, not the one you imagine.
- Smells: interfaces with one implementation "for later", config options nobody sets, generic
  frameworks for one use, Kafka/microservices/K8s "for scale" with one small team and low load.
- Exceptions: things that are expensive to retrofit and cheap now: security, data privacy and
  deletion, additive schema, idempotency keys for payments, a port in front of an AI vendor.
- Test: "Which ticket or measured need does this serve?" No answer → remove it.

**KISS: Keep It Simple.** The simplest design that meets the requirement and that a newcomer
understands. Prefer boring tech already in the stack. A plain SQL query beats a clever ORM trick; an
`if` beats a rule engine until there are many rules.

**DRY: Don't Repeat Yourself, about knowledge.** One business rule, one place. DRY is about
*knowledge*, not text: two snippets that look alike but change for different reasons are not
duplication. Use the **rule of three**: copy once, abstract on the third occurrence. A wrong
abstraction costs more than duplication.

## SOLID, briefly, in Spring terms

| Principle | In practice | Over-applied looks like |
| --- | --- | --- |
| Single responsibility | One reason to change per class; split services by use case | 40 one-method classes for one feature |
| Open/closed | Add a new provider/strategy as a new class, not a new `if` everywhere | Plugin systems with one plugin |
| Liskov | A subtype or adapter honours the port's contract (errors, nulls, timing) | (rarely over-applied) |
| Interface segregation | Small ports (`WritingAssessor`) instead of one giant gateway | An interface per method |
| Dependency inversion | Domain depends on ports; adapters depend on the domain | Interfaces for every class, even pure value types |

## Also

- **Separation of concerns / layers**: web, rules, data access, integrations in different places.
- **Composition over inheritance**: inject collaborators; inherit only for true "is-a" with shared contract.
- **Least astonishment**: a method does what its name says, no surprises.
- **Make illegal states unrepresentable**: records, enums, sealed types, validation at creation.
- **Fail fast**, **explicit over implicit**, **boring over clever**.

## How to use this skill

For a design or PR, list each place where a principle is at stake as:
*principle → what you see → cost now vs cost later → recommendation*. When two principles pull
in opposite directions (DRY vs KISS, YAGNI vs a known upcoming need), say so and let the person
choose with the evidence. Record significant choices in an ADR.
