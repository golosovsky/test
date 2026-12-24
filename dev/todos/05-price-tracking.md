# 05 - Price tracking

- Created: 2026-12-24T10:27Z | Updated: 2026-12-24T10:27Z | Status: later, needs 02 and a trip worth watching

## Context
Ignav's cheapest-dates call covers up to 31 dates in one request, so daily tracking costs
almost nothing. Its prices are estimates for the party; confirm with an exact search.

## Steps
Add a `cheapest-dates` command to `scripts/flights.py`, run it daily, alert on a drop. Keep
history in `private/`: routes and dates reveal travel plans in a public repo.

## Done when
A price drop on a watched trip reaches the owner.
