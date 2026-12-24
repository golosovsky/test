# How fares work, and why every site shows something different

Background knowledge, not tied to a dated source.

**There is no single exchange of tickets.** A price is assembled from separate parts:
1. *Fares and rules*, filed by airlines, mostly through a clearing house called ATPCO.
2. *Seat availability* per price bucket, held live in each airline's own system.
3. *A pricing engine* that combines both. ITA Matrix is one, and Google owns it.
4. *Sellers*: the airline itself, or agencies using a GDS (Amadeus, Sabre, Travelport),
   a direct airline connection, or their own markup and discounts.

Low-cost and leisure airlines often sell mainly on their own site, so no agency system,
however expensive, sees everything. Paying for a GDS does not unlock secret cheap fares.
What saves money is wide coverage, including bags, and checking the airline directly.

**Why the price moves when you refresh**
- The first number was cached. The seller re-checks when you click through.
- The last seat in a cheap bucket sold, so the next bucket applies.
- With 3 seats wanted and 2 cheap ones left, everyone is priced at the higher bucket.
- The listing price excluded bags, seats, payment fee or the infant.
- The seller's currency conversion changed the number.

**Who is who**
- *Metasearch* (Google Flights, Skyscanner, Kayak): compares, does not sell. Legitimate.
- *Agencies/OTAs* (Gotogate, Mytrip, eDreams, Kiwi...): real sellers, but changes and
  refunds go through them. Not worth it for a small saving, least of all with an infant.
- *Airline site*: best for changes, bags and infants.

**Walk away if** the price rises at the payment step, a bag or "protection" was pre-ticked,
or the site has no company name and address.
