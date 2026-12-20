# Harbor — your CV becomes a talent profile, matched to jobs in any country

Status: MVP built on branch `claude/project-thread-6sijou` (2026-11-01). Requested by the product owner.
Not deployed. Design choices are untested with real job seekers.

## Why the name

Deepwater is the parent brand; a harbor is where you land when you move to a new country.
The product's hardest question is exactly that one: *can I work there, and will they sponsor me?*

## Problem

A person moving abroad (for example to Denmark, Sweden, Norway or Switzerland) must read every posting
to learn (1) whether it fits their skills and (2) whether they could legally take it. Job boards rarely
answer the second question for them.

## What the MVP does (verified by tests and screenshots)

| Step | What happens | Where |
| --- | --- | --- |
| Upload CV | PDF (PDFBox) or text, max 5 MB, or paste text. Fixed rules (no AI) read headline, summary, years, ~80 known skills and language names. | `CvExtractor`, `SkillCatalog` |
| Talent profile | The person checks and corrects the draft, and adds citizenship *group* (EU/EEA, Swiss, other, prefer not to say), target countries and remote preference. | `TalentProfileService` |
| Matched jobs | Each posting is scored 0–100 with reasons: up to 60 for skills, 25 for title vs headline, 15 for a target country or acceptable remote. Visa never changes the score. | `JobMatcher`, `JobSearchService` |
| Visa filters | Each posting carries what its own text says about sponsorship (offered / refused / not mentioned) and what the person needs (no permit / permit / check). Filters: open to me, sponsorship offered, no permit needed, hide refusals. | `VisaSignals`, `WorkPermitRules` |
| Permit guide | Short summary and official site for DK (SIRI), SE (Migrationsverket), NO (UDI), CH (SEM). Not legal advice. | `WorkPermitRules.GUIDES` |
| Apply | Opens the original posting; Harbor never sends anything to employers. The person tracks status (saved, applied, interview, offer, rejected, withdrawn) and a note. | `ApplicationService` |
| Privacy | CV text, profile and applications are private, can be deleted (CV separately), and are deleted with the Deepwater account. | `PlatformService.deleteAccount` |

## CV check: styling and formatting (owner ask 2026-11-03)

Every uploaded or pasted CV is checked with fixed rules (no AI) and gets a 0–100 score plus one line per check:
PASS, WARN (worth improving) or FAIL (likely to hurt the application). The score counts PASS as 1, WARN as ½, FAIL as 0.
The result is stored with the profile (`harbor_profiles.cv_check`), returned as `cvCheck` on `GET /api/v1/harbor/profile`,
and deleted together with the CV file.

