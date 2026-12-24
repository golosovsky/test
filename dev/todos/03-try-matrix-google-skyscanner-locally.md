# 03 - Cross-check in Matrix, Google Flights and Skyscanner

- Created: 2026-12-24T10:27Z | Updated: 2026-12-24T10:27Z | Status: open
- Needs: a browser on a physical computer.

## Context
All three stopped the cloud browser (details in `docs/sources.md`). The links from
`scripts/flights.py matrix-link` and `google-link` have the right format, but no results page
has been seen from them yet.

## Steps
1. Open both links for a real query. Fix the script if a field is ignored.
2. Compare with Ignav: which airlines are missing, and how far prices differ.
3. Test the routing codes in `docs/matrix.md`, which come from general knowledge.
4. If a site shows a bot check, let the owner solve it or stop. Do not bypass it.

## Done when
`docs/sources.md` says which source covers Israir and Arkia, and how accurate each one is.
