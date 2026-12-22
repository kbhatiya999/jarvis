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

Fixes made while running it for the first time (2026-12-22, the confidential voice model, about 3 s of audio): `voice/distill_rvc.py` now runs on **cpu** by default (on mps the library stops with "trunc_divide not supported for float16"; override with `STUDIO_RVC_DEVICE`) and sets `KMP_DUPLICATE_LIB_OK=TRUE` and one thread (without them the cpu path crashed with exit 139, torch and faiss each carry an OpenMP runtime). The model pickers accept a typed name so the Gradio call API works (the handlers still check the name).

Not done: the phone does not use this voice. Android speaks through the system `TextToSpeech` (`PersonaAudioVault.kt`); this chain only makes audio files on the Mac. Quality of the result was not judged.

## 1.3 A voice dataset from typed lines, cited as 111/1.3

For the "every line" route (a small Piper voice made from the confidential voice model, the only thing that may ship): step 5 of the Distill page has "Or make a dataset from typed lines" (`dataset_from_text` in `tools/persona_studio/features/distill/handlers.py`, API `ui_distill_dataset_from_text`). The Mac reads each line plainly, the voice model re-speaks it, and `converted/<name>/` gets `wavs/` and `metadata.csv`, so step 6 can check and train on it. The starter lines are `tools/persona_studio/voice/corpus_coach_en.txt`: 81 original coach sentences (no quotes of any real person), so the result is an AI voice reading new text, labelled in the provenance file.

Run through Bruno, not by hand: `mise run tilt:studio-voice-dataset` (`tools/persona_studio/bruno/voice/`, `scripts/studio.sh voice-dataset`, Tilt resource `studio-voice-dataset`; names and the plain voice come from `bruno/environments/local.bru`). First run on 2026-12-22 made 81 clips in about 6.5 minutes on cpu.

Not done: the Piper base checkpoint (845,889,993 bytes) is not downloaded, so no training has started; training on this Mac (mps) is unverified; 81 clips is far below the usual 1000, so expect a rough voice and add lines before judging; the app has no on-device speech engine for a Piper voice yet (Android speaks through the system `TextToSpeech`), and Piper is GPL-3.0 (a licence decision before shipping it in the app).

## 1.4 Base checkpoint and first training run, cited as 111/1.4

Owner approved the download on 2026-12-22. `mise run tilt:studio-voice-base` (Bruno `tools/persona_studio/bruno/voice-base/`, Tilt `studio-voice-base`) fetched the pinned Piper base checkpoint (845,889,993 bytes, size and SHA-256 checked) and its model card. `mise run tilt:studio-voice-train` (Bruno `bruno/voice-train/`, Tilt `studio-voice-train`) checks the dataset (81 clips, 3.9 minutes, no problems) and starts training; `dataset_name`, `run_name`, `epochs`, `accelerator` come from `bruno/environments/local.bru` (defaults coach_en, coach_en_run, 200, mps).

First run: run `coach_en_run`, 200 epochs, batch 16, mps. mps works for Piper here (an epoch takes about 15 to 20 seconds, so about an hour). Piper itself warns that 200 epochs on this little data gives only about 26 vocoder passes and "tends to underfit"; the likely fix is many more epochs or many more lines. Not verified: the quality, the export to ONNX, and anything on the phone.

## 1.5 Export and speak flow, cited as 111/1.5

`mise run tilt:studio-voice-export` (Bruno `bruno/voice-export/`): stops the training if one is running (checkpoints are kept), exports the newest checkpoint to ONNX (`export` now defaults to it), and speaks a test line. Resume training with `mise run tilt:studio-voice-train` (same run name resumes). First export: epoch about 80, a 63.5 MB ONNX, a 2.8 s sample at 22.05 kHz. Owner heard it: "too AI like", so it is a stopgap voice (the plan is a better-sounding voice later). A studio restart stops a running training, so restart only after stopping it on purpose.

## 1.6 Stopgap: the voice on the phone, cited as 111/1.6

Owner decision (2026-12-22): as a stopgap, the generated voice may ship inside Jarvis, replacing the Android system voice; only the trained Piper voice, never the confidential voice-converter model.

Built so far (studio side only): `mise run tilt:studio-voice-phone` (Bruno `bruno/voice-phone/`, handler `prepare_phone`, script `tools/persona_studio/voice/prepare_phone.py`) writes `app/src/main/assets/voice-local/martin/` with `model.onnx` plus the metadata sherpa-onnx wants (`model_type`, `comment=piper`, `has_espeak`, `n_speakers`, `sample_rate`), `tokens.txt` from the voice config, `espeak-ng-data` copied from the local Piper install, and `voice.json`. That folder is git-ignored (`.gitignore`), so the 63 MB model rides in the owner's own APK build and is never committed.

Not done: the app side (a speech engine on sherpa-onnx, a voice choice with the system voice as fallback, every Android `TextToSpeech` use routed through it) needs the sherpa-onnx Android libraries and Kotlin sources, which have not been downloaded (awaiting the owner's yes). Piper is GPL-3.0: a licence decision before the app is shared beyond the owner's phone. Nothing here was tested.
