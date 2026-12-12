# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow
[Semantic Versioning](https://semver.org/) (0.x while the project is young).

## [Unreleased]

### Changed
- The save button now reads **CLIP**; in Spanish the stopped screen reads NO ESTÁ GRABANDO.
- New pixel-art icon: an orange camera on smoke and flames. The launcher shows **TestigoCam**.
- Renamed to **Testigo** (package `app.testigo`); clips go to `DCIM/Testigo`. Spanish is now the default
  language, English the translation.

### Changed
- Digital stabilization is off: the picture no longer zooms in when recording starts, and recording and the
  NOT RECORDING view frame the same. Optical stabilization stays on where the lens has it.
- While recording, a light yellow band across the top fifth of the screen reads "● Testigo REC".
- Stop saves the buffer up to that moment, then shows a NOT RECORDING screen (camera view tinted yellow) with
  Start recording and My clips, instead of closing the app.

### Added
- F-Droid listing in Spanish and English (`fastlane/`), a draft of F-Droid's metadata file, and
  `tools/store-screenshots.sh`. The self-test checks the listing is complete for the current version.
- Quality menu (tap the quality, e.g. "1080p60 ▾"): 1080p60, 1080p30, 720p30, 360p30, each with the space the
  current buffer takes at it, measured from what the phone really writes. Changing it while recording costs a
  short cut; a save that spans the change gives one clip per quality.
- Zoom by pinching the picture or with the slider on the right edge, down to the ultra-wide where the phone has
  one; remembered between uses.
- Front camera button (same short cut as a quality change).
- Spanish: the app follows the phone's language. The self-test fails if a text has no Spanish version.

### Fixed
- Opening the app twice quickly (seen behind the lock screen) started two recorders; the second threw the first
  off the camera and recording stopped.
- Recording no longer stops at the first 15-second piece switch on phones whose encoder uses B-frames (Pixel 8a):
  Testigo asks for H.264 Baseline profile.
- SAVE after a recording failure saves what the buffer still holds instead of doing nothing.

### Known issues
- Each piece switch (about every 9 s on a Pixel 8a) loses about 0.4 s of video while the recorder waits for a key
  frame.

### Added
- Rolling video buffer (2/5/10/20 min, default 5) at 1080p60 or 1080p30 that keeps recording with the screen locked
  or the app in the background.
- SAVE from the big button, the notification (lock screen too) or a volume key: one MP4 in `DCIM/Testigo` covering
  the buffer before the tap, while recording continues.
- `selftest.sh` (unit tests, APK, manifest checks) and `tools/device-test.sh` (on-phone record/lock/save/measure).
