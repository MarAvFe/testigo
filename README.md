# Riotcorder

**An Android camera that always holds the last few minutes. Tap SAVE and they're kept as one video, while it keeps
recording.** Built for being on foot when something happens fast: open it, lock the screen or put the phone away, and
save the moment after it happened.

<!-- Screenshot: add docs/screenshots/main.jpg after the first run on a real phone. -->

## Use

1. Open Riotcorder. It asks for the camera, microphone and notifications once, then starts recording by itself.
2. Lock the screen, switch apps, or pocket the phone: it keeps recording. A notification shows it's running.
3. When something happens, tap **SAVE**: on the big button, on the notification (works from the lock screen), or with
   a volume key while the app is open. Recording doesn't stop.
4. The clip appears in your gallery under **DCIM/Riotcorder** a few seconds later. It covers the buffer before your tap
   and runs up to 15 seconds after it.

| Control | What it does |
|---|---|
| SAVE (button, notification, volume key) | keeps the last 2 / 5 / 10 / 20 minutes as one video |
| 2 · 5 · 10 · 20 min | how much the buffer holds (default 5) |
| Stop | ends recording and closes the app |

Video is 1080p at 60 fps where the phone supports it, otherwise 1080p at 30. A 5-minute buffer uses about 650 MB
while recording; older footage is deleted as it ages out, so it never fills the phone. Saved clips stay until you
delete them. The app has no internet permission: nothing leaves the phone.

Works on Android 8.0 and newer.

## Licence

MIT, see [LICENSE](LICENSE). How it was made: [PROMPT.md](PROMPT.md). Building it: [DEVELOPING.md](DEVELOPING.md).
