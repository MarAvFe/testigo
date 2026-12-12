# Developing Riotcorder

Native Android in Kotlin, no libraries beyond the platform. Design and open questions: [PROJECT_SPEC.md](PROJECT_SPEC.md).

## Layout

- `app/src/main/java/app/riotcorder/core/`: pure Kotlin (no Android types), unit-tested: the rolling-buffer ledger,
  camera/bitrate choice, join timing.
- `CameraRecorder.kt`: Camera2 into one `MediaRecorder` that switches to a new ~15 s piece without stopping.
- `RecorderService.kt`: foreground service (camera + microphone) that owns recording, the ledger and saves.
- `ClipJoiner.kt` / `ClipStore.kt`: copy pieces into one MP4 (no re-encode) and publish it to `DCIM/Riotcorder`.
- `MainActivity.kt`: the one screen, built in code (no XML layouts).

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

Batch changes under `[Unreleased]` in `CHANGELOG.md`; cut a version with the `release` skill. Release signing is not
set up yet (debug APK only).
