#!/usr/bin/env bash
set -euo pipefail

APK="${1:?usage: emulator_smoke.sh <app-debug.apk> [output-dir]}"
OUT="${2:-artifacts/emulator-smoke}"
SERIAL="${ANDROID_SERIAL:-emulator-5554}"
ADB="${ADB:-adb}"
PKG="com.lpr.fieldconfig.debug"
ACTIVITY="com.lpr.fieldconfig.debug/com.lpr.fieldconfig.MainActivity"

mkdir -p "$OUT"
"$ADB" -s "$SERIAL" wait-for-device
test "$("$ADB" -s "$SERIAL" shell getprop sys.boot_completed | tr -d '\r')" = "1"
"$ADB" -s "$SERIAL" install -r "$APK"
"$ADB" -s "$SERIAL" shell pm clear "$PKG"
"$ADB" -s "$SERIAL" logcat -c
"$ADB" -s "$SERIAL" shell am start -W -n "$ACTIVITY"
sleep 3
"$ADB" -s "$SERIAL" shell uiautomator dump /sdcard/lpr-window.xml >/dev/null
"$ADB" -s "$SERIAL" pull /sdcard/lpr-window.xml "$OUT/window.xml" >/dev/null
"$ADB" -s "$SERIAL" shell screencap -p /sdcard/lpr-screen.png
"$ADB" -s "$SERIAL" pull /sdcard/lpr-screen.png "$OUT/screen.png" >/dev/null
"$ADB" -s "$SERIAL" shell dumpsys activity activities | sed -n '/mResumedActivity/p' > "$OUT/resumed.txt"
"$ADB" -s "$SERIAL" logcat -d -v brief > "$OUT/logcat.txt"

python3 - "$OUT/window.xml" <<'PY' > "$OUT/ui-summary.txt"
import sys, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
for node in root.iter('node'):
    text = node.attrib.get('text', '').strip()
    desc = node.attrib.get('content-desc', '').strip()
    if text or desc:
        print(f"{node.attrib.get('class','')}\t{text or desc}\t{node.attrib.get('bounds','')}\tclickable={node.attrib.get('clickable','')}")
PY

if command -v tesseract >/dev/null 2>&1; then
  tesseract "$OUT/screen.png" "$OUT/ocr" -l chi_sim+eng >/dev/null 2>&1 || true
fi

if grep -q 'FATAL EXCEPTION' "$OUT/logcat.txt"; then
  echo "FATAL EXCEPTION found; see $OUT/logcat.txt" >&2
  exit 1
fi
printf 'Smoke capture complete: %s\n' "$OUT"
printf 'Resumed activity: '; cat "$OUT/resumed.txt"
printf '\nVisible UI text:\n'; cat "$OUT/ui-summary.txt"
if [[ -f "$OUT/ocr.txt" ]]; then printf '\nOCR:\n'; cat "$OUT/ocr.txt"; fi
