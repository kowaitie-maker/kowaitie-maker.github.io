#!/usr/bin/env bash
# Smoke test on an Android emulator: installs the APK, shares text and opens an image with the app,
# taps Save, and checks the files landed in Download. Screenshots and UI dumps go to the output folder.
# Usage: smoke.sh <apk> <output-dir>
set -uo pipefail

APK="$1"
OUT="$2"
PKG=io.github.kowaitiemaker.filesaver
mkdir -p "$OUT"

fail() {
  echo "::error::$*"
  adb logcat -d > "$OUT/logcat.txt" 2>/dev/null
  exit 1
}

dump() {
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  adb shell cat /sdcard/ui.xml > "$OUT/ui.xml" 2>/dev/null
}

# wait_for <view id> [seconds]
wait_for() {
  local id="$1" tries="${2:-20}"
  for _ in $(seq 1 "$tries"); do
    dump
    grep -q "resource-id=\"$PKG:id/$id\"" "$OUT/ui.xml" && return 0
    sleep 1
  done
  return 1
}

# tap <view id>
tap() {
  local id="$1" bounds
  dump
  bounds=$(grep -o "resource-id=\"$PKG:id/$id\"[^>]*" "$OUT/ui.xml" | grep -o 'bounds="\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]"' | head -1)
  [ -n "$bounds" ] || fail "view '$id' is not on screen"
  read -r x1 y1 x2 y2 <<< "$(echo "$bounds" | grep -o '[0-9]\+' | tr '\n' ' ')"
  adb shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2))
}

shot() {
  sleep 1
  adb exec-out screencap -p > "$OUT/$1.png"
  dump
  cp "$OUT/ui.xml" "$OUT/$1.xml"
  echo "--- screen $1:"
  grep -o 'text="[^"]*"' "$OUT/ui.xml" | sed 's/^text="//; s/"$//' | grep -v '^$' | sed 's/^/    /'
  # A small copy in the log too, for reviewers who cannot download the artifact.
  local small="$OUT/$1.small.jpg"
  if command -v convert > /dev/null; then convert "$OUT/$1.png" -resize 40% -quality 75 "$small"; else small="$OUT/$1.png"; fi
  echo "::group::screenshot $1 (base64)"
  echo "SHOT-BEGIN $1"
  base64 -w 2000 "$small"
  echo "SHOT-END $1"
  echo "::endgroup::"
}

share_text() {
  adb shell am start -W -a android.intent.action.SEND -t text/plain \
    --es android.intent.extra.SUBJECT "'smoke note'" \
    --es android.intent.extra.TEXT "'hello from the smoke test'" \
    -n "$PKG/.SaveActivity" > /dev/null
}

adb shell input keyevent KEYCODE_WAKEUP
adb shell input keyevent 82
adb install -r "$APK" || fail "install failed"
adb logcat -c

echo "== 1. Home screen"
adb shell am start -W -n "$PKG/.MainActivity" > /dev/null || fail "could not start the app"
wait_for change_folder || fail "home screen did not show"
shot 01-home

echo "== 2. Share text and save it"
adb shell input keyevent KEYCODE_HOME
share_text
wait_for save || fail "save sheet did not show for shared text"
shot 02-share-text
tap save
wait_for done_name || fail "saving the text did not finish"
shot 03-text-saved
got=$(adb shell cat "'/sdcard/Download/smoke note.txt'" | tr -d '\r')
[ "$got" = "hello from the smoke test" ] || fail "saved text is wrong: '$got'"
echo "saved text OK"
tap finish
sleep 1

echo "== 3. Share the same text again: the copy gets a new name"
share_text
wait_for save || fail "save sheet did not show the second time"
tap save
wait_for done_name || fail "second save did not finish"
copies=$(adb shell ls /sdcard/Download/ | tr -d '\r' | grep -c '^smoke note')
echo "files named 'smoke note*': $copies"
[ "$copies" -ge 2 ] || fail "the second copy overwrote the first"
tap finish
sleep 1

