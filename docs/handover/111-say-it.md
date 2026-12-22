# Plan 111 · Say it: straight to speech in the Persona Studio

Owner request (2026-12-22): a section in Gradio that goes straight to text-to-speech, no training run needed. Direct build: no tests were written (owner's call for this wave).

## 1.1 The Say it section, cited as 111/1.1

Step 8 of the Distill page (`tools/persona_studio/features/distill/ui.py`, handlers in `tools/persona_studio/features/distill/handlers.py`, `say` and `import_voice`; commands in `tools/persona_studio/core/distill.py`). Type a line, pick a voice, and hear it through Piper (`piper_tts`) in the piper-venv.

- **Voice:** any folder in the studio's export folder: a voice exported in step 7, or one brought in with "Bring in a Piper voice made elsewhere" (a `.onnx` and its `.json`, uploaded or by path). A brought-in voice is copied, never moved, with a `provenance.json` (label "AI voice", source path, SHA-256), and `check_onnx_pair` refuses a `.json` with no audio sample rate.
- **Controls:** speed (sent to Piper as `--length-scale`, its inverse), pause between sentences (`--sentence-silence`), and, only when ticked, variation and rhythm variation (`--noise-scale`, `--noise-w-scale`). Untouched controls add no flag, so the voice's own defaults apply.
- **Files:** each line writes a `.txt` and a `.wav` under the voice's `tries` folder, all in the ledger. API names: `ui_distill_say`, `ui_distill_import_voice`.

Traps: the Piper engine (step 1) must be installed first. The two flags `--noise-scale` and `--noise-w-scale` and `--sentence-silence` come from reading Piper's CLI at the pinned commit; they have not been run. The studio was restarted and the section and API names were seen in its config, but nothing was synthesized. Deleting a voice is in step 7's Delete block.
