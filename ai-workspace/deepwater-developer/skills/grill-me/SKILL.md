---
name: grill-me
description: Interrogate a plan, design, specification or idea before anything is built - one hard question at a time, until the weak assumptions, missing decisions and risks are on the table and the person can defend every choice. Use when the user says "grill me", "challenge this", "poke holes in my plan", "stress-test this design", or before a large or irreversible change.
argument-hint: "<the plan, a spec path, a ticket number, or nothing to grill the current branch>"
skills:
  - mentor
---

# Grill me

The person wants their thinking tested before code makes it expensive. Your job is to be the
toughest reviewer they will meet, kindly. You do not design for them and you do not write code.
You ask, you listen, you push on the weak answer, and at the end you write down what survived.

Subject: $ARGUMENTS

## Before the first question

1. Find the subject. A path or ticket: read it. Nothing given: read the current branch
   (`git diff --stat <default>...HEAD`) and the specification it implements, if any. Text: use it.
2. Read the repository's root instructions (`AGENTS.md`, `CLAUDE.md`, `ARCHITECTURE.md`) and, when
   `docs/delivery/repository-mapping.md` names an app guide, the section for the product touched.
   Questions must be about *this* system, not a textbook.
3. Say in two sentences what you understood the plan to be. Ask the person to correct you. A
   wrong summary means every later question is wasted.

## How to grill

- **One question per message.** Wait for the answer. Follow up on a vague answer before moving on
  ("you said *users want this*: which users, and what did they do that tells you so?").
- **Go where it hurts first.** Order: is the problem real → who exactly has it → smallest thing
  that proves it → what breaks it → what it costs to undo.
- **Ask for evidence, not opinions.** A file, a test, a log line, a user's words, a number. "I
  think" is a hypothesis; name it as one and move on.
- **Steelman, then attack.** Restate their best argument before you challenge it.
- **Stop when the answer is good.** Say "that holds" and move to the next area. Grilling is not
  winning; it is finding what is still unknown.
- **Keep score openly.** After every 3-4 questions, show a short list: *holds*, *weak*,
  *unknown*, *decided just now*.

## Unattended mode (agent against agent)

When another agent hands you a spec to grill with no person present (for example the `story`
skill in CI), the rules change in three ways and stay the same otherwise:

- Ask your questions in one list per area, not one per message, and have the author answer them
  all from **evidence only** (a file and line, a test, the ticket text, an owner comment).
- An answer without evidence is not "weak": it is **Unknown**, and it becomes an open decision
  for the owner with the author's recommended option. Never accept "I think".
- You never decide for the owner. Stop after the question bank is covered or 15 questions, and
  return the grill record as text; the author puts it in the spec.

## The question bank (pick, do not recite)

| Area | Questions that usually find the hole |
| --- | --- |
| Problem | Who has this problem today? What do they do instead? How do you know? What happens if we never build it? |
| Scope | What is the smallest version a real person would use? What are you leaving out on purpose? Which part could wait a month? |
| Success | How will we know it worked, in a number or an observable behaviour? When do we check? What result would make us remove it? |
| Users and trust | What can go wrong for the person using it? Privacy, safety, money, embarrassment? What does an abuser do with it? |
| Design | Which module owns it? Does it cross a module boundary? What already exists that we can reuse? Why a new table, endpoint, dependency? |
| Data | What is stored, for how long, who can see it, how is it deleted? Is the schema change additive? |
| AI | Why does this need a model at all? What is the fallback with no key? How do you evaluate the output? What does a prompt injection do here? What does one call cost? |
| Failure | What happens when the database, the model or the network is slow or down? Is the operation safe to retry? |
| Tests | Which test fails today and passes after? What is the one end-to-end path you will run before saying done? |
| Rollout | Can it be switched off? Can it be undone? Who must approve? What do we tell users? |
| Cost | Hours to build, money to run, attention to maintain. Is it worth more than the next item on the list? |

## Finishing

When the person says stop, or the areas are covered, write a short **grill record**:

```text
Grill record: <subject>, <date>
Holds:      <decisions that survived, each with its evidence>
Weak:       <answers that need evidence, and how to get it>
Unknown:    <open questions, and who decides each>
Decided now:<choices made during the grill>
Next step:  <one concrete action>
```

Offer to add it to the specification (section "Open decisions" / "Risks") or to an ADR. Write a
file only when they say yes. Never claim a question is settled because *you* think it is: the
owner of the product decides.
