# Plan 77: Persona Studio and persona packs

Plan 77 (owner decision, 2026-12-12) builds the Gradio Persona Studio (`tools/persona_studio/`) that makes persona packs, and the Android side that imports and plays them. The `mj` persona is Michael Jackson; every bundled asset needs an open licence and a credit.

**Pack contract (locked 2026-12-12):** `tools/persona_studio/schema/manifest.v2.json`. Stills 9:16 or 4:5 (WebP/PNG/JPG, at most 120 KB), animated WebP clips for six purposes (`wake_greeting`, `celebration_done`, `urgency_nudge`, `focus_rehearsal`, `calm_recovery`, `random_stage`; at most 480 px, 15 fps, 800 KB each), `.ogg` Opus audio bites (-16 LUFS, at most 80 KB), one optional open-licence `.ttf` (at most 150 KB). Bundled pack at most 5 MB zipped (8 MB hard cap for its APK footprint); SAF import at most 25 MB. Licences `CC0`, `PD`, `CC-BY-4.0`, `CC-BY-SA-4.0` may be bundled; `user-local` only on the phone.

Step 1 is the studio (built by a subagent in its own worktree); step 2 is the Android importer and the bundled starter pack.

## 77/1.1 Sources: Wikimedia Commons, Internet Archive and local files, credit and licence enforced

> IN PROGRESS

## 77/1.2 Schema validation and the pack limits

> IN PROGRESS

## 77/1.3 Media pipeline: stills, animated WebP clips, Opus audio bites

> IN PROGRESS

## 77/1.4 The Gradio app

> IN PROGRESS

## 77/1.5 Fixtures: eight bad zips and one good zip

> IN PROGRESS

## 77/1.6 Tests, `uv` environment and the mise and Tilt tasks

> IN PROGRESS

## 77/2.1 `PackValidator` in `:core-persona`

> IN PROGRESS

## 77/2.2 `PersonaPackStore` and unpacking into `filesDir/personas/<id>/`

> IN PROGRESS

## 77/2.3 Bundled `mj` starter pack loader

> IN PROGRESS

## 77/2.4 SAF `.zip` import launcher

> IN PROGRESS

## 77/2.5 Importer tests against the studio fixtures

> IN PROGRESS
