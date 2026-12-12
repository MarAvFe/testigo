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
