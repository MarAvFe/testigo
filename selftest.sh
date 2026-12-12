#!/usr/bin/env bash
# One command that proves the build: unit tests for the pure logic, a debug APK, and checks on what the APK declares.
# Uses the local toolchain from tools/env.sh unless JAVA_HOME / ANDROID_HOME are already set (CI).
# The on-phone check (record, save, inspect the clip) is tools/device-test.sh: it needs a phone, so it is separate.
set -uo pipefail
cd "$(dirname "$0")"
. tools/env.sh
[ -f local.properties ] || printf 'sdk.dir=%s\n' "$ANDROID_HOME" > local.properties

fail() { echo "SELFTEST FAIL: $*"; exit 1; }

./gradlew -q --console=plain testDebugUnitTest assembleDebug || fail "gradle build or unit tests"
apk=app/build/outputs/apk/debug/app-debug.apk
[ -f "$apk" ] || fail "no APK at $apk"

aapt=$(ls -d "$ANDROID_HOME"/build-tools/*/aapt 2>/dev/null | sort -V | tail -1)
[ -n "$aapt" ] || fail "aapt not found in build-tools"
badging=$("$aapt" dump badging "$apk")
perms=$("$aapt" dump permissions "$apk")
manifest=$("$aapt" dump xmltree "$apk" AndroidManifest.xml)

grep -q "sdkVersion:'26'" <<<"$badging" || fail "minSdk is not 26"
for p in CAMERA RECORD_AUDIO FOREGROUND_SERVICE_CAMERA FOREGROUND_SERVICE_MICROPHONE WAKE_LOCK POST_NOTIFICATIONS; do
  grep -q "android.permission.$p'" <<<"$perms" || fail "missing permission $p"
done
# No network: the app must never be able to send footage anywhere by itself.
grep -q "android.permission.INTERNET'" <<<"$perms" && fail "INTERNET permission must not be declared"

# Every on-screen text exists in English too: Spanish is the default (values/), English the translation
# (values-en/), and Android silently falls back to Spanish for a missing one.
missing=$(python3 - <<'PY'
import re
def names(p, only_translatable):
    x = open(p, encoding="utf-8").read()
    return {m.group(1) for m in re.finditer(r'<string name="([^"]+)"([^>]*)>', x)
            if not (only_translatable and 'translatable="false"' in m.group(2))}
default = names("app/src/main/res/values/strings.xml", True)
en = names("app/src/main/res/values-en/strings.xml", False)
print(" ".join(sorted(default - en)))
PY
)
[ -z "$missing" ] || fail "strings missing in values-en: $missing"

# F-Droid listing: both languages have the texts, the short description fits, and this version has a changelog.
vc=$(grep -oE 'versionCode = [0-9]+' app/build.gradle.kts | grep -oE '[0-9]+')
for loc in es-ES en-US; do
  d=fastlane/metadata/android/$loc
  for f in title.txt short_description.txt full_description.txt changelogs/$vc.txt; do
    [ -s "$d/$f" ] || fail "F-Droid listing: $d/$f missing (versionCode $vc)"
  done
  n=$(python3 -c "import sys; print(len(open(sys.argv[1], encoding='utf-8').read().strip()))" "$d/short_description.txt")
  [ "$n" -le 80 ] || fail "F-Droid listing: $loc short description is $n chars (max 80)"
  n=$(python3 -c "import sys; print(len(open(sys.argv[1], encoding='utf-8').read().strip()))" "$d/changelogs/$vc.txt")
  [ "$n" -le 500 ] || fail "F-Droid listing: $loc changelog is $n chars (max 500)"
done
grep -q "versionCode: $vc" docs/fdroid/app.testigo.yml || fail "docs/fdroid/app.testigo.yml doesn't list versionCode $vc"
# camera|microphone = 0x40|0x80 = 0xc0
grep -q 'foregroundServiceType(0x01010599)=(type 0x11)0xc0' <<<"$manifest" || fail "service is not a camera+microphone foreground service"

tests=$(grep -ho 'tests="[0-9]*"' app/build/test-results/testDebugUnitTest/*.xml | grep -o '[0-9]*' | paste -sd+ | bc)
echo "SELFTEST PASS ($tests unit tests, APK $(du -k "$apk" | cut -f1) KB)"
