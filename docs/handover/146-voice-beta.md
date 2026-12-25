# 146 Voice workshop for beta users

Plan written 2026-12-26 from the owner's request: one studio, trimmed to the voice workshop, with a Simple view for normal users and an Advanced view for ML/DL engineers, safe to give to trusted beta users. Design by the `gradio-ux-ml-trainer` agent; nothing here is built until its placeholder is finished.

## Decisions taken in the design

- Beta is a **profile** (`STUDIO_PROFILE=beta`, default `owner`). In beta, hidden features are **never built and never registered**, so their `ui_*` routes and `gr.api` endpoints do not exist; hiding a button is not enough (75 named routes today).
- Beta never shows model names, model folders, downloads, delete, restart or process buttons; teacher voices appear as aliases; every shown log, result and error is redacted (`<studio>/...`).
- Voice workshop, eight numbered steps with a "where am I" strip: 1 Teacher voice, 2 Lines, 3 Make clips, 4 Review clips, 5 Train, 6 Pick the best, 7 Hear it, 8 Send to phone; plus a Start page. Each step: audio first, one question, one button, with an Advanced fold for engineers.
- Nothing is deleted. Non-voice pages are hidden in beta and parked.
- Handover 112 was taken, so this page is 146.

## Decisions from the ordinary-person check (2026-12-26)

An agent playing a busy non-technical person read the planned screens in plain words. Decided from it (wording and flow only):

- **Simple view shows only the steps a listener does**: 4 Review clips, 6 Pick the best, 7 Hear it. Steps 1, 2, 3, 5 and 8 are for the owner and engineers (Advanced view); the others appear greyed or hidden, never as a wall of eight steps.
- **One question per clip**: "Could you understand every word?" with Clear, Mostly, Not clear. The Usable/Not usable choice is dropped as a second question: Clear and Mostly keep the clip, Not clear drops it. The reason tick-list is optional and appears only after Not clear.
- **No jargon in the listener view**: "Approve for training" becomes the owner's own button; a listener sees "Done, send my ratings". "Teacher voice" and "train" stay out of the listener screens. "Send to phone" says whose phone ("the owner's phone build").
- **Looked after**: a progress count ("5 of 12"), autosave and resume ("come back any time"), replay, "I couldn't hear it", Skip, a one-line "about 10 minutes" at the start, a short note on headphones and a quiet room, a thank-you at the end, and "your 12 ratings led to ..." afterwards.
- **Trust**: say plainly that there are no right answers, that nobody is checking the listener, that ratings change what the voice learns, and who sees the answers (the owner only).
- **Advanced stays closed** for normal users and is never mixed into the steps they use; "I'm an engineer" is a small line under Begin.

## 1.1 Placeholders for 146/1.2 to 1.9, cited as 146/1.1

- This page.

## 1.2 Profile switch and hide pages, cited as 146/1.2

> IN PROGRESS

`Feature.beta` (`show`, `readonly`, `hide`), `registry.discover(profile)`, `studio/profile.py`, flags on every feature, a `tilt:studio-beta` task, a password gate, and the stale `EXPECTED` list in `tests/test_registry.py` (owner approval needed to edit a test).

## 1.3 Redaction and protected actions, cited as 146/1.3

> IN PROGRESS

`redact`, no downloads in beta, Stop training behind a confirm tick, a redacted "Recent" list.

## 1.4 Step strip, sidebar order and names, cited as 146/1.4

> IN PROGRESS

## 1.5 Start page and the Simple or Advanced toggle, cited as 146/1.5

> IN PROGRESS

## 1.6 Step pages 2, 3, 5, 7 and 8 as thin wrappers over the existing blocks, cited as 146/1.6

> IN PROGRESS

## 1.7 Step 4 Review answers: Clear, Mostly, Not clear, cited as 146/1.7

> IN PROGRESS

One question per clip (see the decisions above), a progress count, autosave and resume, replay, "I couldn't hear it" and Skip, and a rater name per row. Stored clarity stays 0 to 10 (10, 5, 0) so older ratings still read; owner approval needed because it changes what a rating means.

## 1.8 Step 1 Teacher voice with aliases, cited as 146/1.8

> IN PROGRESS

## 1.9 Step 6 Pick the best (blind A/B of checkpoints) and automatic clip checks, cited as 146/1.9

> IN PROGRESS

Needs its own plan; until then step 6 is a plain "choose the best epoch" dropdown for engineers.

## 9.1F Assets: a folder-backed library with provenance, cited as 146/9.1F

> FUTURE DRAFT

Replace the in-memory workbench (`shell.py` `bench = gr.State([])`) with one folder per asset and a `provenance.json` (credit, licence, URL all required); previews as files, not base64.

## 9.2F Pictures and loops: one Picture page, cited as 146/9.2F

> FUTURE DRAFT

Drag-the-box face selector, one preview of both folds, one "Make it breathe" button; merge Media and Fit and Loop; fix the Save call that passes `fl_purpose` twice (`fit_loop/ui.py:57`) first.

## 9.3F Persona view: name, colours, tone lines, cited as 146/9.3F

> FUTURE DRAFT

Colour pickers and plain fields instead of raw JSON; draft and undo; a read-only list of what the pack holds.

## 9.4F Pack, manifest and export as one Pack page, cited as 146/9.4F

> FUTURE DRAFT

A checklist and one "Build pack" button; keep builds in a git-ignored `work/export/` list, not the temp folder.
