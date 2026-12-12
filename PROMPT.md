# How this project was made

An AI coding agent (Claude, in Claude Code) built this project from the prompt below. Section 1 is the
**bootstrap prompt**, unedited, with any clarifying questions and their answers. Section 2 lists the
**follow-up directions** that changed scope or direction. Small fixes are left out.

---

## 1. Bootstrap prompt

The idea started as a pitch, then came back after trying existing apps:

> let me pitch an idea to you, but push back hard, there is no way this thing does not exist: Loop-corder, a mobile app that loop records an amount (1m,5m,20m) and starts overwriting itself when the device runs out of storage. Allowing for hours long recording and the user can click "save" for the actual last 2 or 5 relevant minutes to be stored.

> none of the recording apps worked for me. clipback is exactly what I want but I need larger buffer at least 5 min

> we might build it.

> droid dashcam is the closest. it's a bit complicated but it works. I cap at 512MB and it records 1-120 minute segments. i wanted something simpler. literally a "protest camera" that is suited for this need. dashcam has many features use less by foot. cutting a fish with a sword style

**Clarifying questions:**

| Question | Answer |
|---|---|
| Which phone and Android version? | (not answered yet) |
| Screen-off recording needed from day one? | "screen off is important, user should be able to block the screen or leave app and keep recording" |
| OK to download ~2–3 GB of Java/Android build tools? | "it's ok to download" |
| (unprompted) | "when saving it doesn't end or stop at all, just records the clip and keeps rolling. a little bit hiow gopro hilights work. It doesn't need 4k, it defaults to 1080p and 60fps. let's call it something riot corder? give me 5 ideas, it should work for old to newer androids. covering at least 80% of devices (I think there was a trheshold for api)." |

## 2. Follow-up directions

- 2026-12-12 — "i love witness": renamed from Riotcorder.
- 2026-12-12 — first slice built: recording core, saves, buffer setting; waiting for the owner's phone to test.
- 2026-12-12 — "when pressing stop. app shouldn't close, instead apply a strong yellow filter on the camera and print large "not recording". and offer 2 buttons: start recording and files or recording or something friendly that opens the folder with the previous files. also stop (if not obvious) saves to that point."
- 2026-12-12 — "the camera perspective looks weird, kind of zoomed in… user should be able to zoom on demand by pinching or with a vertical slider. also tapping 1080p60 should open a dropdown (still keep recording) with 360p30, 720p30 and 1080p30… in parenthesis on the selection prints the (300MB) if that's what the current value (5min) will take."
- 2026-12-12 — "add a front-camera button. also i18n the app with spanish. and when recording, a transparent banner with yellow of about 20% the screen on top shows "Witness REC" when active."
- 2026-12-12 — "0.5s lost of a video is ok… statistics are on our side that those won't be the most important 0.5s of the event" (gap at piece switches accepted).
- 2026-12-12 — "go with f-droid, let's switch to spanish first then. the app name is Testigo now. app.testigo likely does not exist": renamed from Witness, Spanish default, F-Droid as the store.
- 2026-12-12 — "The installed app name should be TestigoCam, but package remains testigo. so it's easy to find. Let's also create a logo in the style of riot civl unrest. the logo is a camera."
- 2026-12-12 — "https://github.com/MarAvFe/testigo is public now, you can upload there."
