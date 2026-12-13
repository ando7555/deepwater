---
name: discovery-and-docs
description: Discover before building and keep documentation as the single source of truth - find what the repository, its docs and its users already say about a problem, separate facts from proposals, then write or update the one right document (product README, spec, ADR, status, guide) instead of a new scattered note. Use when the user says "discovery", "what do we already know about", "document this", "update the docs", "where should this be written", or before starting a feature in an area you have not read.
argument-hint: "<topic, product, feature or question>"
skills:
  - mentor
---

# Discovery and documentation

Two halves of one habit: **read before you build**, and **write it down once, in the right place**.
Most wasted work in a young product comes from re-deciding things that were already decided, or
building on a guess that one file would have corrected.

Topic: $ARGUMENTS

## Part 1: discovery

Work through these in order and keep notes as a table *finding | source | status*.

1. **Map the docs.** Root `README.md`, `AGENTS.md`/`CLAUDE.md`, `ARCHITECTURE.md`, `STATUS.md`, the
   docs index (`docs/README.md` when present), `docs/delivery/repository-mapping.md` and the app
   guide it names. Read the parts about the topic, not everything.
2. **Product truth.** The product's own README under `docs/product/` (or the equivalent): what is
   *confirmed by the owner*, what is a *proposal*, what is an *open decision*.
3. **Code truth.** Search the code (`grep` for the domain words), the tests that describe the
   behaviour, the schema, the contracts. Tests are the most honest documentation: read them.
4. **History.** `git log --oneline -- <paths>`, the pull requests and issues that touched the area,
   ADRs that decided it.
5. **Users and market.** Research notes in the repository; ask the person for user evidence. Do not
   invent interviews, numbers or competitor facts. Web facts get a link and a date.
6. **Report** in this shape, short:

| Status | Meaning |
| --- | --- |
| Verified | Seen in code, a test run, a deploy or the owner's own words, with the source |
| Proposal | Written somewhere, never confirmed by the owner |
| Open decision | Needs the owner; say who decides and what the options are |
| Unknown | Nobody has looked; say how to find out |
| Conflict | Two sources disagree; quote both |

End with the one question whose answer would change the plan most.

## Part 2: documentation

**One fact, one home.** Before writing, find the document that already owns the subject and
update it. Create a new file only when no home exists, and then link it from the docs index.

| What you learned | Where it belongs |
| --- | --- |
| What a product is for, scope, owner decisions | `docs/product/<product>/README.md` |
| How one feature will be built (problem, acceptance, design, tests) | the spec folder from the mapping, e.g. `docs/specs/<issue>-<name>.md` |
| A decision with alternatives and consequences | an ADR in the ADR folder (`adr-template.md` in `spec-driven-delivery/references/`) |
| Module map, layers, request flow | `ARCHITECTURE.md` |
| How to run, test, configure, deploy | `docs/DEVELOPING.md` or the operations folder |
| What is live and what waits on the owner | `STATUS.md`, dated |
| Rules for AI agents | `AGENTS.md` (keep it short; link out) |

Writing rules:

- Lead with the answer. A reader skims the first three lines.
- Mark status on every claim that is not obvious: *verified (date, how)*, *proposal*, *open*.
- Plain words, short sentences, tables over paragraphs, a diagram (Mermaid) when flow matters.
- Explain *why* next to *what*. A rule without a reason gets broken.
- Delete or move what is wrong. An outdated document is worse than none; move history to an
  archive folder instead of leaving it next to the truth.
- Code examples must compile or be marked as sketches. Commands must be ones you ran.
- When products, navigation or modules change, update every index that lists them (README,
  ARCHITECTURE, DEVELOPING) in the same pull request.
