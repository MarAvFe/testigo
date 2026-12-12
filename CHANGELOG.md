# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow
[Semantic Versioning](https://semver.org/) (0.x while the project is young).

## [Unreleased]

## [0.1.0] - 2026-12-12

First release, as **TestigoCam** (package `app.testigo`). Spanish by default, English when the phone is in
English.

### Added
- Rolling video buffer of 2, 5, 10 or 20 minutes (default 5) that keeps recording with the screen locked or the
  app in the background.
- **CLIP** from the big button, the notification (lock screen too) or a volume key: one MP4 in `DCIM/Testigo`
  covering the buffer before the tap, while recording continues.
- Stop saves the buffer up to that moment, then shows a NOT RECORDING screen (camera view tinted yellow) with
  Start recording and My clips.
- While recording, a light yellow band across the top fifth of the screen reads "● Testigo REC".
- Quality menu (tap the quality, e.g. "1080p60 ▾"): 1080p60, 1080p30, 720p30, 360p30, each with the space the
  current buffer takes at it, measured from what the phone really writes. Changing it while recording costs a
  short cut; a clip that spans the change comes out as one file per quality.
- Zoom by pinching the picture or with the slider on the right edge, down to the ultra-wide where the phone has
  one; remembered between uses.
- Front camera button (same short cut as a quality change).
- Digital stabilization off, so recording and the NOT RECORDING view frame the same; optical stabilization
  stays on where the lens has it.
- If recording fails, CLIP still saves what the buffer holds.
- No internet permission: footage can't leave the phone through the app.
- Pixel-art icon: an orange camera on smoke and flames.
- F-Droid listing in Spanish and English (`fastlane/`), a draft of F-Droid's metadata file, and
  `tools/store-screenshots.sh`.
- `selftest.sh` (unit tests, APK, manifest, translation and listing checks) and `tools/device-test.sh`
  (on-phone record/lock/save/measure).

### Known issues
- Each piece switch (about every 9 s on a Pixel 8a) loses about 0.4 s of video while the recorder waits for a key
  frame.
