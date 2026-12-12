# Testigo: spec

Named Testigo by the owner (working names: Riotcorder, then Witness).

## The problem

You are on foot (a protest, a confrontation, anything that happens fast) and something worth keeping already
happened. Dashcam apps can do "loop and lock", but they are built for cars: many settings, segment lengths,
storage menus. Testigo is the same idea cut down to one job: it always holds the last few minutes, and one tap
keeps them.

**Success:** open the app, put the phone in a pocket or lock the screen, and an hour later one tap (in the app, on the
notification, or the volume key) saves a single video covering at least the last 5 minutes, while recording never
stops.

## The opinion

- **Recording starts when the app opens.** No record button to forget. Stop is in the notification and the app.
- **Saving never interrupts recording.** Like a GoPro HiLight: the clip is cut from the rolling buffer while the
  camera keeps going.
- **A saved clip covers the buffer before the tap and runs to the end of the piece being recorded at the tap** (up to
  15 s after it). The tail is free context, and it lets the clip be joined without re-encoding.
- **One setting: buffer length** (2, 5, 10 or 20 minutes; default 5). Video is 1080p at 60 fps when the phone can, else
  1080p30. No 4K.
- **The buffer can't fill the phone.** It holds only buffer-length minutes of pieces (5 min at 1080p60 ≈ 600 MB);
  older pieces are deleted as new ones finish. Saved clips are the only thing that grows, and they're the user's.
- **Screen off and other apps don't stop it.** A foreground service owns the camera and microphone.
- **No accounts, no network, no analytics.** Everything stays on the phone.
- **Android 8.0+ (API 26).** Needed for seamless piece switching and roughly 95% of phones in use run it.

## Out of scope (first version)

Upload off the phone (the obvious next step: a seized phone loses everything), hiding or disguising the app, audio-only
mode, front camera, iPhone, picking resolution or bitrate.

## How it works

- Camera2 sends frames to a `MediaRecorder` (H.264 + AAC in MP4). `setMaxFileSize` plus `setNextOutputFile` switch to
  a new ~15 s piece without stopping the encoder.
- A pure-Kotlin ledger (`core/SegmentLedger.kt`) tracks finished pieces, deletes ones older than the buffer, and pins
  the pieces a pending save needs.
- Save: the ledger pins the finished pieces that overlap the buffer, waits for the current piece to finish, then
  `ClipJoiner` copies all samples into one MP4 with `MediaExtractor`/`MediaMuxer` (no re-encode), offsetting
  timestamps so pieces follow each other, and writes it to `DCIM/Testigo`.
- The preview exists only while the app is on screen. When the screen locks or the app leaves, the camera session is
  rebuilt with the recorder as its only output (a preview nobody reads would stall the camera, recorder included).
  Each rebuild freezes the video for a fraction of a second; audio keeps going.
- A partial wake lock keeps the CPU awake with the screen off, so the piece switch is never late (a late switch
  would hit the size limit and stop the recorder).

## Build order

1. **Recording core** (this slice): service, camera, rolling pieces, save from app / notification / volume key,
   joiner, buffer setting. Unit tests for ledger, camera choice and join timing.
2. **Device check script**: install on the owner's phone over adb, record, save, pull the clip, and check length, fps
   and gaps with ffprobe.
3. Fix what the real phone shows (orientation, OEM battery killers, 60 fps support).
4. Upload to the owner's server (next version).

## Assumptions register

| Assumption | Status | Cheapest real test | If false |
|---|---|---|---|
| `setNextOutputFile` switches pieces with no frame gap | **false on Pixel 8a** (2026-12-12): with Baseline (see below) recording survives every switch, but each switch loses 0.33–0.48 s of video: the writer drops frames until the next key frame (`Skip non-key frame` in logcat), and MediaRecorder offers no key-frame interval or sync request | save a clip of a running stopwatch, check frame timestamps with ffprobe | overlap pieces, or record with MediaCodec + MediaMuxer ourselves |
| Pieces from one recorder have identical codec settings, so samples can be copied into one MP4 | **holds on Pixel 8a** (joined 8 pieces, one video + one audio stream, ffmpeg decodes with no errors) | play the joined clip; ffprobe shows one video + one audio stream, no errors | re-encode on save (slow) or save pieces as separate files |
| A foreground service of type camera+microphone keeps recording with the screen locked or the app in the background (Android 14+ rules) | **holds for 30 s on Pixel 8a, Android 17**; 2 min and 30 min still to test | record, lock the screen 2 min, save, check the clip covers it | keep a minimal activity on top / wake lock |
| Rebuilding the session when the app leaves or returns freezes video under half a second and never stops the recorder | **holds on Pixel 8a** (screen off at 30 s left no gap of its own above 50 ms; recorder kept running) | open/leave the app during recording, find the gap in frame timestamps | keep the preview in an offscreen GL texture the service drains (no rebuild) |
| Camera2 at 1080p60 into MediaRecorder works where AE lists a 60–60 range and the encoder reports 1080p60 | **holds on Pixel 8a** (1080p60 chosen; clip averages 57 fps) | run on the owner's phone, read the clip's fps | fall back to 30 fps (the code already does when either check fails) |
| The encoder's default H.264 stream can be split by `setNextOutputFile` | **false on Pixel 8a** (2026-12-12): its B-frames give the frame after a switch a negative timestamp, the writer fails with 0x10000064/-1007 and recording stops at the first switch | device-test | **done**: ask for Baseline profile (no B-frames) when an encoder offers it at the needed level; a lost piece no longer blocks saving what is held |
| The encoder keeps near the requested bitrate | **false on Pixel 8a** in Baseline: 16 Mbps asked, ~24 Mbps written, so pieces last ~9 s and a 5-min buffer needs ~0.9 GB instead of ~0.6 GB | read clip size / length after device-test | size pieces and the storage estimate from measured bytes per second, or lower the request |
| Some phone makers kill background services anyway (Xiaomi, Huawei, Samsung battery modes) | known risk | leave it recording 30 min screen-off on the owner's phone | ask for the battery-optimisation exemption; document per brand |
