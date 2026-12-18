# deepwater-developer: the manual

> **New here? Read [START-HERE.md](START-HERE.md) first.** It is one page in simple words:
> what this is, what you need, how to install it in five checked steps, which command to type
> for what you want, and what to do when something goes wrong. Stuck at any point? Type
> `/deepwater-developer:help` and ask in your own words.

This is for anyone who has to turn a ticket into working code and would like the careful parts
done properly: reading what already exists, writing the plan down, writing the tests, running
them, and telling the truth about the result. The plugin makes Claude Code work that way, in any
repository, whether your tickets live on GitHub, on GitLab, or in a message someone sent you. You
stay the developer. You answer its questions, you read the plan, you decide when the code is good
enough, and you are the one who commits.

It is also a teacher. The plugin talks to you like a patient senior colleague: it explains why
each step exists, asks one question at a time, and checks that you understood. And it comes with
a course, **Become an AI engineer**, that a mentor runs with you inside your own project, from
your first model call to a shipped AI feature and a certificate with evidence. The AI parts work
with any provider: Claude, OpenAI, a model on your own laptop with Ollama, or your company's
gateway.

If you have never used Claude Code, that is fine. This manual assumes nothing. The first read
takes about ten minutes. After that, parts 3 and 4 are the only parts you will come back to.

---

## 1. Before you start: a quick check of your computer

Open a terminal (in IntelliJ, the **Terminal** tab at the bottom of the window), type each
command, and compare what comes back with the middle column.

| Type this | You should see | If not |
| --- | --- | --- |
| `claude --version` | a version number, like `2.1.308 (Claude Code)` | Install Claude Code from <https://claude.com/claude-code>, then type `claude` once and sign in with your Anthropic account |
| `gh auth status` (your code is on GitHub) or `glab auth status` (GitLab) | `Logged in to github.com ...` or `Logged in to gitlab.com ...` | GitHub: install from <https://cli.github.com>, then `gh auth login`. GitLab: install from <https://gitlab.com/gitlab-org/cli>, then `glab auth login`. Follow the prompts; "login with a web browser" is the easy path |
| the build your project uses, for example `java -version` for a Java project | the version your project's README asks for, such as `openjdk version "25...` | Install it (IntelliJ: File → Project Structure → SDKs → + → Download JDK) |

Why these three: Claude Code is what runs the plugin, the GitHub or GitLab CLI is how it reads
the ticket without you copying anything, and the build tool is what it needs to compile and run
the tests on your machine. If the tracker CLI is a nuisance to set up, skip it. You can paste the
ticket text instead of its number, and everything else works the same.

## 2. Installing the plugin

The plugin is a folder. Installing it means telling Claude Code where that folder is, and then
asking it to switch the plugin on. You do this once per computer, and afterwards it works in every
project you open. It takes about two minutes, and the only step people get wrong is the path, so
we let the IDE copy it.

**Step 1. Have the folder on your disk.** Inside the Deepwater repository it is the
`deepwater-developer` folder next to `backend` and `frontend`; if you do not see it in the Project
panel, pull the latest `main` first (Git → Pull). For another project, copy the folder anywhere
you like, for example next to your repositories. It does not need to be inside the project.

**Step 2. Open Claude Code.** In IntelliJ (or any JetBrains IDE), click the **Claude Code** icon
on the right-hand side bar. If it is not there, use View → Tool Windows → Claude Code. If that
entry is missing too, install the IDE plugin: Settings → Plugins → Marketplace, search for
"Claude Code", install, restart. A panel opens with a text box at the bottom. Everything in this
manual is typed into that text box and sent with Enter. If you would rather work in a terminal,
open one in your project folder and type `claude`. You get the same text box, and nothing else
changes.

**Step 3. Copy the folder path.** In the Project panel, right-click the `deepwater-developer`
folder → **Copy Path/Reference...** → **Absolute Path**. The full path is now in your clipboard,
something like `C:\Users\anna\IdeaProjects\deepwater\ai-workspace\deepwater-developer`. (In a terminal: `cd`
into the folder and type `pwd`.) Copying it this way means no typos and no guessing about
slashes.

**Step 4. Tell Claude Code where the folder is.** In the Claude Code text box, type
`/plugin marketplace add ` (with a space after `add`), paste the path, and press Enter:

