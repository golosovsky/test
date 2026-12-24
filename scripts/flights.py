#!/usr/bin/env python3
"""Live flight search (Ignav API) and ready-filled ITA Matrix / Google Flights links.

The key comes from IGNAV_API_KEY. If the environment's proxy injects it, leave that unset.
"""
import argparse, base64, json, os, sys, urllib.error, urllib.request

API = "https://ignav.com/api/fares/"


def call(path, body):
    req = urllib.request.Request(API + path, json.dumps(body).encode(), {
        "Content-Type": "application/json",
        "User-Agent": "flights-kb/1.0",
        "X-Api-Key": os.environ.get("IGNAV_API_KEY", "injected-by-proxy"),
    })
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return json.load(r)
    except urllib.error.HTTPError as e:
        sys.exit(f"Ignav returned {e.code}: {e.read().decode(errors='replace')[:500]}")
    except urllib.error.URLError as e:
        sys.exit(f"Could not reach Ignav: {e.reason}")


def trip(a):
    return {"origin": a.origin, "destination": a.dest, "departure_date": a.date,
            "adults": a.adults, "infants_on_lap": a.lap_infants, "market": a.market}


def search(a):
    body = trip(a) | {"allow_third_party": not a.direct_only}
    if a.max_stops >= 0:
        body["max_stops"] = a.max_stops
    if a.carry_on:
        body["carry_on_bags"] = a.carry_on
    if a.checked:
        body["checked_bags"] = a.checked
    if a.airlines:
        body["airlines_include"] = a.airlines.split(",")
    d = call("one-way", body)
    if a.json:
        return print(json.dumps(d, indent=1))
    print("Price is for the whole party. Observed", d.get("observed_at"))
    for i in d["itineraries"]:
        segs = " + ".join(f"{s['marketing_carrier_code']}{s['flight_number']} "
                          f"{s['departure_time_local'][:16]} > {s['arrival_time_local'][:16]}"
                          for s in i["outbound"]["segments"])
        bags = (i.get("baggage_pricing") or {}).get("status", "not requested")
        p = i["price"]
        print(f"{p['amount']:>9} {p['currency']} ({p['status']})  {segs}  bags: {bags}")


def links(a):
    d = call("booking-links", trip(a) | {
        "outbound_carrier_code": a.flight[:2], "outbound_flight_number": a.flight[2:],
        "allow_third_party": not a.direct_only})
    print("Fare only, bags not included:", d["itinerary"]["price"])
    for o in d["booking_options"]:
        for l in o["links"]:
            print(f"{l['provider_name']} ({l['provider_type']}): {l.get('price')}\n  {l['url']}")


def matrix_link(a):
    dates = {"searchDateType": "specific", "departureDate": a.date,
             "departureDateType": "depart", "departureDateModifier": "0",
             "departureDatePreferredTimes": [], "returnDateType": "depart",
             "returnDateModifier": "0", "returnDatePreferredTimes": []}
    pax = {"adults": str(a.adults)}
    if a.lap_infants:
        pax["infantsInLap"] = str(a.lap_infants)
    q = {"type": "one-way", "slices": [{"origin": [a.origin], "dest": [a.dest], "dates": dates}],
         "options": {"cabin": "COACH", "stops": str(a.max_stops), "extraStops": "1",
                     "allowAirportChanges": "true", "showOnlyAvailable": "true"},
         "pax": pax}
    raw = json.dumps(q, separators=(",", ":")).encode()
    print("https://matrix.itasoftware.com/flights?search=" + base64.b64encode(raw).decode())


def google_link(a):
    """Google's `tfs` parameter is a small protobuf message."""
    def varint(n):
        out = b""
        while n > 127:
            out, n = out + bytes([n & 127 | 128]), n >> 7
        return out + bytes([n])

    def num(f, n):
        return varint(f << 3) + varint(n)

    def data(f, b):
        return varint(f << 3 | 2) + varint(len(b)) + b

    def place(code):
        return num(1, 1) + data(2, code.encode())

    leg = data(2, a.date.encode())
    if a.max_stops >= 0:
        leg += num(5, a.max_stops)
    leg += data(13, place(a.origin)) + data(14, place(a.dest))
    msg = num(1, 28) + num(2, 2) + data(3, leg)
    msg += num(8, 1) * a.adults + num(8, 4) * a.lap_infants  # 1 = adult, 4 = lap infant
    msg += num(9, 1) + num(14, 1) + num(19, 2)  # economy, (constant), one-way
    tfs = base64.urlsafe_b64encode(msg).decode().rstrip("=")
    print(f"https://www.google.com/travel/flights/search?hl=en&curr={a.currency}&tfs={tfs}")


def main():
    p = argparse.ArgumentParser(description=__doc__)
    sub = p.add_subparsers(required=True)
    for name, fn in [("search", search), ("links", links),
                     ("matrix-link", matrix_link), ("google-link", google_link)]:
        s = sub.add_parser(name)
        s.set_defaults(fn=fn)
        s.add_argument("origin")
        s.add_argument("dest")
        s.add_argument("date", help="YYYY-MM-DD")
        if name == "links":
            s.add_argument("flight", help="e.g. 6H762")
        s.add_argument("--adults", type=int, default=1)
        s.add_argument("--lap-infants", type=int, default=0)
        s.add_argument("--max-stops", type=int, default=0, help="0 = nonstop, -1 = any")
        s.add_argument("--market", default="CZ", help="country whose prices to use")
        s.add_argument("--currency", default="EUR", help="google-link only")
        s.add_argument("--direct-only", action="store_true", help="leave agencies out")
        s.add_argument("--carry-on", type=int, default=0, help="total for the party")
        s.add_argument("--checked", type=int, default=0, help="total for the party")
        s.add_argument("--airlines", help="e.g. LY,6H,IZ")
        s.add_argument("--json", action="store_true")
    a = p.parse_args()
    a.fn(a)


if __name__ == "__main__":
    main()
