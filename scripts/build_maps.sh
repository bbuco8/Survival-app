#!/usr/bin/env bash
# Builds the map packs into ./packs
#   scripts/build_maps.sh croslo    Croatia and Slovenia: base map, water and shelters, contours, search
#   scripts/build_maps.sh europe    Europe with roads and houses, roughly 20-25 GB
# "europe" needs only curl and the pmtiles tool. "croslo" also needs: osmium-tool tippecanoe gdal-bin python3
set -euo pipefail
cd "$(dirname "$0")/.."
here=$PWD
mkdir -p packs work

command -v pmtiles >/dev/null || { echo "Install pmtiles first: https://github.com/protomaps/go-pmtiles/releases"; exit 1; }

newest_planet() {
  for d in $(seq 0 10); do
    url="https://build.protomaps.com/$(date -u -d "-$d day" +%Y%m%d).pmtiles"
    if curl -sfI -o /dev/null "$url"; then echo "$url"; return; fi
  done
  echo "No Protomaps build found for the last 10 days" >&2; return 1
}

croslo() {
  pmtiles extract "$(newest_planet)" packs/croatia-slovenia.pmtiles --bbox=13.2,42.3,19.6,47.0 --maxzoom=15

  cd work
  # Geofabrik first, then the extracts that OpenStreetMap France publishes
  for c in croatia slovenia; do
    curl -fsSL --retry 3 --retry-all-errors --connect-timeout 20 -o $c.osm.pbf "https://download.geofabrik.de/europe/$c-latest.osm.pbf" ||
      curl -fsSL --retry 3 --retry-all-errors -o $c.osm.pbf "https://download.openstreetmap.fr/extracts/europe/$c-latest.osm.pbf"
  done
  osmium merge croatia.osm.pbf slovenia.osm.pbf -o both.osm.pbf --overwrite
  osmium tags-filter both.osm.pbf -o some.osm.pbf --overwrite \
    nwr/natural=spring,cave_entrance,peak nwr/amenity=drinking_water,shelter,hospital,clinic,pharmacy \
    nwr/man_made=water_well nwr/tourism=alpine_hut,wilderness_hut nwr/place w/highway nwr/addr:housenumber
  osmium export some.osm.pbf -f geojsonseq | python3 "$here/scripts/pack_osm.py" outdoor.geojsonl "$here/packs/search.db"
  rm -f ./*.osm.pbf
  tippecanoe -q -f -o "$here/packs/outdoor.pmtiles" -l outdoor -Z10 -z14 -r1 --no-feature-limit --no-tile-size-limit outdoor.geojsonl

  # Copernicus GLO-30 heights, only the squares that touch the two countries
  rm -f contours.geojsonl
  while read -r n es; do for e in $es; do
    t="Copernicus_DSM_COG_10_N${n}_00_E0${e}_00_DEM"
    echo "contours N$n E$e"
    curl -fsSL --retry 5 --retry-all-errors -o dem.tif "https://copernicus-dem-30m.s3.amazonaws.com/$t/$t.tif"
    gdalwarp -q -overwrite -r average -tr 0.0004 0.0004 dem.tif small.tif
    rm -f c.geojsonl
    gdal_contour -q -i 20 -a ele -f GeoJSONSeq small.tif c.geojsonl
    # Drop the sea and store whole metres
    python3 -c '
import json, sys
for l in sys.stdin:
    f = json.loads(l.strip("\x1e\n "))
    e = round(f["properties"]["ele"])
    if e <= 0 or len(f["geometry"]["coordinates"]) < 8: continue
    f["properties"] = {"ele": e}
    f["tippecanoe"] = {"minzoom": 12 if e % 100 == 0 else 13}
    print(json.dumps(f, separators=(",", ":")))' < c.geojsonl >> contours.geojsonl
  done; done <<'TILES'
46 13 14 15 16 17
45 13 14 15 16 17 18 19
44 13 14 15 16 18 19
43 14 15 16 17
42 16 17 18
TILES
  tippecanoe -q -f -P -o "$here/packs/contours.pmtiles" -l contours -Z12 -z13 -S4 --no-feature-limit --no-tile-size-limit contours.geojsonl
  cd "$here"
}

europe() {
  pmtiles extract "$(newest_planet)" packs/europe.pmtiles --bbox=-25,34,45,72 --maxzoom=14
}

case "${1:-}" in
  croslo) croslo ;;
  europe) europe ;;
  *) echo "Usage: $0 croslo|europe"; exit 1 ;;
esac
ls -lh packs
