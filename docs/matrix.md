# ITA Matrix in five minutes

https://matrix.itasoftware.com shows fares and their rules. It sells nothing, so there is
no upsell. You take the flight it finds and book it with the airline.

1. Pick **One Way** or **Round Trip**, then type airport codes and choose from the list.
2. Set **Passengers**, including *Infants in Lap*.
3. Set **Stops** to *Nonstop only* and **Currency** to the one you will pay in.
4. Leave **Available Fares Only** ticked, then **Search**.
5. Open a result to see the fare breakdown, taxes and fare rules.

**Shortcut:** `python3 scripts/flights.py matrix-link PRG TLV YYYY-MM-DD --adults 2 --lap-infants 1`
prints a link with the form already filled. The `search=` value is base64 JSON.

**Routing codes** (expert box, optional; from general knowledge, `?` in the form has the reference)
| Code | Meaning |
|---|---|
| `LY` | one flight marketed by El Al |
| `LY,6H,IZ` | one flight on any of these airlines |
| `N` | nonstop |
| `X:VIE` | connect in Vienna |
| `~FR` | not Ryanair |

**Limits:** bag fees are not in the price, and airlines that sell only on their own site
can be missing. A missing airline in Matrix does not mean it does not fly.
