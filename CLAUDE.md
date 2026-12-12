# testigo

Project facts the code can't show. Keep it short; no code snippets or build order here (they go stale).

## What it is for

The owner (and anyone on foot at a protest or confrontation) needs a phone camera that always holds the last few
minutes and keeps them with one tap, without stopping. Dashcam apps do this but carry too many car features.
Success: screen locked for an hour, one tap, a single clip covering at least the last 5 minutes, recording still going.

## Non-negotiables

- Saving never stops or pauses recording. That is the product.
- The buffer can't grow past its length: pieces older than the buffer are deleted unless a save needs them.
- No INTERNET permission until upload is designed on purpose (the self-test enforces it): footage must not leave the
  phone by accident.
- minSdk 26: `setNextOutputFile` is what makes gapless pieces possible.
- `tools/device-test.sh` only installs on devices with a camera: the owner's LibreEcho is often on the same USB.

## Working here

- The launcher icon is generated: edit the grid in `tools/make-icon.py` and rerun it, never the XML it writes.
- Self-test: `./selftest.sh`. Run it before every commit; it must print `SELFTEST PASS`.
- Real-phone check: `tools/device-test.sh` (needs the owner's phone on USB).
- Decisions go in `docs/DECISIONS.md` (reading taken — reason — how to change).
- Spec and assumptions register: `PROJECT_SPEC.md`. Update a row when a test runs.
- On-screen text is Spanish by default (`values/`, *usted*) with English in `values-en/`; the self-test fails on a
  missing English string.
  Docs and everything internal are in English.
