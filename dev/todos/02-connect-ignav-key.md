# 02 - Connect the Ignav API key

- Created: 2026-12-24T10:27Z | Updated: 2026-12-24T10:27Z | Status: open, waiting for the owner to create an account

## Context
Ignav is the best source found: live fares, all four airlines, 1,000 free requests, then
$2 per 1,000. Only its public playground has been used. `scripts/flights.py` follows the
published API; without a key it correctly gets a 401, and no successful call has been run.

## Steps
1. Owner signs up at https://ignav.com/signup and verifies the email.
2. Store the key outside the repo: `IGNAV_API_KEY` in the shell, or a network secret for host
   `ignav.com`, header `X-Api-Key`, no prefix. MCP alternative: `https://ignav.com/mcp`.
3. Run `search` and `links`; fix anything that differs from `docs/`.

## Done when
Both commands return real results.
