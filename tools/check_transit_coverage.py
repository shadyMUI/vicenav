#!/usr/bin/env python3
"""Checks Transitous public-transport coverage for every Italian province capital.

Geocodes each capital with Transitous, then asks Transitous for a ~2.5 km trip at 10:00 CET on a
weekday and reports whether at least one itinerary uses a transit leg (not only walking).
"""
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor

UA = "ViceNav/1.2 (https://github.com/shadyMUI/vicenav)"
PLAN_TIME = "2026-12-18T09:00:00Z"  # Friday 10:00 CET

CAPITALS = [
    "L'Aquila", "Chieti", "Pescara", "Teramo",
    "Potenza", "Matera",
    "Catanzaro", "Cosenza", "Crotone", "Reggio Calabria", "Vibo Valentia",
    "Napoli", "Avellino", "Benevento", "Caserta", "Salerno",
    "Bologna", "Ferrara", "Forlì", "Modena", "Parma", "Piacenza", "Ravenna", "Reggio Emilia", "Rimini",
    "Trieste", "Gorizia", "Pordenone", "Udine",
    "Roma", "Frosinone", "Latina", "Rieti", "Viterbo",
    "Genova", "Imperia", "La Spezia", "Savona",
    "Milano", "Bergamo", "Brescia", "Como", "Cremona", "Lecco", "Lodi", "Mantova", "Monza", "Pavia", "Sondrio", "Varese",
    "Ancona", "Ascoli Piceno", "Fermo", "Macerata", "Pesaro", "Urbino",
    "Campobasso", "Isernia",
    "Torino", "Alessandria", "Asti", "Biella", "Cuneo", "Novara", "Verbania", "Vercelli",
    "Bari", "Barletta", "Andria", "Trani", "Brindisi", "Foggia", "Lecce", "Taranto",
    "Cagliari", "Nuoro", "Oristano", "Sassari", "Carbonia",
    "Palermo", "Agrigento", "Caltanissetta", "Catania", "Enna", "Messina", "Ragusa", "Siracusa", "Trapani",
    "Firenze", "Arezzo", "Grosseto", "Livorno", "Lucca", "Massa", "Pisa", "Pistoia", "Prato", "Siena",
    "Trento", "Bolzano",
    "Perugia", "Terni",
    "Aosta",
    "Venezia", "Belluno", "Padova", "Rovigo", "Treviso", "Verona", "Vicenza",
]


def get_json(url, timeout=15):
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def get_json_retry(url, attempts=4):
    for attempt in range(attempts):
        try:
            return get_json(url)
        except urllib.error.HTTPError as exc:
            if exc.code in (429, 502, 503) and attempt < attempts - 1:
                time.sleep(3 * (attempt + 1))
                continue
            raise


def geocode(name):
    query = urllib.parse.quote(name)
    data = get_json(f"https://api.transitous.org/api/v1/geocode?text={query}")
    for item in data:
        if item.get("country") == "IT" and item.get("type") == "PLACE":
            return float(item["lat"]), float(item["lon"])
    for item in data:
        if item.get("country") == "IT":
            return float(item["lat"]), float(item["lon"])
    return None


def check_city(name):
    try:
        point = geocode(name)
        if point is None:
            return name, "NO_GEOCODE", []
        lat, lon = point
        transit_modes = []
        trips = (
            (0.0, 0.0, 0.015, 0.02),
            (0.0, 0.0, 0.03, -0.02),
            (0.0, 0.0, -0.02, 0.025),
            (-0.012, -0.012, 0.012, 0.012),
        )
        for from_lat, from_lon, to_lat, to_lon in trips:
            url = (
                "https://api.transitous.org/api/v1/plan"
                f"?fromPlace={lat + from_lat:.6f},{lon + from_lon:.6f}"
                f"&toPlace={lat + to_lat:.6f},{lon + to_lon:.6f}"
                f"&numItineraries=3&detailedTransfers=false&time={PLAN_TIME}"
            )
            data = get_json_retry(url)
            for it in data.get("itineraries") or []:
                for leg in it.get("legs", []):
                    mode = leg.get("mode", "")
                    if mode and mode != "WALK":
                        transit_modes.append(mode)
            if transit_modes:
                break
            time.sleep(0.4)
        if transit_modes:
            return name, "OK", sorted(set(transit_modes))
        return name, "NO_TRANSIT", []
    except Exception as exc:  # noqa: BLE001
        return name, f"ERROR: {type(exc).__name__}", []


def main():
    results = []
    with ThreadPoolExecutor(max_workers=2) as pool:
        futures = [pool.submit(check_city, name) for name in CAPITALS]
        for future in futures:
            result = future.result()
            results.append(result)
            print(f"{result[0]:22s} {result[1]:16s} {','.join(result[2])}", flush=True)
    ok = [r for r in results if r[1] == "OK"]
    missing = [r for r in results if r[1] != "OK"]
    print(f"\nTOTAL {len(results)}  OK {len(ok)}  MISSING {len(missing)}")
    print("MISSING:", ", ".join(f"{n} ({s})" for n, s, _ in missing))
    report_path = os.path.join(os.path.dirname(os.path.abspath(__file__)), "transit_coverage_report.json")
    with open(report_path, "w", encoding="utf-8") as handle:
        json.dump(
            [{"city": n, "status": s, "modes": m} for n, s, m in results],
            handle,
            ensure_ascii=False,
            indent=1,
        )
    return 0


if __name__ == "__main__":
    sys.exit(main())
