# TODO

## 1. Connect the Ignav API key
**Context:** Ignav is the best source found (see `kb/sources.md`). So far only its public
playground was used, by hand. `tools/flights.py` is written against its published API, but
an authenticated search has not been run.
**Handoff:** the owner creates an account at ignav.com and verifies the email. Save the key as
a network secret for host `ignav.com`, header `X-Api-Key`, no prefix (or export
`IGNAV_API_KEY`). Then run a `search` and a `links` call, and fix whatever differs.

## 2. Confirm baggage fees on airline sites
**Context:** every fee in `kb/baggage.md` is second-hand. Israir matters most: is a lap
infant's 23 kg bag valid on Europe routes, and does a stroller fly free?
**Handoff:** allow `www.israir.co.il` in the environment, or use a browser on the owner's
computer. Update the table with the date and the airline's own URL.

## 3. Price tracking
**Context:** Ignav's cheapest-dates call covers 31 days in one request, so daily tracking
costs almost nothing.
**Handoff:** needs item 1. Build it only when there is a trip to watch; keep history in
`private/`, since routes and dates reveal travel plans in a public repo.

## 4. Second opinion through connectors
**Context:** Kiwi.com and Expedia have no-login Claude connectors, not tried yet.
**Handoff:** once enabled, run the same query as Ignav and note in `kb/sources.md` whether
they list Israir and Arkia and how bags are shown.
