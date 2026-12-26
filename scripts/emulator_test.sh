#!/usr/bin/env bash
# Runs in CI on an emulator: opens each screen, takes pictures and fails if the app crashed.
set -uo pipefail
mkdir -p shots
app=hr.survival.app
adb install -r app/build/outputs/apk/release/app-release.apk || exit 1
adb root >/dev/null; sleep 3; adb wait-for-device
adb shell pm grant $app android.permission.ACCESS_FINE_LOCATION
adb shell pm grant $app android.permission.POST_NOTIFICATIONS
adb shell settings put global hide_error_dialogs 1
adb shell am force-stop com.google.android.apps.nexuslauncher
adb logcat -c
shot() { adb exec-out screencap -p > "shots/$1.png"; }
# Taps the first element whose text is exactly $1
tap() {
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull -q /sdcard/u.xml /tmp/u.xml >/dev/null
  xy=$(python3 - "$1" <<'P'
import re, sys, xml.etree.ElementTree as E
for n in E.parse('/tmp/u.xml').iter('node'):
    if n.get('text') == sys.argv[1]:
        a, b, c, d = map(int, re.findall(r'\d+', n.get('bounds'))); print((a+c)//2, (b+d)//2); break
P
)
  if [ -z "$xy" ]; then echo "NOT FOUND: $1"; fail=1; else adb shell input tap $xy; sleep 2; fi
}
fail=0
adb shell am start -W -n $app/.MainActivity; sleep 4; shot 01_home
adb shell am start -W -n $app/.MainActivity
d=/storage/emulated/0/Android/data/$app/files/maps
adb shell ls -ld $d
for f in packs/*; do adb push "$f" "$d/"; done
owner=$(adb shell stat -c %u /data/data/$app | tr -d '\r')
adb shell "chown -R $owner /data/media/0/Android/data/$app/files/maps; chmod 660 /data/media/0/Android/data/$app/files/maps/*"
tap "Map"; sleep 5; shot 02_map; sleep 15; shot 02b_map_later
tap "–"; sleep 5; shot 02c_map_moved; tap "+"
for i in 1 2 3 4 5 6; do tap "+"; done; sleep 6; shot 03_map_close
tap "Find"; adb shell input text "karlovac"; sleep 3; shot 04_find
adb emu geo fix 15.5553 45.4929; tap "Where am I"; adb emu geo fix 15.5553 45.4929; sleep 6; adb emu geo fix 15.5553 45.4929; sleep 8; shot 05_fix
tap "+"; tap "+"; sleep 5; shot 05b_zoom16
for i in 1 2 3 4 5; do tap "–"; done; sleep 5; shot 05c_zoom11
for i in 1 2 3 4; do tap "–"; done; sleep 5; shot 05d_zoom7
tap "Back"; tap "SOS light"; shot 06_light; tap "Start SOS"; shot 07_sos; tap "Back"
tap "Compass"; sleep 2; shot 08_compass; tap "Back"
tap "Checklists"; shot 09_lists; tap "Back"
tap "Offline guides"; tap "First aid"; shot 10_guide; tap "Back"
tap "Notes"; tap "New note"; adb shell input text "test"; sleep 1; shot 11_note; tap "Done"; tap "Back"
tap "Maps and backup"; shot 12_setup; tap "Back"
sleep 34; shot 13_dark; adb shell input tap 300 600; sleep 1; shot 14_awake
adb logcat -d > shots/log.txt
grep -E "FATAL EXCEPTION|AndroidRuntime|Mbgl" shots/log.txt | head -60
grep -q "FATAL EXCEPTION" shots/log.txt && fail=1
exit $fail