| Check | Rule |
|---|---|
| Text can be read (PDF) | PDFBox extracted text; a scanned image fails earlier with a clear message |
| Length in pages (PDF) | ≤2 pass, 3 warn, more fail |
| Amount of content | <150 words fail, <250 warn, >1300 warn |
| Email / phone / profile link | email missing fails; phone and link missing warn |
| Standard sections | short heading lines for Experience, Education, Skills; one missing warns, two or more fail |
| Role headline | a role line near the top |
| Dated roles | date ranges such as "2019 – present" |
| Bullet points | at least 4 bullet lines (•, Word's Symbol bullets, dashes…) |
| Short blocks of text | no run of prose over 70 words |
| Measurable results | at least 2 numbers such as %, money, "200k customers" |
| Concise wording | "I/me/my" no more than max(5, words/100) times |
| Fonts (PDF) | ≤2 families pass, 3 warn, ≥4 fail (subset prefixes and Bold/Italic variants are merged) |
| Text size (PDF) | smallest size used for ≥200 characters is at least 9.5 pt |

These are common recruiter and applicant-tracking guidelines, not a measured predictor of interviews; the card says so.
Thresholds are proposals the owner can change.

## Where job data comes from

* **Employers' own job boards (on by default, owner ask 2026-11-18):** `backend/src/main/resources/harbor/companies.json`
  lists the employers Harbor follows. Each one names the public job board behind its careers site: Greenhouse, Lever,
  Ashby, SmartRecruiters or Workday. These publish the jobs a company lists on its own careers page as JSON, without a key,
  and every posting links back to the employer's own page to apply. `CompanyJobSource` keeps roles in DK, SE, NO, FI, IS,
  DE, CH, AT and NL only, at most 60 per employer (30 for Workday/SmartRecruiters, which need one request per posting),
  refreshes a minute after start and every six hours, and drops postings a board no longer lists (unless someone tracks them).
  Turn off with `HARBOR_COMPANY_JOBS_ENABLED=false`. Verified 2026-11-18 from the cloud environment: 912 real postings from
  30 employers. Employers with **no public feed** (Arla Foods, Danske Bank, Netcompany, Deloitte, Uber, QuantumBlack) are
  listed with their logo and a careers-page link, and no postings; their careers-page links for Danske Bank, Netcompany and
  Deloitte were not opened from here and should be checked.
  * **Logos:** `GET /api/v1/harbor/companies/{id}/logo` (public, only ids in companies.json) serves the icon each company
    publishes for its own site, fetched once through Google's site-icon service and cached in memory. Browsers load it
    from Deepwater, never from Google. No logo is redrawn; when there is none the screen shows the initials.
  * **Hiring process:** `HiringProcess.read` lists the steps only when the posting itself describes them (a heading such
    as "Our interview process" followed by steps, an arrow chain "Recruiter Screen → Hiring Manager → Live Coding", or a
    sentence "The recruitment process will include ..."). It counts interviews and calls separately from tasks and offers.
    Nothing is guessed: on 2026-11-18 only 17 of 912 postings described their steps (Pleo, Too Good To Go, Wolt, Lovable,
    Mentimeter, trivago); every other posting says the employer has not published it.
* **Sample postings (shown only while there are no real ones):** 18 postings in `backend/src/main/resources/harbor/sample-jobs.json`, written for the demo.
  The companies are invented and labelled "(sample)"; there is no employer behind them.
* **Arbeitnow (off by default):** the public, key-free Arbeitnow job board API (mostly Germany/EU).
  Turn on with `HARBOR_ARBEITNOW_ENABLED=true`. Refreshes at most every 10 minutes, 3 pages.
  The parser is unit-tested against the documented response shape, but it has **not** been run against the live API:
  the cloud build environment blocks that host. Public sources disagree on whether the API's `visa_sponsorship`
  filter works, so Harbor reads sponsorship from each posting's text and only trusts a per-posting field if present.

"Any country" is the goal, not the current reach. Candidate sources to add next (not built):
Adzuna API (many countries, free key), JobTech JobSearch (Sweden's public employment service, open),
NAV (Norway, public token), EURES (no open API found yet). Scraping LinkedIn/Indeed/Jobindex is ruled out (terms of use).

## API (REST, needs a Deepwater session)

`GET/PUT /api/v1/harbor/profile`, `POST /api/v1/harbor/cv` (multipart `file`), `POST /api/v1/harbor/cv/text`,
`DELETE /api/v1/harbor/cv`, `GET /api/v1/harbor/jobs?q&country&remote&visa&minScore&source&max`,
`GET /api/v1/harbor/sources`, `POST /api/v1/harbor/jobs/refresh`, `GET /api/v1/harbor/companies`,
`GET /api/v1/harbor/companies/{id}/logo` (public), `company` filter on `/jobs`,
`GET /api/v1/harbor/applications`, `PUT|DELETE /api/v1/harbor/applications/{jobId}`.

## Decisions taken in this MVP (proposals until the owner confirms)

1. Separate product in the same modular monolith and the same Deepwater account; a product switch (Echo / Harbor) in the header.
2. Rule-based CV reading and matching first, so results are explainable and testable; an AI provider can later improve extraction behind the planned provider port, with these rules as the non-AI fallback and baseline.
3. Store only a citizenship group, never a nationality.
4. "Apply" = deep link + private tracker. No automatic applications.

## Open questions for the owner

* Which job sources to license or connect first, and in which countries.
* Should Harbor have its own sign-in page and landing, or stay inside the shared app?
* AI-drafted cover letters / CV tailoring: wanted, and with which provider?
* Business model (job seekers, employers, or relocation partners).

## Move to Denmark: the move planner (owner ask 2026-12-02)

The owner plans his own move to Denmark and said Harbor exists for exactly that. Harbor now opens on a **Move to Denmark**
tab: a personal, step-by-step checklist next to the job search.

| Part | What it does | Where |
| --- | --- | --- |
| Guide | 13 steps in 3 phases (before you move, first weeks, settle in), each with why, how and the official page it came from. Data, not code. | `backend/src/main/resources/harbor/move-denmark.json`, `MoveGuide` |
| Route | EU (EU/EEA and Swiss citizens) or NON_EU (needs a work permit). Taken from the citizenship group on the talent profile, or picked on the tab. Unknown → the tab asks. | `MovePlanService.trackFor` |
| Order | Each step lists the steps it needs first (`after`). A step is READY, WAITING (named blockers), DONE or SKIPPED; the first READY step is shown as "Do this next". | `MovePlanService.plan` |
| Personal | Status (to do, working on it, done, not needed), a note per step, a target move date with a day count and how many "before you move" steps are open. | tables `harbor_move_plans`, `harbor_move_steps` |
| Links | A job tracked as Offer suggests ticking "Get a job offer" (never ticks it). Buttons open matched jobs and the Danish course in Echo. | `HarborMove.jsx` |
| Privacy | Only the person sees the plan; it is exported with the account and deleted with it. | `AccountService`, `PlatformService.deleteAccount` |

API: `GET /api/v1/harbor/move`, `PUT /api/v1/harbor/move` `{track, moveDate}`, `PUT /api/v1/harbor/move/steps/{stepId}` `{status, note}`.

**Sources and limits.** Facts come from nyidanmark.dk (SIRI), skat.dk, lifeindenmark.borger.dk and International House
Copenhagen, checked on 2026-12-02 through web search: the cloud environment blocks those sites, so the pages were not
opened directly and should be re-read once those hosts are allowed. Amounts shown (Pay Limit DKK 552,000 and
Supplementary DKK 446,000 for 2026, fee DKK 6,810) change every year. Not included because they could not be verified:
NemKonto, Digital Post, a-kasse, an EU-track bank step, exact deadlines for address registration. Only Denmark for now;
Sweden, Norway and Switzerland would be new guide files.

## Career move and "Why this score" (workspace task e795b2b8, 2026-12-18)

Two news-driven asks, added to PR #145 at the owner's request:
career-pivot skill translation ([source](https://isellsoap.net/articles/ai-made-me-quit-my-developer-career/)) and
explainable matching with AI transparency ([InfoQ](https://www.infoq.com/news/2026/12/ethics-regulation-AI-software/),
[HN](https://news.ycombinator.com/item?id=50890747)).

- **Career move** (filter "Career move", `GET /jobs?pivot=PRODUCT|ARCHITECTURE|ENGINEERING`): only roles of that
  move are shown (titles in `backend/src/main/resources/harbor/career-pivot.json`), the title points go to the move's
  titles, "missing" lists the move's skills the posting asks for, and a panel shows what each developer skill shows
  for the move ("Kafka → has designed event flows between services"). Rules only. "Hands-on engineering" is our
  reading of "traditional engineering": platform, DevOps, SRE, embedded, test and systems roles.
- **Work style** on every posting: AI-assisted coding, strategic/cross-functional, both, or not stated, from fixed
  phrases in the posting (`WorkStyle`); the phrases found are kept as evidence (tooltip on the badge).
- **Why this score** on every job card: the three rule parts (skills 60, title 25, place 15) with points and evidence,
  missing skills, and the posting's own requirement lines word for word (`GET /jobs/{id}/explanation`). The score
  never comes from AI.
- **Explain with AI** (`?ai=true`): Gemini (same settings as Ask AI; `HARBOR_AI_MODEL` to override) writes a short
  summary, its reading of the work style and up to three talking points. Labelled "AI · Google <model> · may be wrong".
  Sends the posting's title, employer, country, requirement lines and the matched/missing skill names; never the
  person's name, email or CV text. Off or failing: the card says only the rules are shown.
- Without a career move the score rule is unchanged (`CareerPivotTest.withoutAMoveTheScoreIsExactlyTheStandardRule`);
  work style is read once per posting and cached with the other posting facts.
- Not verified: the AI path against live Gemini (the live model timed out on other features on 2026-12-18), and how
  many real postings say anything about AI coding.

## Auto-apply (approve, then the agent sends)

Owner ask 2026-12-18: "an agent that applies to roles automatically after my approval". Owner chose the browser agent
on his own PC.

1. **Draft** (Auto-apply tab, "Draft up to 5"): Harbor takes the best real matches at or above the chosen match level
   (never demo samples, never jobs already tracked) and writes a cover letter for each. With
   `ASSISTANT_PROVIDER=gemini` + `OPENAI_COMPAT_API_KEY` the body comes from the model (only headline, summary, skills,
   years and languages go out with the posting, never name, email or CV); otherwise from a template. Greeting and
   signature are added by Harbor.
2. **Approve**: the person reads, edits and approves each letter. The approval stores the SHA-256 of the exact text;
   approving text other than what is stored is refused (409), and any edit after approval goes back to DRAFT.
3. **Send**: the `harbor-apply` Claude Code skill (`.claude/skills/harbor-apply/`) runs on the owner's computer with a
   browser. It reads only `harbor_apply_queue` (approved rows whose text still matches the hash), fills the employer's
   form, submits, and calls `harbor_apply_report` (SENT moves the job to APPLIED in the tracker; NEEDS_YOU hands it back
   with a reason). The MCP tools are not offered to Ask Deepwater.

Why not send from the server: Greenhouse and Lever only accept applications with the employer's own API key.
LinkedIn Easy Apply is excluded (LinkedIn forbids bots). Status: DRAFT, APPROVED, SENT, NEEDS_YOU, SKIPPED
(`harbor_auto_apply` table).

### AI hiring assistant (2026-12-20)

Owner ask: "add an agent which will automatically apply to roles, AI hiring assistant". The Auto-apply tab is now
**Assistant**: standing rules per person (match level, countries, search words, drafts per run; table
`harbor_hiring_assistant`), "Find roles" drafts letters for new roles that fit, and "Approve all N" approves a batch in
one tap. Each letter in a batch is approved only if it is still exactly the text shown (`POST
/api/v1/harbor/auto-apply/approve`); changed ones come back as `leftOut`. Sending is unchanged (harbor-apply skill).

Owner 2026-12-20: "it should apply all roles", "automatically apply if matches with common conditions". So:
runs draft every fitting role (up to 50 per run, in the background; `POST/GET /api/v1/harbor/auto-apply/run`), and an
opt-in **Auto-approve roles that fit** switch (`auto_approve`, off by default) approves those letters as written, so
the agent sends them without a tap. The person can still skip an approved letter before the agent sends it.