```text
/plugin marketplace add C:\Users\anna\IdeaProjects\deepwater\ai-workspace\deepwater-developer
```

You should see a confirmation line like `Successfully added marketplace: deepwater`. If you see
"not found" or "does not exist" instead, the path did not come through cleanly. Redo step 3 and
try again. Nothing has been changed on your machine yet.

**Step 5. Switch it on.** Type this and press Enter:

```text
/plugin install deepwater-developer@deepwater
```

Claude Code shows what the plugin contains and asks where to install it. Choose **User**. That
means "for me, in every project on this computer", which is what you want. (Project scope would
record the choice in the repository's shared settings, and that is a team decision, not an
install step.) You should see `Successfully installed plugin: deepwater-developer@deepwater`.

**Step 6. Make sure it worked.** Type `/deepwater-` in the text box and stop there. Claude Code
completes commands as you type, so a small list should appear with six entries:
`/deepwater-developer:help`, `:course`, `:init`, `:feature`, `:spec` and `:dod`. That list is your proof. If it stays
empty, nothing is broken for good: type `/plugin`, look at the **Errors** tab, and see part 7 for
the two usual causes.

### The first time in a project: tell it about the repository

Every repository keeps its own habits: where plans are filed, how tests are run, which tracker
holds the tickets. Instead of guessing, the plugin writes those habits down once, in a small file
in the repository, and reads it every time after.

Open the project, and in the Claude Code text box type:

```text
/deepwater-developer:init
```

**You see:** a short table of what it found, each line with where it found it: the tracker (from
the Git remote), the folder for plans, the folder for architecture decisions, the build tool and
the exact compile and test commands, the pipeline file, and a few notes on the current state of
the code. Anything it could not work out is a question, not a guess.

**You do:** read the table, correct what is wrong in plain words (`plans go in
documentation/specs`), and say `yes`. It writes `docs/delivery/repository-mapping.md`. Open the
file, read it once, and commit it with the project as you normally would. From now on everyone
who uses the plugin in this repository gets the same settings, and you can edit the file by hand
whenever the project changes.

If you skip this step, the commands still work: each one works the same things out on the fly
and tells you so. It is slower and easier to get wrong, which is why the file exists.

The Deepwater repository already has its file at
[`docs/delivery/repository-mapping.md`](../docs/delivery/repository-mapping.md); it is a good
example of what a filled-in one looks like.

## 3. Learning with a mentor: the AI-engineer course

If you are new to AI engineering, or want to get properly good at it, start here. Type:

```text
/deepwater-developer:course
```

**You see:** a short, friendly conversation. The mentor asks your name, what you build today,
what you have already done with AI, which model access you have (an API key, a company gateway,
Ollama on your laptop, or nothing yet; all four work), and how much time you have per week. Then
it proposes a path through the nine modules and asks if that suits you.

**You do:** answer in your own words, agree or change the path. From then on every session
teaches one small step: why it matters, the idea, a lab in your own repository where *you* write
the code, and a few questions to check you really understood. The mentor runs your tests to see
the truth, records what you showed in `~/.deepwater-developer/progress.md`, and ends each session
with what you did, what you learned, and the next step. Next time, type the same command and it
picks up where you stopped.

| # | Module | What you can do afterwards |
| --- | --- | --- |
| 00 | Welcome and setup | Keys in the right place, a problem worth solving |
| 01 | How language models behave | Reason about tokens, context, cost and why answers vary |
| 02 | Call any model from Java | One port, adapters for Claude, OpenAI, Ollama and others, tests without a network (**Level 1**) |
| 03 | Prompts as code and structured output | Versioned prompts, validated JSON, defence against prompt injection |
| 04 | Evaluate before you trust | An eval set, a baseline, decisions by numbers (**Level 2**) |
| 05 | Retrieval with provenance | Grounded answers that cite their sources (optional) |
| 06 | Tools, agents and MCP | Tool loops with limits, human approval, when *not* to build an agent |
| 07 | Production: safety, cost, failure | Timeouts, fallbacks, cost limits, clean logs, a runbook (**Level 3**) |
| 08 | Capstone | One real AI feature shipped with the delivery commands, and your **certificate** |

Other things you can type: `/deepwater-developer:course status` (where am I),
`... module 4` (jump, after a short check), `... check` (a quick review), `... certificate` (when
everything is done). The certificate lists the evidence for every module and your capstone pull
request. It is a personal learning record, not an accredited qualification; its value is the
evidence behind it.

