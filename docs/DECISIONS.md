# Decisions

Format: reading taken — reason — how to change.

## Setup (2026-12-12)
- **No template fits; skeleton from `single-file-web-tool`, web files removed** — the new-project skill has no Android template; its shared docs still apply — to change: nothing to undo, the web parts are gone.
- **Name Witness, package `app.witness`** (owner, 2026-12-12: "i love witness", from five offered; working name was Riotcorder) — says what it is without alarming anyone who glances at the screen; renamed before the first install, since a new id is a new app — to change: `applicationId`/`namespace` in `app/build.gradle.kts`, the package folders, `app_name`, the DCIM folder in `ClipStore`.
- **Native Kotlin, Camera2 + MediaRecorder, no AndroidX** — gapless pieces need `MediaRecorder.setNextOutputFile`, which CameraX doesn't expose; no libraries keeps the APK under 1 MB with nothing to update — to change: CameraX would mean a short gap at every piece switch.
- **minSdk 26 (Android 8.0)** — owner wanted 80%+ of phones; 26 is the lowest with `setNextOutputFile` and covers roughly 95% — to change: lower means a different recording design (two recorders overlapping).
- **1080p, 60 fps only when camera and encoder both confirm it, else 30; 16 / 10 Mbps** — owner: "defaults to 1080p and 60fps", no 4K — to change: `core/CameraChoice.kt`.
- **Pieces of ~15 s; a save covers buffer-before-tap plus the rest of the piece recording at the tap** — joining whole pieces needs no re-encoding, and the tail (≤15 s) is useful context; owner compared it to GoPro HiLights — to change: `SEGMENT_SECONDS` (shorter = shorter tail, more files).
- **Buffer choices 2/5/10/20 min, default 5** — owner needs "at least 5 min"; four fixed choices keep it one tap — to change: `Prefs.BUFFER_CHOICES`.
- **Preview only while the app is on screen; session rebuilt when it leaves or returns** — a preview surface nobody reads can stall the camera, recorder included — to change: drain the preview in an offscreen GL texture in the service (no freeze, more code).
- **Partial wake lock while recording** — with the screen off a late piece switch would hit the size limit and stop the recorder — to change: none advisable.
- **Orientation fixed at start from the accelerometer; UI locked to portrait** — `setOrientationHint` can't change mid-recording; holding the phone sideways when opening gives a landscape video — to change: restart recording on rotation (a gap) or rotate on save (re-encode).
- **Pieces left over from a crash are deleted when the service starts** — they are old buffer that would have expired anyway — to change: join them into a "recovered" clip in `RecorderService.onCreate`.
- **Mono AAC 128 kbps, 48 kHz from the camcorder mic** — speech clarity over stereo; widest device support — to change: `CameraRecorder.buildRecorder`.
- **Volume keys save only while the app is open** — catching them with the screen off needs a media session or accessibility service — to change: add a MediaSession that claims the volume keys while recording.
- **H.264 Baseline profile when the encoder offers it at the needed level** — on the Pixel 8a the default stream has B-frames, and the frame after a piece switch got a negative timestamp that stopped recording; Baseline has none, costs some compression (and the Pixel 8a overshoots the bitrate in it) — to change: `CameraRecorder.buildRecorder` / `avcLevelFor`; Main profile only with a different switch (e.g. MediaCodec + MediaMuxer of our own).
- **A piece the recorder can't close is deleted; SAVE while stopped saves the held pieces at once** — a broken piece would make the whole join fail — to change: `RecorderService.onSegmentLost` / `save`.
- **Stop saves first, then the app stays open on a yellow NOT RECORDING screen** (owner, 2026-12-12: "app shouldn't close… strong yellow filter… stop saves to that point") — the live view stays on, tinted, so the state is obvious at a glance; the notification's Stop saves too — to change: `RecorderService.stopRecording` (the save) and `MainActivity.showIdle` (the screen).
- **My clips opens DCIM/Witness in the Files app, else the video gallery** — Android has no standard "open this folder" intent; the Files (DocumentsUI) folder link works on Pixel and most phones — to change: `MainActivity.openClips`.
- **The NOT RECORDING view opens the camera itself, only while the screen is visible and the recorder has let go** — two openers would throw the recorder off the camera — to change: `PreviewCamera`, `MainActivity.tick`.
