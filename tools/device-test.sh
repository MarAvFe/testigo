#!/usr/bin/env bash
# On-phone check: install, record with the screen on, then off (locked), save, pull the clip and measure it.
# Needs: the phone on USB with USB debugging on, ffprobe, and adb (adb.exe from Windows works from WSL).
#   tools/device-test.sh [seconds_screen_on] [seconds_screen_off]      defaults: 40 40
# Prints the clip's length, resolution, fps and the longest gap between video frames, then PASS or FAIL.
set -uo pipefail
cd "$(dirname "$0")/.."
ON=${1:-40}; OFF=${2:-40}
PKG=app.testigo
APK=app/build/outputs/apk/debug/app-debug.apk

ADB=${ADB:-$(command -v adb.exe || command -v adb || ls /mnt/c/Users/*/AppData/Local/Microsoft/WinGet/Packages/Google.PlatformTools*/platform-tools/adb.exe 2>/dev/null | head -1)}
[ -n "$ADB" ] || { echo "FAIL: no adb (set ADB=)"; exit 1; }
win() { case "$ADB" in *.exe) wslpath -w "$1" ;; *) echo "$1" ;; esac; }
sh() { "$ADB" shell "$@" | tr -d '\r'; }

[ -f "$APK" ] || ./selftest.sh >/dev/null || { echo "FAIL: build"; exit 1; }
"$ADB" get-state >/dev/null 2>&1 || { echo "FAIL: no phone, or more than one device (plug in one, or set ANDROID_SERIAL)"; exit 1; }
# Other Android devices sit on this USB too (the LibreEcho): only ever install on something with a camera.
features=$(sh pm list features)   # read first: `grep -q` on a pipe under pipefail misreports
grep -q 'feature:android.hardware.camera' <<<"$features" || { echo "FAIL: the connected device has no camera; not a phone"; exit 1; }
echo "phone: $(sh getprop ro.product.manufacturer) $(sh getprop ro.product.model), Android $(sh getprop ro.build.version.release) (API $(sh getprop ro.build.version.sdk))"

"$ADB" install -r -g "$(win "$APK")" >/dev/null || { echo "FAIL: install"; exit 1; }
before=$(sh ls /sdcard/DCIM/Testigo 2>/dev/null | sort)
sh logcat -c
sh input keyevent KEYCODE_WAKEUP; sh wm dismiss-keyguard >/dev/null 2>&1
sh am start -W -n $PKG/.MainActivity >/dev/null
echo "recording: ${ON}s screen on"; sleep "$ON"
echo "recording: ${OFF}s screen off"; sh input keyevent KEYCODE_SLEEP; sleep "$OFF"
sh input keyevent KEYCODE_WAKEUP; sh wm dismiss-keyguard >/dev/null 2>&1; sleep 3
press=$(date +%s)
sh am start -n $PKG/.MainActivity -a app.testigo.SAVE >/dev/null
echo "saved at +$((ON + OFF + 3))s; waiting for the clip (up to 40 s: the piece recording at the tap must finish)"
clip=""
for _ in $(seq 1 40); do
  sleep 1
  clip=$(comm -13 <(echo "$before") <(sh ls /sdcard/DCIM/Testigo 2>/dev/null | sort) | tail -1)
  [ -n "$clip" ] && break
done
[ -n "$clip" ] || { echo "FAIL: no clip in DCIM/Testigo"; sh logcat -d -s Testigo | tail -20; exit 1; }
sleep 2 # let the gallery finish the file
out=$(mktemp -d)/"$clip"
"$ADB" pull "/sdcard/DCIM/Testigo/$clip" "$(win "$out")" >/dev/null || { echo "FAIL: pull"; exit 1; }
echo "clip: $clip ($(du -h "$out" | cut -f1)) after $(( $(date +%s) - press ))s"

read -r w h fps rot < <(ffprobe -v error -select_streams v:0 -show_entries stream=width,height,avg_frame_rate:stream_side_data=rotation \
  -of csv=p=0:nk=1 "$out" | tr ',\n' '  ')
dur=$(ffprobe -v error -show_entries format=duration -of csv=p=0 "$out")
audio=$(ffprobe -v error -select_streams a -show_entries stream=codec_name -of csv=p=0 "$out")
gap=$(ffprobe -v error -select_streams v:0 -show_entries packet=pts_time -of csv=p=0 "$out" | sort -g |
  awk 'NR>1 { d=$1-p; if (d>m) {m=d; at=$1} } { p=$1 } END { printf "%.3f s at %.1f s", m, at }')
errors=$(ffmpeg -v error -i "$out" -f null - 2>&1 | head -5)
echo "video: ${w}x${h} @ ${fps} fps, rotation ${rot:-none}; audio: ${audio:-none}; length ${dur%.*} s"
echo "longest frame gap: $gap   (expected one short gap per screen off/on: the camera session is rebuilt)"
[ -n "$errors" ] && echo "decode errors: $errors"
sh logcat -d -s Testigo | grep -E ' [EW] ' | tail -10

expect=$((ON + OFF))
verdict=PASS
awk -v d="$dur" -v e="$expect" 'BEGIN { exit !(d + 0 >= e - 5) }' || { echo "length ${dur} s is shorter than the ${expect} s recorded"; verdict=FAIL; }
[ -n "$errors" ] && verdict=FAIL
echo "$verdict (clip kept at $out)"
[ "$verdict" = PASS ]
