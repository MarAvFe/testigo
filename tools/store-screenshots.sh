#!/usr/bin/env bash
# Take the F-Droid listing screenshots on a phone over USB, in Spanish and English:
#   1 recording (REC band), 2 the quality menu, 3 the NOT RECORDING screen.
# The camera view is in every shot: point the phone at something you are happy to publish.
# Writes fastlane/metadata/android/{es-ES,en-US}/images/phoneScreenshots/{1,2,3}.png. Each run saves one clip
# (Stop saves), which lands in DCIM/Testigo on the phone.
# Usage: tools/store-screenshots.sh [--yes]   (--yes skips the "point the camera" prompt)
set -euo pipefail
cd "$(dirname "$0")/.."

PKG=app.testigo
ADB=${ADB:-$(command -v adb.exe || command -v adb || ls /mnt/c/Users/*/AppData/Local/Microsoft/WinGet/Packages/Google.PlatformTools*/platform-tools/adb.exe 2>/dev/null | head -1)}
[ -n "$ADB" ] || { echo "no adb found"; exit 1; }
sh() { "$ADB" shell "$@" < /dev/null | tr -d '\r'; }
win() { if [[ "$ADB" == *.exe ]]; then wslpath -w "$1"; else echo "$1"; fi; }

# Other Android devices share this USB (a smart speaker): only touch something with a camera.
sh pm list features | grep -q 'feature:android.hardware.camera' || { echo "connected device has no camera"; exit 1; }
sh dumpsys window | grep -qE 'mDreamingLockscreen=true|isKeyguardShowing=true' && { echo "unlock the phone first"; exit 1; }

if [ "${1:-}" != "--yes" ]; then
  read -r -p "The camera view appears in the screenshots. Point it at something publishable, then press Enter. "
fi

tmp=$(mktemp -d)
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
  sh am start -n $PKG/.MainActivity >/dev/null
  sleep 10                      # camera up and a few seconds held, so the timer isn't at 0:00
  shot "$out/1.png"
  tap ".*▾"; sleep 2
  shot "$out/2.png"
  sh input keyevent KEYCODE_BACK; sleep 1
  tap "$stop"; sleep 7          # Stop saves first; wait for "Saved"
  shot "$out/3.png"
  echo "$dir: $(ls "$out" | tr '\n' ' ')"
done

sh cmd locale set-app-locales $PKG --locales es >/dev/null   # back to the owner's choice
sh rm -f /sdcard/testigo-ui.xml
rm -rf "$tmp"