Two promises: the mentor never asks you for an API key in the chat (keys go in environment
variables; if you paste one by accident it will tell you to revoke it), and labs use made-up or
public data only.

## 4. Using it: from a ticket to reviewed code

Here is the honest shape of the work. You give the plugin a ticket. It goes through six steps, A
to F, and at two of them it genuinely needs you: at the start, if the ticket is unclear, and at
the plan, before any code is written. The rest of the time you can watch, or go and get a coffee.

The order matters more than it looks. Understand the problem, look at what already exists, write
the plan down, then code, then proof, then a report. That is the order a careful senior developer
follows, and it is the order that keeps a codebase in one piece as it grows.

### 4.1 Find the ticket number

Open the ticket in your browser. On GitHub the number is in the title, after the `#`:
`Customers can archive an order #42`. On GitLab it is just under the title: `#42`. The number is
`42`. The ticket's web address works too.

### 4.2 Start

In the Claude Code text box, type:

```text
/deepwater-developer:feature 42
```

and press Enter. From here on, each step below tells you what appears on your screen and what, if
anything, is expected from you.

### 4.3 Step A: Claude restates the ticket

**You see:** first the ticket being fetched with the GitHub or GitLab CLI (or a request to paste
the text, if that CLI is not set up). Then a short summary in its own words: the problem, the
expected outcome, who uses it, what is in and out of scope, which interface is needed (GraphQL,
REST...), and a list titled "Open questions" if the ticket left something unclear.

**You do:** if there are open questions, answer them in plain words in the text box, for example
`Yes, orders that are already shipped can still be archived.` If there are none, nothing. Claude
continues on its own.

Why it restates first: most wasted work on a feature comes from building the wrong thing well.
Thirty seconds of reading the summary catches that before any code exists.

### 4.4 Step B: Claude looks at the existing code

**You see:** a list of the files it read (services, contracts, tests, the pipeline) and, for each
part the ticket touches, one word: REUSE, EXTEND, WRAP, REFACTOR, REPLACE or NEW, with the reason.

**You do:** nothing, unless you know the codebase better than it does on this point, which is
common. Then say so, for example `The order status already exists in OrderService.ship, reuse
it.` It will take that on board and adjust.

### 4.5 Step C: Claude writes the plan and waits for you

**You see:** `Plan written to docs/specs/42-archive-order.md` (or wherever your repository files
its plans), followed by a list of open questions, or "No blocking questions. Continue?"

**You do:** this is the one moment to slow down. Everything after it is built on this file. Open
it in your IDE and read it. It has 18 short, numbered sections, and the ones that do not apply
simply say "not applicable". Four are worth your full attention:

- section 2 is the promise: what will be built and, just as important, what will not;
- section 5 holds the business rules and the input/output contract;
- section 6 has the Given/When/Then scenarios, and these become the tests, so a missing scenario
  means a missing test;
- section 16 is where Claude writes down what it is unsure about. Read it precisely because it is
  the part a tool would rather hide.

If you disagree with something, either edit the file directly, or write what you want in the text
box, for example `Section 5: archived orders must still be visible to support staff.` Claude
updates the plan. When you are satisfied, type `continue`. If a question blocks the work, Claude
will not continue until you answer it, and that is on purpose.

### 4.6 Step D: Claude writes the code

**You see:** files appear and change one by one, in the panel and in your IDE's local changes
view. The order is deliberate: domain rule → use case → fake port → tests → the one adapter the
ticket needs (for example a GraphQL mutation or a REST endpoint) → real adapter. Business logic
goes into the use case, never into the resolver or the controller. That one rule is why the same
feature can later be offered over another protocol, or to an AI agent, without being rewritten.

**You do:** nothing. This can take a few minutes, and that is normal.

### 4.7 Step E: Claude runs the tests

**You see:** the actual commands and their actual output, not a summary. The commands are the
ones from your repository's settings file, for example
`./gradlew test --tests ArchiveOrderTest` or `./mvnw test -Dtest=ArchiveOrderTest`, followed by
`BUILD SUCCESSFUL` and the test count, then the whole suite. If something fails, Claude fixes it
and runs again. If a command cannot run on your computer (no JDK, no network), it says so instead
of pretending. A missing JDK is a fact to report, not something to paper over.

