# Testigo

<img src="fastlane/metadata/android/en-US/images/icon.png" width="96" align="right" alt="TestigoCam icon: a pixel-art camera on smoke and flames">

**An Android camera that always holds the last few minutes. Tap CLIP and they're kept as one video, while it keeps
recording.** Built for being on foot when something happens fast: open it, lock the screen or put the phone away, and
save the moment after it happened.

<img src="fastlane/metadata/android/es-ES/images/phoneScreenshots/2.png" width="300" alt="TestigoCam recording, with the quality menu open: 1080p60, 1080p30, 720p30 and 360p30, each with the space it takes">

<!-- Screenshots: fastlane/metadata/android/*/images/phoneScreenshots, taken with tools/store-screenshots.sh. -->

## Use

1. Open **TestigoCam**. It asks for the camera, microphone and notifications once, then starts recording by itself.
2. Lock the screen, switch apps, or pocket the phone: it keeps recording. A notification shows it's running.
3. When something happens, tap **CLIP**: on the big button, on the notification (works from the lock screen), or with
   a volume key while the app is open. Recording doesn't stop.
4. The clip appears in your gallery under **DCIM/Testigo** a few seconds later. It covers the buffer before your tap
   and runs up to 15 seconds after it.

| Control | What it does |
|---|---|
| CLIP (button, notification, volume key) | keeps the last 2 / 5 / 10 / 20 minutes as one video |
| 2 · 5 · 10 · 20 min | how much the buffer holds (default 5) |
| Stop | saves what was recorded up to then and shows the yellow NOT RECORDING screen |
| 1080p60 ▾ | quality: 1080p60, 1080p30, 720p30, 360p30, each with the space it takes |
| ⇄ Front / Back | switch camera (a short cut in the recording) |
| Pinch or side slider | zoom, below 1× on phones with an ultra-wide lens |

Video is 1080p at 60 fps where the phone supports it, otherwise 1080p at 30. A 5-minute buffer at 1080p60 takes
about 1 GB on a Pixel 8a (the quality menu shows the figure for your phone); older footage is deleted as it ages
out, so it never fills the phone. Saved clips stay until you
delete them. The app has no internet permission: nothing leaves the phone.

The app is in Spanish and English and follows the phone's language (Android 13+: Settings → Apps → TestigoCam →
Language). Works on Android 8.0 and newer.

Before recording other people, check what the law allows where you are.

## Licence

MIT, see [LICENSE](LICENSE). How it was made: [PROMPT.md](PROMPT.md). Building it: [DEVELOPING.md](DEVELOPING.md).
