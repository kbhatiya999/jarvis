# Plan 102: Persona Studio as one flow

The Studio is to read as one sequence (pack, sources, pictures and clips, voice and sound, words and look, review, ship), with every step's outputs playable and zipping optional. Designed 2026-12-17 by the `gradio-ux-and-architect` agent. Built so far: 102/1.1 and 102/1.3. The rest are future drafts.

## 1.1 The pack task no longer wipes or downgrades a persona, cited as 102/1.1

`api_prepare` (`tools/persona_studio/features/media/api.py`) used to delete the `-local` working copy before rebuilding it, so `tilt:studio-pack` wiped `mj-local`. An existing copy (one with a `persona.json`) is now kept as it is, so it no longer picks up later changes to the base persona's words. An asset replaced with different bytes is first copied to the studio's git-ignored work folder under backup, by `tools/persona_studio/studio/packlog.py`. `api_export` only ever raises a pack's version, and `tools/persona_studio/bruno/environments/local.bru` sends 0 (keep). The pack flow still fetches its own stills, which can replace same-named ones; the backup is how to get them back. Test: `tools/persona_studio/tests/test_keep.py`.

## 1.3 Pack work is written to the file ledger, cited as 102/1.3

Imports, processed media, Fit and Loop saves, words saves and pack exports are now recorded, so "What the studio just did" shows work done through the API and the tilt tasks, not only voice and distill. Test: `tools/persona_studio/tests/test_keep.py`.

## 1.6 See what is inside a pack, cited as 102/1.6

The **Pack contents** tab (`tools/persona_studio/features/contents`) shows the folder of the persona picked in Working on as a tree: size, kind, purpose, licence, AI-made, files that `persona.json` does not list, and listed files that are missing. Below it is a tree of the app's zip for that persona, each file compared by size with the folder. Pick a file to see it (folded and unfolded frames), play it or read it. Removing files from here is not built. Test: `tools/persona_studio/tests/test_contents.py`.

`mise run tilt:studio-restart` stops and starts the Tilt studio service so it loads changed code. It fails, and says so, when a Studio that Tilt did not start holds port 7860.

## 1.7 No processes left behind, and a tab to see them, cited as 102/1.7

- **Only Tilt runs the Studio.** The `studio` resource sets `STUDIO_VIA_TILT`; `app.py` and `scripts/studio.sh serve` refuse without it. The `studio:dev` task is gone.
- **Nothing outlives it.** Each Studio marks its environment with `PERSONA_STUDIO_OWNER`, which everything it starts inherits. `serve` ends every marked process of an earlier Studio before starting and again when it exits. This includes a voice training run.
- **Tasks:** `tilt:studio`, `tilt:studio-restart`, `tilt:studio-stop`.
- **Processes tab** (`features/processes`, logic in `core/processes.py`): each process with RAM and CPU bars, marked studio, child, other studio or orphan; stop ticked ones or all leftovers. GPU load is for the whole machine, because macOS needs root for a per-process figure.
- Test: `tools/persona_studio/tests/test_processes.py`.

The right-hand pane lists recent changes as short entries (file name, then time, action and folder; full path on hover) in place of a three-column table that could not be read at its width (`studio/ledger.py` `recent_html`).
