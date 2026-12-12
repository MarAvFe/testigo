# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow
[Semantic Versioning](https://semver.org/) (0.x while the project is young).

## [Unreleased]

### Changed
- Stop saves the buffer up to that moment, then shows a NOT RECORDING screen (camera view tinted yellow) with
  Start recording and My clips, instead of closing the app.

### Fixed
- Recording no longer stops at the first 15-second piece switch on phones whose encoder uses B-frames (Pixel 8a):
  Witness asks for H.264 Baseline profile.
- SAVE after a recording failure saves what the buffer still holds instead of doing nothing.

### Known issues
- Each piece switch (about every 9 s on a Pixel 8a) loses about 0.4 s of video while the recorder waits for a key
  frame.

### Added
- Rolling video buffer (2/5/10/20 min, default 5) at 1080p60 or 1080p30 that keeps recording with the screen locked
  or the app in the background.
- SAVE from the big button, the notification (lock screen too) or a volume key: one MP4 in `DCIM/Witness` covering
  the buffer before the tap, while recording continues.
- `selftest.sh` (unit tests, APK, manifest checks) and `tools/device-test.sh` (on-phone record/lock/save/measure).
