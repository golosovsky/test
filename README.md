# Flights: a knowledge base for flight-finding agents

Ask an agent for a trip; it searches live fares, adds the real cost of bags and
infants, and hands back an airline-direct booking link. Agents start at `CLAUDE.md`.

| File | What it holds |
|---|---|
| `.claude/skills/find-flights/SKILL.md` | The search procedure, step by step |
| `kb/how-fares-work.md` | Why prices differ between sites, and what is a scam sign |
| `kb/sources.md` | Every data source: access, cost, what it covers, what blocked us |
| `kb/matrix.md` | How to use ITA Matrix |
| `kb/baggage.md` | Bag and infant rules per airline, with confidence and dates |
| `kb/routes/PRG-TLV.md` | Prague - Tel Aviv: airlines, flight numbers, times |
| `tools/flights.py` | Live search, booking links, Matrix and Google Flights links |
| `TODO.md` | Open work, each with context and handoff |
