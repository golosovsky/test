# Flights: a knowledge base for flight-finding agents

Ask an agent for a trip; it searches live fares, adds the real cost of bags and
infants, and hands back a booking link from the cheapest
trustworthy seller, airline or agency. Agents start at `CLAUDE.md`,
then `dev/HANDOFF.md`.

| File | What it holds |
|---|---|
| `.claude/skills/find-flights/SKILL.md` | The search procedure, step by step |
| `docs/how-fares-work.md` | Why prices differ between sites, and what is a scam sign |
| `docs/sources.md` | Every data source: access, cost, what it covers, what blocked us |
| `docs/matrix.md` | How to use ITA Matrix |
| `docs/baggage.md` | Bag and infant rules per airline, with confidence and dates |
| `docs/routes/PRG-TLV.md` | Prague - Tel Aviv: airlines, flight numbers, times |
| `scripts/flights.py` | Live search, booking links, Matrix and Google Flights links |
| `dev/todos/` | Open work, one file each, with full context and handoff |
| `dev/HANDOFF.md` | Current state: start here when continuing |
