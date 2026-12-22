# Plan 111 · Say it: straight to speech in the Persona Studio

Owner request (2026-12-22): a section in Gradio that goes straight to text-to-speech, no training run needed. Direct build: no tests were written (owner's call for this wave).

## 1.1 The Say it section, cited as 111/1.1

Step 8 of the Distill page (`tools/persona_studio/features/distill/ui.py`, handlers in `tools/persona_studio/features/distill/handlers.py`, `say` and `import_voice`; commands in `tools/persona_studio/core/distill.py`). Type a line, pick a voice, and hear it through Piper (`piper_tts`) in the piper-venv.

- **Voice:** any folder in the studio's export folder: a voice exported in step 7, or one brought in with "Bring in a Piper voice made elsewhere" (a `.onnx` and its `.json`, uploaded or by path). A brought-in voice is copied, never moved, with a `provenance.json` (label "AI voice", source path, SHA-256), and `check_onnx_pair` refuses a `.json` with no audio sample rate.
- **Controls:** speed (sent to Piper as `--length-scale`, its inverse), pause between sentences (`--sentence-silence`), and, only when ticked, variation and rhythm variation (`--noise-scale`, `--noise-w-scale`). Untouched controls add no flag, so the voice's own defaults apply.
- **Files:** each line writes a `.txt` and a `.wav` under the voice's `tries` folder, all in the ledger. API names: `ui_distill_say`, `ui_distill_import_voice`.

Traps: the Piper engine (step 1) must be installed first. The two flags `--noise-scale` and `--noise-w-scale` and `--sentence-silence` come from reading Piper's CLI at the pinned commit; they have not been run. The studio was restarted and the section and API names were seen in its config, but nothing was synthesized. Deleting a voice is in step 7's Delete block.

## 1.2 Say it in a voice model (text to speech with the converted voice), cited as 111/1.2

Inside step 8: "Say it in a voice model". A plain voice on the Mac (`say`, the Mac's own engine, 22.05 kHz) reads the typed line, then the RVC voice model re-speaks it (`say_in_voice` in `tools/persona_studio/features/distill/handlers.py`, API `ui_distill_say_in_voice`). Both clips play side by side; the folder is `work/distill/tries/<stamp>/` (line.txt, plain.wav, wavs/line.wav, convert.json, jobs.json, provenance.json), all in the ledger. The model stays on the Mac.

Fixes made while running it for the first time (2026-12-22, `kashish` model, about 3 s of audio): `voice/distill_rvc.py` now runs on **cpu** by default (on mps the library stops with "trunc_divide not supported for float16"; override with `STUDIO_RVC_DEVICE`) and sets `KMP_DUPLICATE_LIB_OK=TRUE` and one thread (without them the cpu path crashed with exit 139, torch and faiss each carry an OpenMP runtime). The model pickers accept a typed name so the Gradio call API works (the handlers still check the name).

Not done: the phone does not use this voice. Android speaks through the system `TextToSpeech` (`PersonaAudioVault.kt`); this chain only makes audio files on the Mac. Quality of the result was not judged.
