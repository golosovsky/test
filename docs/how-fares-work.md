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
  refunds go through them. A small saving is rarely worth that; a large one can be.
- *Airline site*: best for changes, bags and infants.

**Why the airline itself can be dearer than an agency** (background knowledge)
- *Negotiated or bulk seats.* Agencies and tour operators buy blocks at private prices the
  airline does not show publicly. This is common on leisure and charter-style routes.
- *Different country or currency* of sale, each with its own fare.
- *Different product.* The airline may show a fare with bags, the agency a bare one.
- *Loss leaders.* An agency sells the seat under cost and earns it back on bags, seats,
  "protection" and payment fees. This is the kind that feels like a scam.

So there is no official "correct price". The number that counts is the **final payment page
total for the same flight, party and bags**, compared between the airline and agencies.

Measured 2026-12-24, one PRG-TLV day, fare only: the cheapest listed agency was *dearer* than
the airline for Israir (+9%), Arkia (+10%) and El Al (+3%). It varies by trip, so always check.

**Walk away if** the price rises at the payment step, a bag or "protection" was pre-ticked,
or the site has no company name and address.
