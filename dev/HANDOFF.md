# Handoff

Updated: 2026-12-24T10:27Z

## Goal
Act as the owner's travel agent: find the cheapest real total, prefer Israeli airlines, and
compare airline and agency prices, and hand over the link. The first test case is an urgent real trip; its details are
passed in chat because this repo is public.

## State
- Live fares, flight numbers and booking links obtained for the test case through Ignav.
- Not verified at any airline checkout. Bag fees are second-hand.
- Paid GDS access was considered and rejected; reasons in `docs/how-fares-work.md`.

## Do next
`dev/todos/01` first (needs a real browser), then 02, 03, 04. 05 is for later.

## Do not repeat
- Scraping Google Flights, Matrix, Skyscanner, Arkia or Smartwings from a cloud container.
- Applying for Amadeus Self-Service (closed) or Kiwi Tequila (partners only).
- Trusting the lowest headline fare: check `baggage_pricing.status` first.
