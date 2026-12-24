# Data sources

Checked 2026-12-24 from a cloud container unless noted.

## Use now
| Source | Access | Cost | Notes |
|---|---|---|---|
| **Ignav API** (ignav.com) | Self-serve key, `X-Api-Key` header; also an MCP server at `https://ignav.com/mcp` | 1,000 requests free once, then $2 per 1,000; no minimum | Best fit. Returned all 4 PRG-TLV airlines including Israir and Arkia. Handles lap infants and party bag totals, and gives airline-direct links. The web playground works without an account, for light testing. |
| Kiwi.com and Expedia connectors | Claude connector directory, no login | Free | Second opinion. Not yet tried here. |

## Reserve
| Source | Access | Cost | Notes |
|---|---|---|---|
| SerpApi, Google Flights engine | Self-serve key, sent as a URL parameter | 250 searches/month free, then $25/month for 1,000 | Supports `infants_on_lap`, `include_airlines`; `bags` counts carry-ons only. |
| SearchApi.io, Google Flights engine | Self-serve key | Not verified on the vendor's page | Similar to SerpApi. |
| Duffel | Self-serve; can issue real tickets | $3 per order; searches free up to 1,500 per order | El Al via Travelport. No airline page found for Israir, Arkia or Smartwings, so weak for Israel. |

## Not open to us
- **Amadeus Self-Service**: closed 2026-07-17 (trade blogs). Enterprise needs a contract.
- **Kiwi Tequila API**: partners by application only (trade blogs).
- **Skyscanner API**: partner approval needed (trade blogs).
- **Sabre / Travelport direct**: commercial contracts; little gain for household volume.
- **ITA Matrix**: no public API. The website is free.

## What blocks automation
| Site | What happened |
|---|---|
| Google Flights | One page loaded, then a "not a robot" check. Links are fine for a person. |
| ITA Matrix | Form loads, but the search is never sent (its bot protection errors), so it says "Still checking routing options" forever. Works for a person. |
| arkia.com, smartwings.com | Cloudflare bot check |
| elal.com | Loads, but showed "information is currently unavailable" |
| israir.co.il | Page shell loads, but fares and the baggage page go through a waiting room (`israir.queue-it.net`) that the container cannot reach |
| skyscanner.net | CAPTCHA |

A browser on the user's own computer avoids most of this, if they connect one.

Pricing pages read: ignav.com/pricing, serpapi.com/pricing.md, duffel.com/pricing.
