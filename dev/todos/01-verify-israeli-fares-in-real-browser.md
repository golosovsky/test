# 01 - Verify Israeli airline fares and bags in a real browser

- Created: 2026-12-24T10:27Z | Updated: 2026-12-24T10:27Z | Status: open | Priority: urgent, before any purchase
- Needs: a browser on a physical computer. The trip details come from the owner, not this repo.

## Context
Ignav's playground gave live fares, but bag prices were `unknown` for Israir and El Al.
Israir's fare also came back about 20% higher in the booking-link lookup than in the search
minutes earlier; the cause is unknown (it may be the infant, or a sold-out price bucket).

## Steps
1. Get direct links: `scripts/flights.py links` (needs todo 02), or Ignav's web playground,
   "Booking links" tab. On Israir's page add the infant by hand; the link leaves it out.
2. For Israir, El Al and Arkia go up to, not past, the passenger-details page. Record: party
   fare, infant charge, trolley, checked bag, seats, final total and currency, time checked.
3. On El Al compare Lite plus bags against Classic (one 23 kg bag included).
4. Read Israir's baggage page: https://www.israir.co.il/Passengers_Info/Baggage_Policy.html
   Does a lap infant get a 23 kg bag on Europe routes? Is the stroller free?
5. Repeat for the cheapest agency on the best flight, up to the payment page: does its total
   hold once bags and fees are in?
6. Give the owner the totals. Do not buy without explicit approval of flight and total.

## Done when
All three airlines and one agency have a checkout total, and `docs/baggage.md` holds first-hand fees.