**You do:** read the output. "Tests pass" is only worth something when you can see the line that
says so. Green means the scenarios from section 6 pass.

### 4.8 Step F: Claude reports, and hands the work back to you

**You see:** a summary: files changed, test results, the definition-of-done list from section 17
of the plan with each line ticked or not, and anything still open.

**You do:** notice that nothing has been committed. That is deliberate. The plugin can write code,
but putting your name on it is yours to do. Review the diff in your IDE (IntelliJ: Git → Local
Changes, double-click a file to see the change). When you are happy, commit and push as you
always do, or type `commit and push` and Claude does it for you. Then open the merge request or
pull request and paste the plan path (`docs/specs/42-archive-order.md`) into its description, so
the reviewer can read the plan next to the code.

### 4.9 The other commands

Sometimes you want less than the whole journey.

| You want | Type | What happens |
| --- | --- | --- |
| Set up a repository, or refresh its settings after the project changed | `/deepwater-developer:init` | Inspects the repository, shows what it found, writes `docs/delivery/repository-mapping.md` when you confirm |
| Only the plan, no code, to agree on scope first | `/deepwater-developer:spec 42` | Steps A to C. Ends with the open questions and "ready to implement: yes/no" |
| A second opinion on a branch before opening a merge or pull request | `/deepwater-developer:dod 42` | Compares your branch with the plan and the definition of done, runs the tests, lists what to fix. Changes nothing |

No ticket number yet? Write the request in quotes instead:
`/deepwater-developer:feature "accept several correct answers for typed exercises"`. The plan is
then saved as `docs/specs/draft-<name>.md`, and you can turn it into a ticket later.

Want it to run without stopping to ask? Type
`@agent-deepwater-developer:spec-driven-feature implement issue 42`. It works the same way in the
background, stops at the plan only if a question blocks it, and reports at the end. Good for a
small, well-described ticket. For anything with judgement in it, the step-by-step command is the
better choice.

## 4a. Your AI team: five role agents and the workspace board

The plugin also brings five agents, each with a written contract (what it does, what it never does, what it hands
back, which tools it may use): `product-manager`, `ai-architect`, `ml-engineer`, `reliability-engineer` and
`algorithm-developer`. Ask for one by name in Claude Code: *"use the ai-architect agent to review this design"*.

None of them can approve work. When your project's MCP server offers the workspace tools (`workspace_tasks`,
`workspace_propose_task`, `workspace_start_task`, `workspace_submit_evidence`), the agents read your task board,
propose new tasks, start the approved task assigned to their role, and hand it back with the pull request link and
the real test lines. You approve and accept on the board. In the Deepwater repository the board is in the app
(account menu > AI workspace) and `.mcp.json` connects it once `DEEPWATER_TOKEN` is set; the steps are on the
board's "Connect Claude Code" tab.

Why it works this way: the agents do the typing, you keep the decisions. Every approval is bound to the exact
task text, so if a task changes after you approved it, it comes back to you.

## 4b. Engineering and role skills: how Deepwater keeps being built well

These skills are the team's shared habits. Type the command, or just ask in your own words ("grill
me on this plan", "write this test-first", "think like a product manager about Amber") and Claude
loads the right one. The role agents above load them too.

| You want to | Type | What happens |
| --- | --- | --- |
| Have your plan or design challenged before building | `/deepwater-developer:grill-me docs/specs/42-x.md` | One hard question at a time; ends with a grill record: holds, weak, unknown, decided |
| Run a ticket unattended, from spec to draft pull request | `/deepwater-developer:story spec 42`, then `/deepwater-developer:story build 42` | Spec + agent-vs-agent grill posted on the ticket (`spec-ready`); after your OK, plan → validate → test-first build → review → **draft** PR (`pr-ready`). Never merges or deploys. Deepwater's GitHub Action runs the same skill |
| Find what is already known, and write it down in the right place | `/deepwater-developer:discovery-and-docs Amber photos` | Facts vs proposals vs open decisions, with sources; one document per subject |
| Write or review Spring Boot tests (slices, Testcontainers, security, AI fakes) | `/deepwater-developer:spring-boot-testing` | The smallest test that proves the behaviour, and a review checklist |
| Build test-first | `/deepwater-developer:tdd <rule>` | Test list, then red → green → refactor in small steps |
| Agree behaviour in Given/When/Then | `/deepwater-developer:bdd <story>` | Example mapping, scenarios with ids, one test per scenario |
| Make code readable and cheap to change | `/deepwater-developer:clean-code` | Review of the branch: file:line, why it matters, smallest fix |
| Judge YAGNI, KISS, DRY, SOLID | `/deepwater-developer:design-principles` | The trade-off named, not a slogan |
| Pick a design pattern (or none) | `/deepwater-developer:design-patterns <problem>` | Ports and adapters, strategy, decorator, outbox and others, mapped to Spring and React |
| Dockerfiles, images, compose | `/deepwater-developer:docker` | Secure, small, fast images; container debugging table |
| Ask whether Kubernetes is needed | `/deepwater-developer:kubernetes` | Honest "not yet" test and readiness checklist; advisory only, no cluster changes |

