#!/usr/bin/env bash
# Take the F-Droid listing screenshots on a phone over USB, in Spanish and English:
#   1 recording (REC band), 2 the quality menu, 3 the NOT RECORDING screen.
# The camera view is in every shot: point the phone at something you are happy to publish.
# Writes fastlane/metadata/android/{es-ES,en-US}/images/phoneScreenshots/{1,2,3}.png. Each run saves one clip
# (Stop saves), which lands in DCIM/Testigo on the phone.
# Usage: tools/store-screenshots.sh [--yes] [--background photo.jpg [--focus 0.5]]
#   --yes         skip the "point the camera" prompt
#   --background  show this photo instead of the camera view (debug builds only; the photo stays out of the APK and
#                 is deleted from the phone afterwards); --focus picks the crop, 0 = left edge, 1 = right edge
# The shots use 1080p60, 1.0x zoom, the back camera and a 5-minute buffer; the app's own settings are put back after.
set -euo pipefail
cd "$(dirname "$0")/.."

PKG=app.testigo
ADB=${ADB:-$(command -v adb.exe || command -v adb || ls /mnt/c/Users/*/AppData/Local/Microsoft/WinGet/Packages/Google.PlatformTools*/platform-tools/adb.exe 2>/dev/null | head -1)}
[ -n "$ADB" ] || { echo "no adb found"; exit 1; }
sh() { "$ADB" shell "$@" < /dev/null | tr -d '\r'; }
win() { if [[ "$ADB" == *.exe ]]; then wslpath -w "$1"; else echo "$1"; fi; }

# Other Android devices share this USB (a smart speaker): only touch something with a camera.
features=$(sh pm list features)   # read first: `grep -q` on a pipe under pipefail misreports
grep -q 'feature:android.hardware.camera' <<<"$features" || { echo "connected device has no camera"; exit 1; }
win_state=$(sh dumpsys window)
grep -qE 'mDreamingLockscreen=true|isKeyguardShowing=true' <<<"$win_state" && { echo "unlock the phone first"; exit 1; }

yes=0; bg=""; focus=0.5
while [ $# -gt 0 ]; do
  case "$1" in
    --yes) yes=1 ;;
    --background) bg=$2; shift ;;
    --focus) focus=$2; shift ;;
    *) echo "unknown option $1"; exit 1 ;;
  esac
  shift
done
[ -z "$bg" ] || [ -s "$bg" ] || { echo "no such photo: $bg"; exit 1; }
if [ $yes = 0 ] && [ -z "$bg" ]; then
  read -r -p "The camera view appears in the screenshots. Point it at something publishable, then press Enter. "
fi

# Do Not Disturb (total silence) for the run: a message notification popping up over the app ended up in a
# screenshot once. The owner's own mode is put back at the end.
zen=$(sh settings get global zen_mode)
sh cmd notification set_dnd none >/dev/null

# Settings for the shots; the owner's own are saved here and put back at the end, whatever happens.
sh am force-stop $PKG
saved_prefs=$(sh run-as $PKG cat shared_prefs/testigo.xml 2>/dev/null || true)
overshoot=$(grep -oE 'name="overshoot" value="[0-9.]+"' <<<"$saved_prefs" | grep -oE '[0-9.]+"$' | tr -d '"' || true)
restore() {
  sh am force-stop $PKG
  if [ -n "$saved_prefs" ]; then
    printf '%s\n' "$saved_prefs" > "$tmp/prefs.xml"
    "$ADB" push "$(win "$tmp/prefs.xml")" /data/local/tmp/testigo-prefs.xml >/dev/null
    sh run-as $PKG cp /data/local/tmp/testigo-prefs.xml shared_prefs/testigo.xml
  else
    sh run-as $PKG rm -f shared_prefs/testigo.xml
  fi
  sh run-as $PKG rm -f files/demo-background.jpg
  sh rm -f /data/local/tmp/testigo-prefs.xml /data/local/tmp/testigo-demo.jpg /sdcard/testigo-ui.xml
  sh cmd locale set-app-locales $PKG --locales es >/dev/null   # the owner's choice
  case "$zen" in 1) z=priority ;; 2) z=none ;; 3) z=alarms ;; *) z=off ;; esac
  sh cmd notification set_dnd $z >/dev/null
  rm -rf "$tmp"
}
tmp=$(mktemp -d)
trap restore EXIT
cat > "$tmp/demo.xml" <<XML
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <int name="buffer_minutes" value="5" />
    <string name="quality">1080p60</string>
    <float name="zoom" value="1.0" />
    <boolean name="front" value="false" />
    <float name="overshoot" value="${overshoot:-1.5}" />
</map>
XML
"$ADB" push "$(win "$tmp/demo.xml")" /data/local/tmp/testigo-prefs.xml >/dev/null
sh run-as $PKG mkdir -p shared_prefs files
sh run-as $PKG cp /data/local/tmp/testigo-prefs.xml shared_prefs/testigo.xml
start_extra=""
if [ -n "$bg" ]; then
  "$ADB" push "$(win "$(realpath "$bg")")" /data/local/tmp/testigo-demo.jpg >/dev/null
  sh run-as $PKG cp /data/local/tmp/testigo-demo.jpg files/demo-background.jpg
  start_extra="--ez demo_background true --ef demo_focus $focus"
fi

ui() { sh uiautomator dump /sdcard/testigo-ui.xml >/dev/null; sh cat /sdcard/testigo-ui.xml > "$tmp/ui.xml"; }
# Tap the first on-screen element whose whole text matches the regex $1 (case-insensitive): a plain "Stop"
# would also hit the hint "Recording never stops".
tap() {
  ui
  local xy
  xy=$(python3 - "$tmp/ui.xml" "$1" <<'PY'
import re, sys, html
x = open(sys.argv[1], encoding="utf-8").read()
for m in re.finditer(r'<node [^>]*?text="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x):
    if re.fullmatch(sys.argv[2], html.unescape(m.group(1)), re.I):
        a, b, c, d = map(int, m.groups()[1:]); print((a + c) // 2, (b + d) // 2); break
PY
)
  [ -n "$xy" ] || { echo "not on screen: $1"; exit 1; }
  sh input tap $xy
}
shot() { "$ADB" exec-out screencap -p > "$1"; }

for pair in "es:es-ES:Detener" "en:en-US:Stop"; do
  IFS=: read -r lang dir stop <<<"$pair"
  out=fastlane/metadata/android/$dir/images/phoneScreenshots
  mkdir -p "$out"
  sh cmd locale set-app-locales $PKG --locales "$lang" >/dev/null
  sh am force-stop $PKG
  sh am start -n $PKG/.MainActivity $start_extra >/dev/null
  sleep 10                      # camera up and a few seconds held, so the timer isn't at 0:00
  shot "$out/1.png"
  tap ".*▾"; sleep 2
  shot "$out/2.png"
  sh input keyevent KEYCODE_BACK; sleep 1
  tap "$stop"; sleep 7          # Stop saves first; wait for "Saved"
  shot "$out/3.png"
  echo "$dir: $(ls "$out" | tr '\n' ' ')"
done

