# Deepwater status

Updated 2026-12-18. Facts here were checked in the repository or on Railway on the date shown; anything else is
marked "not verified". The full history of what each PR did is in Git and the PR descriptions.

## Live on Railway

| Area | State |
| --- | --- |
| Home | Products grouped by category (Learn, Work & move, People, Style, Build for the owner), latest AI news |
| Echo | Danish, German, Polish courses (lessons, phrase cards, Today/Practice/My cards/Progress); exam practice Danish PD3, German B1, Polish B1 with 5 tests each; handwritten writing check |
| Harbor | CV → talent profile, matched jobs with visa/language filters, applications, Move to Denmark plan |
| Amber | Shared Deepwater profile, suggestions with reasons, mutual-yes chat, block/report, safe meet links |
| Savour | AI stylist (first section) |
| Ask AI | Full-screen assistant with tool steps (AG-UI events over SSE); MCP server at `/mcp` |
| AI news | Knowledge base from 7 public feeds, refreshed every 3 h (6 of 7 read on 2026-12-12; Hacker News returned 502) |
| AI workspace | Owner board for five AI roles, news → proposals, voice talk |
| Your story | **Not live yet** (story PR, deployed for testing only when the owner says so): one story feeds Echo (story lesson in Polish, Danish, German, Spanish), Amber, Harbor and Savour, each only with the person's consent; owner Story pulse (anonymous, groups of 5+). Works without AI keys (rules). Untested with real people |
| Platform | Email/password + Google sign-in, Spring Security session tokens, ProblemDetail errors with request id |

The 2026-12-12 deploy came from the combined UI + Savour + AI news branch before it was merged to `main`. Until it
is merged, the next automatic backend deploy from `main` would replace it.

## Waits on the owner

- Merge the combined UI PR (#144) so `main` matches what is live.
- Payments: switched off for now (owner 2026-12-18): no prices or buy buttons are shown. To bring them back set `PAYMENTS_ENABLED=true` and the Stripe Payment Links (`PAYMENT_LINK_*`) in Railway; payment does not yet unlock access automatically.
- AI: Gemini key is set for Ask AI; `ANTHROPIC_API_KEY` for the exam examiner is optional and not set.
- Frontend service: link it to GitHub in Railway so it deploys on merge like the backend.
- Amber: photo moderation choice, age check, who reviews reports, message retention.
- Course: approve and publish draft lessons (account menu → Your course).
- iOS app (PR #121): waits on merge and Apple secrets.
- Custom domain deepwater.eu: DNS records in Cloudflare.

## Open owner decisions (Your story)

- Story pulse counts every story (anonymous, groups of 5+), also stories shared with no product. Should it count only
  stories the person shared with at least one product?
- Ready story lessons were written by Claude; a teacher or native speaker should check the Polish, Danish, German and
  Spanish before learners rely on them.
- Spanish is an Echo language for cards and story lessons; it has no course lessons or exam practice yet.

## Known gaps

- Not tested with real learners or on many real phones.
- Rate limiting covers password sign-in and Ask AI runs only; no monitoring beyond Railway logs.
- No data export yet.
