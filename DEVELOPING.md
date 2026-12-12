# Developing Testigo

Native Android in Kotlin, no libraries beyond the platform. Design and open questions: [PROJECT_SPEC.md](PROJECT_SPEC.md).

## Layout

- `app/src/main/java/app/testigo/core/`: pure Kotlin (no Android types), unit-tested: the rolling-buffer ledger,
  camera/bitrate choice, join timing.
- `CameraRecorder.kt`: Camera2 into one `MediaRecorder` that switches to a new ~15 s piece without stopping.
- `RecorderService.kt`: foreground service (camera + microphone) that owns recording, the ledger and saves.
- `ClipJoiner.kt` / `ClipStore.kt`: copy pieces into one MP4 (no re-encode) and publish it to `DCIM/Testigo`.
- `MainActivity.kt`: the one screen, built in code (no XML layouts).
- `CameraTuning.kt` / `PreviewCamera.kt`: zoom, stabilization and camera choice shared by recording and the
  NOT RECORDING view.
- `tools/make-icon.py`: draws the launcher icon from a pixel grid and writes the vector XML and the 512 px PNG.

## Toolchain

`tools/env.sh` points at a local JDK 17, Android SDK and Gradle in `~/.local/share/android-toolchain` (set up once,
about 1 GB). `JAVA_HOME` / `ANDROID_HOME` already set in the environment win, which is how CI runs.

## Checks

```
./selftest.sh            # unit tests + debug APK + manifest checks; prints SELFTEST PASS
tools/device-test.sh     # on a phone over USB: record 40 s screen on + 40 s locked, save, pull and measure the clip
```

`device-test.sh` refuses devices without a camera (other Android gadgets share this USB). It uses `adb.exe` from
Windows when run in WSL. Install by hand: `adb install -r -g app/build/outputs/apk/debug/app-debug.apk`.

## Release

Batch changes under `[Unreleased]` in `CHANGELOG.md`; cut a version with the `release` skill.

### Releasing on F-Droid

F-Droid builds the app from this repository and signs it with its own key, so there is no release key here.
The listing (titles, descriptions, changelogs, icon, screenshots) lives in `fastlane/metadata/android/{es-ES,en-US}`;
F-Droid reads it from the tagged commit. The self-test checks it is complete for the current `versionCode`.

For each version:
1. Bump `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Write `fastlane/metadata/android/{es-ES,en-US}/changelogs/<versionCode>.txt` (≤500 characters).
3. `./selftest.sh`, then tag `v<versionName>` and push the tag. With `UpdateCheckMode: Tags`, F-Droid picks up
   later tags by itself once the app is listed.

Screenshots: `tools/store-screenshots.sh` on an unlocked phone over USB. The camera view is in every shot.

First submission (once): fork https://gitlab.com/fdroid/fdroiddata, add `docs/fdroid/app.testigo.yml` as
`metadata/app.testigo.yml`, check it with `fdroid lint app.testigo` / `fdroid build app.testigo` if fdroidserver
is at hand, and open a merge request. Review takes weeks.
