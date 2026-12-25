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

- **Switch:** `STUDIO_PROFILE=beta` (`studio/profile.py`, `is_beta()`); default is the owner profile. `mise run tilt:studio-beta` restarts the studio in beta (it writes `.tilt-inputs/studio-profile`, which `scripts/studio.sh serve` reads); `mise run tilt:studio-restart` always starts the owner profile again.
- **Password:** beta refuses to start unless `.tilt-inputs/beta-password` (git-ignored, at least 8 characters) holds a password; the login user is `beta`. The password is never printed. Gradio 6.33 `launch()` has no `show_api`, so beta uses `footer_links=[]` and `show_error=False`.
- **Hidden means not built:** `Feature.beta` defaults to `"hide"`; `registry.discover("beta")` drops every feature but `audio_review` before any UI or handler module is imported (every `features/*/feature.py` imports lazily), so the routes of hidden pages do not exist. The persona picker and "What the studio just did" panel are not built in beta.
- **Checked** on the running beta studio: no login 401 on `/config`, bad password refused, 9 handlers (all Review, none named), buttons only Review, Refresh, Save and next, Back, Skip, Approve for training, Withdraw approval; calls to `ui_distill_delete_models`, `ui_distill_start_train` and `ui_audio_prepare_phone` fail; `/gradio_api/file=` for `work/distill/models`, `work/ratings/...` and `rounds/` returned 403.
- **Test:** the stale `tests/test_registry.py` expected list now has the 16 features, and a new test checks that beta returns only `audio_review`. The test suite was not run (owner rule: build only).
- **Still open:** redaction of paths and the confirm-before-stop control (146/1.3), a rater name per rating row, and the Start page and step strip.


## 1.3 Redaction and protected actions, cited as 146/1.3

- **`studio/profile.py` `redact`/`redact_any`:** replaces the studio folder with `<studio>`, the repo with `<repo>`, the home folder with `~`, and anything under `models` with `<hidden>`. Every string the beta Review page returns goes through it, and each beta handler catches exceptions and returns a short redacted message.
- **Beta Review is a listener view** (the owner profile is unchanged except a new "Listeners" table): a welcome and a name box first (2 to 20 letters or numbers, kept in the session only); no round picker, no Refresh, no per-type summary, no Approve or Withdraw buttons and no approval line; audio has no download or share buttons (`gr.Audio(buttons=[])`); a thank-you when all clips are rated or skipped. Beta header reads "Jarvis voice workshop".
- **Per listener files:** a listener's ratings go to `work/ratings/<round>/ratings_<name>.jsonl` (row has `rater`), guarded by a lock per file, and a listener only reads their own file; the owner keeps `ratings.jsonl`. The owner view adds a "Listeners" table (name, clips rated, garbage count). `approve_round` still uses the owner's own ratings only.
- **Checked** in a browser on a running beta studio: login, welcome and name box, a bad name refused, a valid name opens "Clip 1 of 12" with no Approve, summary or download controls. No rating was saved.
- **Not reachable in beta, so not built:** the Stop-training confirm tick and the redacted "Recent" list (their pages and the right sidebar are not built in beta).
- **Open:** the listener still sees the 0 to 10 slider and the Usable/Garbage pair (146/1.7 simplifies them); skipped clips are remembered per session only.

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

## 1.11 Public beta link (Gradio share), cited as 146/1.11

- **Decided against (owner, 2026-12-25): not public.** A `share=True` link was built and removed again the same day: no `tilt:studio-beta-public`, no `STUDIO_SHARE`, no `studio-share` flag. The Studio stays on 127.0.0.1, in the owner profile or the beta profile (1.2), started by the Tilt dropdown (147/1.6). Reaching trusted listeners outside this Mac is a separate owner decision (LAN or a private tunnel).

## 1.12 Beta on the home network (shareable, not public), cited as 146/1.12

- The Studio dropdown in Tilt (on the `studio` resource, label `services`) now has four values: `owner`, `beta`, `beta-network`, `off`. `beta-network` is the beta workshop (Review page only, password from `.tilt-inputs/beta-password`) listening on the home network: `scripts/studio.sh beta network` writes `.tilt-inputs/studio-bind` (`network`), the `serve` step then sets `GRADIO_SERVER_NAME=0.0.0.0` (Gradio's "access over the network" way of sharing, from the sharing guide), and `scripts/service-set.sh` prints `http://<this Mac's Wi-Fi address>:7860`. Listeners must be on the same Wi-Fi. No Gradio share link, nothing leaves the home network; the earlier public-link task and code are gone (147/1.6).
- **Owner never on the network:** `app.py` refuses a non-loopback address unless the beta profile is on; the owner branch pins 127.0.0.1; `owner`, `beta` and `off` remove the flag.
- Like every Studio change from the dropdown, it is refused while a voice training runs. macOS may ask once to allow incoming connections for Python; the Mac's firewall setting is the owner's.
- **Not tested live:** switching restarts the Studio and opens it to the Wi-Fi, so it waits for the owner's word. Only `bash -n` and `py_compile` ran.
## 1.13 Live link switch on the studio-beta page, cited as 146/1.13

- On http://localhost:10897/r/studio-beta/overview a dropdown **Live public link** (`off` | `on`) with a **Set** button. `on` restarts the beta workshop with a public `https://<id>.gradio.live` link; `off` restarts it without. Both keep the home-network flag from 1.12 and are refused while a voice training runs. The link is printed in the button's output (and in `mise run tilt:logs studio`).
- **Where the env var lives:** Gradio's own `GRADIO_SHARE=True` (read by `launch()`), set only by `scripts/studio.sh serve` when the beta profile runs and `.tilt-inputs/studio-live` says `on` (written by the switch). It is **not** in `mise.toml` `[env]` or the Tiltfile: there it would reach every process, including the owner Studio. `serve` unsets any inherited `GRADIO_SHARE`, `app.py` refuses it outside the beta profile, and `owner`, `beta`, `beta-network`, `off` and `restart` clear the flag.
- **What it means:** the link is public; the beta password and the Review-only page are the protection; it lasts about a week; Gradio downloads its tunnel helper (`frpc`) the first time. Nothing was started during this change; only `bash -n` and `py_compile` ran, and the dropdown shows on the page's button list.
## 1.10 Old Voice lab and legacy settings removed, cited as 146/1.10

- **Removed with the owner's word (2026-12-26, "yes, delete both"):** the whole `features/voice/` page (the older voice-cloning lab: references, engine, trials, recording, dataset), its six test files `test_voice.py` and `test_voicelab_*.py`, the Bruno folder `bruno/api/voice/`, and the old local `reference/audition_settings.json` with the one-time migration (`recipes.migrate_legacy_settings`, `paths.LEGACY_AUDITION_SETTINGS_FILE`, its call in `run_startup_migrations`). `recipes/first.json` already existed, so nothing is lost.
- **Kept:** `core/voice.py` and the top-level `voice/` pipeline scripts (used by Audition, Rounds and Small voice), the Distill page (its "My own voice" path still reads `work/voice/recordings`, but nothing in the studio records there any more), and all data under `work/voice/` (about 3.5 GB, git-ignored, not touched).
- **Test:** `tests/test_registry.py` now expects 15 features. The test suite was not run (owner rule: build only). Test helpers in `tests/conftest.py` that only the removed tests used were left in place.
- **Docs:** `docs/handover/99-voice-lab.md` describes a page that no longer exists; it is history.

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
