# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow
[Semantic Versioning](https://semver.org/) (0.x while the project is young).

## [Unreleased]

### Added
- Rolling video buffer (2/5/10/20 min, default 5) at 1080p60 or 1080p30 that keeps recording with the screen locked
  or the app in the background.
- SAVE from the big button, the notification (lock screen too) or a volume key: one MP4 in `DCIM/Riotcorder` covering
  the buffer before the tap, while recording continues.
- `selftest.sh` (unit tests, APK, manifest checks) and `tools/device-test.sh` (on-phone record/lock/save/measure).
