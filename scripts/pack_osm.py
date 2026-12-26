#!/usr/bin/env python3
"""Turns `osmium export -f geojsonseq` (stdin) into outdoor.geojsonl and search.db.

Usage: osmium export ... | pack_osm.py OUTDOOR.geojsonl SEARCH.db
"""
import json
import os
import re
import sqlite3
import sys
import unicodedata

PLACE_RANK = {"city": 0, "town": 1, "village": 2, "suburb": 3, "hamlet": 3, "island": 3, "islet": 4,
              "neighbourhood": 4, "isolated_dwelling": 4, "locality": 5, "quarter": 3}


def norm(s):
    """Must match normalise() in MapPacks.kt."""
    s = unicodedata.normalize("NFD", s.lower())
    return "".join(c for c in s if unicodedata.category(c) != "Mn").replace("đ", "d")


def classify(t):
    """(group, label for an unnamed feature) for things drawn on the map, or None."""
    no_drink = t.get("drinking_water") == "no"
    if t.get("natural") == "spring":
        return "water", "spring, not drinkable" if no_drink else "spring"
    if t.get("amenity") == "drinking_water":
        return "water", "drinking water"
    if t.get("man_made") == "water_well":
        return "water", "well, not drinkable" if no_drink else "well"
    if t.get("natural") == "cave_entrance":
        return "shelter", "cave"
    if t.get("tourism") == "alpine_hut":
        return "shelter", "mountain hut"
    if t.get("tourism") == "wilderness_hut":
        return "shelter", "open hut"
    # Bus stops are also tagged as shelters.
    if t.get("amenity") == "shelter" and t.get("shelter_type") not in ("public_transport", "gazebo", "picnic_shelter"):
        return "shelter", "shelter"
    if t.get("amenity") in ("hospital", "clinic", "pharmacy"):
        return "medical", t["amenity"]
    if t.get("natural") == "peak":
        return "peak", "peak"
    return None


def points(c):
    if isinstance(c[0], (int, float)):
        yield c
    else:
        for x in c:
            yield from points(x)


def centre(geometry):
    pts = list(points(geometry["coordinates"]))
    lon, lat = [p[0] for p in pts], [p[1] for p in pts]
    return (min(lon) + max(lon)) / 2, (min(lat) + max(lat)) / 2


def main(src, outdoor_path, db_path):
    if os.path.exists(db_path):
        os.remove(db_path)
    db = sqlite3.connect(db_path)
    db.execute("CREATE TABLE place(id INTEGER PRIMARY KEY, name TEXT, kind TEXT, rank INTEGER, lat REAL, lon REAL)")
    db.execute('CREATE VIRTUAL TABLE place_fts USING fts4(content="", key)')
    n, streets, drawn = 0, set(), 0

    def add(name, kind, rank, lon, lat, extra=""):
        nonlocal n
        n += 1
        db.execute("INSERT INTO place VALUES(?,?,?,?,?,?)", (n, name, kind, rank, round(lat, 6), round(lon, 6)))
        key = " ".join(re.findall("[a-z0-9]+", norm(f"{name} {extra}")))
        db.execute("INSERT INTO place_fts(docid,key) VALUES(?,?)", (n, key))

    with open(outdoor_path, "w") as out:
        for line in src:
            line = line.strip("\x1e\n ")
            if not line:
                continue
            f = json.loads(line)
            t, name = f["properties"], f["properties"].get("name")
            lon, lat = centre(f["geometry"])
            hit = classify(t)
            if hit:
                group, what = hit
                label = f"{name}\n({what})" if name and "not drinkable" in what else name or what
                if t.get("ele") and group in ("peak", "shelter"):
                    label += f"\n{t['ele']} m"
                if group != "peak" or name:
                    out.write(json.dumps({"type": "Feature", "properties": {"group": group, "label": label},
                                          "geometry": {"type": "Point", "coordinates": [lon, lat]}}, ensure_ascii=False) + "\n")
                    drawn += 1
                if name:
                    add(name, what, 4, lon, lat, what)
            elif t.get("place") in PLACE_RANK and name:
                add(name, t["place"].replace("_", " "), PLACE_RANK[t["place"]], lon, lat)
            elif t.get("highway") and name:
                # A street is many pieces. Keep one per name and roughly 5 km square.
                k = (name, round(lon * 20), round(lat * 20))
                if k not in streets:
                    streets.add(k)
                    add(name, "street", 6, lon, lat, t.get("ref", ""))
            if t.get("addr:housenumber"):
                street = t.get("addr:street") or t.get("addr:place")
                if street:
                    town = t.get("addr:city", "")
                    add(f"{street} {t['addr:housenumber']}" + (f", {town}" if town else ""), "address", 8, lon, lat)
    db.commit()
    db.execute("INSERT INTO place_fts(place_fts) VALUES('optimize')")
    db.commit()
    db.execute("VACUUM")
    db.close()
    print(f"{drawn} outdoor points, {n} searchable places", file=sys.stderr)


if __name__ == "__main__":
    main(sys.stdin, sys.argv[1], sys.argv[2])