**Role skills** make Claude work as one person on the team, and judge every change against the
product it touches, using the app guide (`docs/delivery/app-guide.md` in Deepwater: Echo, Harbor,
Amber, Savour and the platform, each with its user, job, non-negotiables, measures and open decisions):

| Role | Type | Delivers |
| --- | --- | --- |
| Product manager | `/deepwater-developer:role-product-manager` | Product brief, ordered backlog, release plan, kill criteria |
| Business analyst | `/deepwater-developer:role-business-analyst` | Numbered rules, Given/When/Then criteria, data and open questions |
| AI architect | `/deepwater-developer:role-ai-architect` | "Does it need a model?", port design, trust boundaries, evaluation and cost |
| Software architect | `/deepwater-developer:role-software-architect` | Module placement, contracts, non-functional checks, ADR |
| UX / UI designer | `/deepwater-developer:role-ux-designer` | Flows, phone-first screens, family-consistent design, heuristic review |
| QA engineer | `/deepwater-developer:role-qa-engineer` | Risk map, test plan, exploratory charters, ship / do not ship report |

No role approves, merges or deploys. The product owner decides.

## 5. What a session looks like

So you know the rhythm before you start:

```text
you:    /deepwater-developer:feature 42

claude: Step A. Issue #42 "Customers can archive an order". Outcome: an archived order is hidden
        from the customer's list but kept for support. Interface: GraphQL (the web app uses it).
        Open question: can an order that is already shipped be archived?

you:    Yes, shipped orders too.

claude: Step B. Read OrderService.ship(), the order table, schema.graphqls, OrderFlowTest.
        EXTEND OrderService, EXTEND schema.graphqls, NEW ArchiveOrder use case, NEW test.
        Step C. Plan written to docs/specs/42-archive-order.md (16 sections filled,
        MCP and AG-UI not applicable). No blocking questions. Continue?

you:    continue

claude: Step D. Created ArchiveOrder.java, ArchiveOrderTest.java; changed OrderService.java,
        schema.graphqls, OrderGraphQlController.java.
        Step E. ./gradlew test --tests ArchiveOrderTest   BUILD SUCCESSFUL, 3 tests
                ./gradlew test                            BUILD SUCCESSFUL, 31 tests
        Step F. Definition of done: 11 of 13 lines met. Not met: README update, pull request
        link. Nothing committed; review your local changes.
```

The ticket, file names and numbers above are made up to show the shape. Yours will differ.

## 6. What the plugin will never do

These are promises written into the plugin's own instructions, and they are the reason you can
let it work without watching every line.

- **Commit, push, open a merge or pull request, or merge.** Git stays yours, so nothing reaches
  the team without a person having looked at it.
- **Invent requirements.** Anything unclear becomes a question in the plan rather than a guess in
  the code. The same goes for the ticket itself: it fetches it or asks you for it, never guesses.
- **Put business logic into GraphQL resolvers, REST controllers, MCP tools or UI code.** Rules
  live in one place, so they are tested once and changed once.
- **Add a framework, a service, a message bus, CQRS or an AI call that the ticket does not need
  now.** Every extra moving part is something the next person has to understand.
- **Claim a test passed without showing the output.** You see the evidence, not a summary of it.
- **Write secrets, tokens, personal data or production data into code, tests or docs.** Not even
  as an example.

## 7. When something goes wrong

Almost everything here comes down to one of two things: the path was wrong at install time, or a
tool is missing on your machine. Neither one damages anything.

