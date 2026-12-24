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
- **Book airline-direct** unless an agency is meaningfully cheaper; say so when it is.
- **Never buy, hold or enter passenger details** without an explicit go-ahead for that exact
  flight and total.
- **Do not bypass CAPTCHAs or bot checks.** Use another source or hand over a link.
- When a search teaches something lasting (a fee, a schedule, a source that broke), update
  the matching `kb/` file with the date and where it came from.
