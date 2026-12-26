# Survival

Offline survival app for Android 12 and later, made for the Pixel 9: black and white map, SOS light, compass, notes, checklists and guides. No internet permission and no background work except the SOS light.

## Get the app
Actions > App > newest run > `survival-apk`. Unzip it and open `survival.apk` on the phone.

Without your own signing key, every build is signed differently, so Android refuses to update over an older one. Save a backup in the app and uninstall the old one first, or add the secrets `KEYSTORE_B64` and `KEYSTORE_PASSWORD` (key alias `survival`).

## Get the maps
1. Run Actions > Maps once. It puts four files under Releases > Map packs.
2. Download them on the phone, then in the app: Maps and backup > Add map packs.
3. Optional, Europe with roads and houses: on a Linux PC run `scripts/build_maps.sh europe`, copy `packs/europe.pmtiles` to the phone and add it the same way. The phone needs twice the file's size free while it copies.

Map data © OpenStreetMap contributors (ODbL). Tiles by Protomaps. Contours from Copernicus DEM GLO-30.