echo "== 4. Open an image from the gallery's storage with the app"
python3 - "$OUT/sample.png" <<'PY'
import struct, sys, zlib
w = h = 320
rows = b"".join(b"\x00" + bytes(v for x in range(w) for v in ((x * 255) // w, (y * 255) // h, 170)) for y in range(h))
def chunk(t, d):
    return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xFFFFFFFF)
png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b"")
open(sys.argv[1], "wb").write(png)
PY
adb push "$OUT/sample.png" /sdcard/Pictures/sample-image.png > /dev/null
id=""
for _ in $(seq 1 15); do
  id=$(adb shell content query --uri content://media/external/images/media --projection _id:_display_name \
    | tr -d '\r' | grep 'sample-image.png' | grep -o '_id=[0-9]*' | head -1 | cut -d= -f2)
  [ -n "$id" ] && break
  adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Pictures/sample-image.png > /dev/null 2>&1
  sleep 1
done
[ -n "$id" ] || fail "the test image never showed up in MediaStore"
open_image() {
  local start
  start=$(adb shell am start -W -a android.intent.action.VIEW -t image/png -d "content://media/external/images/media/$id" \
    --grant-read-uri-permission -n "$PKG/.OpenWith" 2>&1)
  echo "$start" | grep -qi 'error\|exception' && fail "could not open the image with the app: $start"
}
open_image
wait_for save || fail "save sheet did not show for the image"
wait_for open_other 5 || fail "no 'open in another app' button when opened with Open with"
shot 04-open-image
tap save
wait_for done_name || fail "saving the image did not finish"
shot 05-image-saved
size=$(adb shell stat -c %s /sdcard/Download/sample-image.png | tr -d '\r')
want=$(stat -c %s "$OUT/sample.png")
[ "$size" = "$want" ] || fail "saved image has $size bytes, expected $want"
echo "saved image OK ($size bytes)"
tap finish
sleep 1

echo "== 5. 'Open in another app' hands the file on, without offering this app"
open_image
wait_for open_other || fail "no 'open in another app' button"
tap open_other
sleep 2
top=$(adb shell dumpsys activity activities | tr -d '\r' | grep -m1 'topResumedActivity')
echo "on top: $top"
echo "$top" | grep -q "$PKG" && fail "the app stayed on screen instead of handing the file on"
shot 06-open-elsewhere
grep -q 'حفظ في جهازي' "$OUT/ui.xml" && fail "the list of apps offered this app itself"
adb shell input keyevent KEYCODE_BACK
adb shell input keyevent KEYCODE_HOME

echo "== 6. The 'Open with' switch"
in_open_with() {
  adb shell cmd package query-activities --brief -a android.intent.action.VIEW -t audio/mpeg \
    -d content://media/external/audio/media/1 | tr -d '\r' | grep -q "$PKG"
}
in_open_with || fail "the app is not offered to open an mp3"
adb shell am start -W -n "$PKG/.MainActivity" > /dev/null
wait_for change_folder || fail "home screen did not show"
adb shell input swipe 540 1800 540 500 300
sleep 1
wait_for open_with_switch 5 || fail "no 'Open with' switch on the home screen"
grep -o "resource-id=\"$PKG:id/open_with_switch\"[^>]*" "$OUT/ui.xml" | grep -q 'checked="true"' || fail "the switch should start on"
tap open_with_switch
sleep 2
in_open_with && fail "the app is still offered to open an mp3 after turning the switch off"
echo "switched off: not offered for mp3"
shot 07-home-open-with-off
tap open_with_switch
sleep 2
in_open_with || fail "the app did not come back after turning the switch on"
echo "switched on again: offered for mp3"
adb shell input keyevent KEYCODE_HOME

echo "== 7. Dark mode"
adb shell cmd uimode night yes > /dev/null
adb shell am start -W -n "$PKG/.MainActivity" > /dev/null
wait_for change_folder || fail "home screen did not show in dark mode"
shot 08-home-dark
adb shell input keyevent KEYCODE_HOME
share_text
wait_for save || fail "save sheet did not show in dark mode"
shot 09-share-dark
tap cancel
adb shell cmd uimode night no > /dev/null

echo "== 8. No crashes"
adb logcat -d > "$OUT/logcat.txt"
if grep -A4 'FATAL EXCEPTION' "$OUT/logcat.txt" | grep -q "$PKG"; then
  grep -A20 'FATAL EXCEPTION' "$OUT/logcat.txt"
  fail "the app crashed"
fi
adb shell ls -l /sdcard/Download/
echo "All smoke checks passed"
