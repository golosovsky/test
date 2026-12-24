# Working in this project

This is a knowledge project: its product is a correct flight recommendation, not code.
For any flight request, follow `.claude/skills/find-flights/SKILL.md`.

## Rules
- **Public repo.** Never commit names, travel dates, party details, passport data, booking
  references or API keys. Put trip notes in `private/` (gitignored) or in the chat.
- **Compare totals, not headline fares.** Total = fare for the whole party + every bag + infant.
- **Label every number:** live quote (with time), published fee (with date), or estimate.
  Never present an estimate or a cached price as a live one.
- **Prefer Israeli airlines** (LY El Al, 6H Israir, IZ Arkia, HF Air Haifa). Still show a
  cheaper foreign nonstop and the price gap, so the preference is an informed one.
- **Always price both the airline and agencies.** The airline is often not the cheapest; the
  owner has seen it at twice the agency price. Show both totals, name the seller, and say what
  the agency saving costs in changes and refunds. Never assume airline-direct is best.
- **Never buy, hold or enter passenger details** without an explicit go-ahead for that exact
  flight and total.
- **Do not bypass CAPTCHAs or bot checks.** Use another source or hand over a link.
- When a search teaches something lasting (a fee, a schedule, a source that broke), update
  the matching `docs/` file with the date and where it came from.

## Layout
`docs/` knowledge, `scripts/` tools, `dev/HANDOFF.md` current state, `dev/todos/` open work.
Each todo is its own file with: title, created/updated timestamps (UTC), status, context,
steps, done-when. When finished, set the status to done and move the lasting facts to `docs/`.

## Commits
Commit and push often, WIP included. Every commit message carries this block:
```
Assumptions: what was taken as true without checking
Knowledge:   what was learned
Work:        what changed
Sources:     where the facts came from
```