| What you see | What to do |
| --- | --- |
| Typing `/deepwater-` shows nothing | Type `/plugin`. On the **Installed** tab, `deepwater-developer` should be there and enabled. If it is on the **Errors** tab, read the message; nearly always the path in step 4 was wrong, so redo steps 3 to 5 |
| `gh: command not found`, `glab: command not found`, or `not logged in` at step A | Install the CLI for your tracker and log in from the Terminal tab (`gh auth login` or `glab auth login`), or paste the ticket text: `/deepwater-developer:feature "<paste the ticket title and text>"` |
| "No repository mapping found, deriving it" at every run | Run `/deepwater-developer:init` once and commit the file it writes |
| Step E says a command could not run | The build tool is missing or not on the path. Install it, or run the test command yourself in the Terminal tab and paste the result into the text box |
| The plan file landed in the wrong folder, or the wrong test command ran | Open `docs/delivery/repository-mapping.md` in your repository and fix that line; the plugin follows the file |
| Someone updated the plugin and you still get the old behaviour | Type `/plugin marketplace update deepwater`, then `/plugin install deepwater-developer@deepwater` again, or restart the IDE |
| You want it gone | `/plugin uninstall deepwater-developer@deepwater` |

If your problem is not in this table, say what you see in the Claude Code text box. It usually
knows what went wrong with its own plugin.

## 8. Using it with other AI assistants and AI providers

**Other coding assistants.** The course, the mentor and the delivery method are plain Markdown in
the open Agent Skills format, so they also work in assistants such as OpenAI Codex, OpenCode and
Cursor. [`AGENTS.md`](AGENTS.md) explains how to load them there; the short version is "copy the
`skills/` folders into the assistant's skills folder, or tell it to read `AGENTS.md`".

**AI providers in your own code.** When your application needs a model, the plugin designs it so
you are not tied to one vendor: your code talks to one small interface, and adapters for Claude,
OpenAI, any OpenAI-compatible service (Ollama, OpenRouter, Groq, Mistral, Gemini, company
gateways) and a fake for tests sit behind it. Switching provider is a configuration change. Ask
for it in plain words ("add a model call to this project, provider-independent") or see
[`skills/ai-provider-integration/`](skills/ai-provider-integration/SKILL.md), which includes a
compiled and tested Java reference.

## 9. For maintainers: what is inside the folder

```text
deepwater-developer/
├── README.md                     this manual
├── START-HERE.md                 the one-page beginner guide
├── .claude-plugin/               plugin manifest, marketplace manifest, icon
├── AGENTS.md                     how other assistants (Codex, OpenCode, Cursor) use these skills
├── agents/spec-driven-feature.md the background agent
└── skills/                       the method; no project, tracker or build tool is hardcoded
    ├── course/                   /deepwater-developer:course, progress and certificate templates
    │   └── courses/ai-engineer/  the course: README (syllabus) + modules 00 to 08
    ├── mentor/                   how the plugin talks: the mentor voice, loaded by every command
    ├── help/                     /deepwater-developer:help, plain-language answers and next steps
    ├── ai-provider-integration/  provider-independent AI: design, provider table, Java reference
    ├── init/  feature/  spec/  dod/   the four delivery commands
    ├── story/                     unattended spec → grill → draft PR (also run by CI)
    ├── grill-me/ discovery-and-docs/ spring-boot-testing/ tdd/ bdd/ clean-code/
    │   design-principles/ design-patterns/ docker/ kubernetes/   engineering skills
    ├── role-*/                   six role skills (PM, BA, AI architect, architect, UX, QA)
    └── spec-driven-delivery/     the method itself + references:
        └── references/           architecture-overview.md, feature-plan-template.md,
                                  repository-mapping-template.md (with the discovery rules),
                                  adr-template.md, definition-of-done.md
```

Everything that is specific to one repository lives in that repository, in
`docs/delivery/repository-mapping.md`, written by `/deepwater-developer:init` from the template
and its discovery rules. That is the file to edit when a project moves its plans, changes its
build, or switches tracker. To change how the method or the course works, edit the files under `skills/`; a new course is a
new folder under `skills/course/courses/` with a README and module files. Afterwards
run `claude plugin validate ./ai-workspace/deepwater-developer` in the Terminal tab.

If something in this manual was unclear to you, that is a bug in the manual. It is a Markdown file
like any other: fix it, or open a ticket and say which sentence lost you.
