---
name: find-flights
description: Find the cheapest suitable flight for a trip, with bags and infants included in the total, and return booking links for the cheapest trustworthy seller, airline or agency. Use for any request to find, compare, price or track flights.
---

# Find flights

1. **Pin down the trip.** Origin, destination, date, one-way or return, adults, children,
   lap infants, cabin bags and checked bags per person, airline preference. Assume and state
   what is missing; ask only if it changes the result.
2. **Read** `docs/routes/<ORIGIN>-<DEST>.md` if it exists, `docs/baggage.md` and `docs/sources.md`.
3. **Search live, twice,** with the full party in one query (never 1 adult x N):
   - `python3 scripts/flights.py search PRG TLV YYYY-MM-DD --adults 2 --lap-infants 1`
   - the same with `--carry-on 2 --checked 2`
   Agencies are included by default; add `--direct-only` to see the airline price alone.
   The gap shows the bag cost. `baggage_pricing.status` matters: `reported_included` is
   good, `estimated` is a guess, `unknown` means the bags are NOT in the price.
4. **Re-check the top options** with `flights.py links`. This can return a different price
   from the search. Use the higher one until the airline's own checkout settles it.
   This lookup ignores bag counts, so its price is fare only.
5. **Add bags** from `docs/baggage.md` wherever the status is `unknown`.
6. **Cross-check** one option in a second source: a Matrix or Google Flights link
   (`flights.py matrix-link`, `google-link`) opened by the user, or a connector.
7. **Report:** a short table of flight, times, seller, fare, bags, total, confidence, with the
   cheapest airline total and the cheapest agency total for the recommended flight. Then one
   recommendation, the booking link, and what the user must verify at checkout.
8. **Flag** arrival after midnight, documents for infants, and policy items not verified.
