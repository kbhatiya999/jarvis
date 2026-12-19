# Plan 101 · Distill: a voice model, converted clips, a small on-device voice

Owner request (2026-12-17): use a downloaded voice model in Jarvis by distillation, with each step set up in Gradio so it can be tried one at a time. The page is "Distill" under Voice Lab. Nothing was installed or downloaded while building it, and no model file was opened: every step is tested with fake runners only.

## 1.1 The pure logic and provenance, cited as 101/1.1

`tools/persona_studio/core/distill.py` holds the pinned packages and files (with size, licence and hash), the exact commands, the file layout, the dataset check and provenance helpers. Everything it writes is under the distill folder inside the studio's work folder (work/distill). Importing a model records its origin files, `model_info`, synthetic AI label, and the SHA-256 of the model and index in `provenance.json`, which is copied into every try, dataset, training run and export; a later step refuses without `provenance.json`, or when the model files changed.

## 1.2 Scripts that run inside the engine environments, cited as 101/1.2

`tools/persona_studio/voice/distill_rvc.py` (check and convert) and `tools/persona_studio/voice/distill_piper.py` (train and export) force `torch.load(weights_only=True)` for the whole process; the conversion script also blocks the library's downloads. A .pth that does not load that way, or is not RVC v2, is refused and its copy removed. This matters for Piper too: its warm start opens the base checkpoint with `weights_only=False`, which the wrapper overrides. The optional .index is read by faiss, which is not a pickle but has not been audited. The studio's own environment never loads either file.

## 1.3 The page and its seven steps, cited as 101/1.3

`tools/persona_studio/features/distill/feature.py` (order 65, group "Voice Lab"), `tools/persona_studio/features/distill/ui.py` and `tools/persona_studio/features/distill/handlers.py`.

| Step | What it does |
|---|---|
| 1 Engine | Says whether the two environments (rvc-venv, piper-venv) exist, shows every command, package, file, size and licence, and runs the setup. |
| 2 Train my voice | Trains an RVC v2 model of the owner's own voice (101/1.5). |
| 3 Voice model | Upload or type the path of a .pth and optional .index, or a zip; nothing is preselected. A voice trained on step 2 is already listed. |
| 4 Try 10 clips | Source is work/voice/dataset or work/voice/recordings; pitch, index rate and f0 method; source and converted side by side with full paths. |
| 5 Convert all | A new LJSpeech dataset under work/distill/converted; rerunning converts only what is missing; different settings need a new name; the source is not modified. Stop terminates only the converter the studio started. |
| 6 Train | Piper. Base checkpoint (en_US ljspeech medium, public domain data), dataset check (at least 20 clips), exact command, start, stop, resume from the last checkpoint, log tail. |
| 7 Test and export | ONNX and its .json under work/distill/export, then a typed line is spoken and played. No phone install. |

Each of models, tries, datasets, runs, exports and own-voice sets can be deleted: the files are listed first and a tick confirms. Every file the studio writes or deletes is in the ledger; the two environments and the Piper source clone are logged as folders, not file by file. Trainer checkpoints are added to the ledger when the Train step refreshes.

## 1.4 Not verified, and traps, cited as 101/1.4

- No engine has ever been installed or run. The pins (torch 2.7.1, fast-rvc-inference at e3eb1ec, piper1-gpl at d38c23a) come from reading the sources.
- Piper publishes training instructions for Linux only; the macOS build and training on mps are unknown. cpu can be chosen.
- fast-rvc-inference is small and not actively maintained. Its FCPE weights may not load with weights_only, in which case use rmvpe.
- Piper's Python module at the pinned commit is piper_tts, not piper.
- Piper is GPL-3.0; it is used here as a separate tool in its own environment. Shipping it inside the Android app is a separate licence decision.

Tests: `tools/persona_studio/tests/test_distill.py`.

## 1.5 Train my voice, cited as 101/1.5

`tools/persona_studio/core/myvoice.py` (pins, commands, audio rules), `tools/persona_studio/features/distill/myvoice.py` (handlers) and `tools/persona_studio/voice/distill_rvc_train.py` (the wrapper the training runs under).

- **Trainer:** the preprocess, extract, train and index scripts of [Applio](https://github.com/IAHispano/Applio) 3.7.2 (commit 445b0f6, MIT), run from a clone in work/distill/applio with their own environment, work/distill/rvctrain-venv. Applio's own UI is not used.
- **Setup** (inside the step): the clone, pinned packages (torch 2.11.0, transformers 5.13.1 and others), and for the chosen sample rate the pretrained generator (about 73 to 75 MB) and discriminator (143 MB), each checked by size and SHA-256. ContentVec and RMVPE are hard-linked from the conversion engine when it has them.
- **Audio:** mic takes (all wav files in work/voice/recordings, retakes included) and/or uploaded files or a zip (only audio entries, under fixed names). Each becomes a mono wav under work/distill/myvoice/<name>/audio and writes `provenance.json`. A file that is byte for byte a clip from the dataset, converted, tries, trials, out or export folders is refused.
- **Minutes:** under 5 is "too little", 5 to 10 "usable", 10 or more "enough". It is advice; training is not blocked.
- **Stages:** slice and resample; extract pitch (rmvpe) and features; train (epochs, batch size, save interval, mps or cpu); build the index and save. Every stage first checks that the pinned files are there, because Applio downloads a missing file by itself. The processes run with Hugging Face offline and `TORCH_FORCE_WEIGHTS_ONLY_LOAD=1`.
- **Stop and resume:** stop ends the studio's own process group. Starting again resumes from the last saved G and D checkpoint; epochs since that save are lost. A half-written checkpoint is refused, because the trainer would otherwise start over without saying so.
- **Result:** work/distill/models/<name>/ with model.pth, model.index and provenance.json, made by the same import as an uploaded model (safe weights_only load in the conversion environment, hashes recorded), so "Try 10 clips" lists it. It needs step 1's conversion environment.

**Not verified:** nothing has been installed or run. Whether the pinned packages resolve together on this Mac, training on mps (speed, memory, quality), and whether fast-rvc-inference converts with an Applio-trained model are all unknown. The pretrained files' repository card says MIT; they derive from lj1995/VoiceConversionWebUI and were trained on VCTK.

Tests: `tools/persona_studio/tests/test_myvoice.py`.

## API checks with Bruno (101 follow-up)

The studio's handlers are reachable over Gradio's call API under the names starting `ui_`. `tools/persona_studio/bruno/api` is grouped by feature (`activity/`, `voice/`, `distill/`) and runs six read-only/local checks against them (where things live, voice references, engine models, dataset stats, one spoken line in the owner's own voice, and distill engine status). It runs nothing that downloads, installs or deletes. Run it with `mise run studio:api-test` (`bru run api -r`), setting STUDIO_URL for a server on another port. `tools/persona_studio/bruno/distill` holds the Distill zip upload and `ui_distill_add_model` workflow (`model_zip` defaults to `/Users/myuser/Downloads/kashish.zip` in `tools/persona_studio/bruno/environments/local.bru`).

## Model zip upload and first engine setup (101 follow-up)

Step 3 also takes a zip. Only one `.pth` and at most one `.index` are unpacked, under fixed names, and the same safe load and SHA-256 provenance apply (`tools/persona_studio/core/distill.py`, tests in `tools/persona_studio/tests/test_distill.py`). Both engine setups ran on the owner's Mac on 2026-12-17: the conversion and Piper training environments install and import, with the GPU available. No conversion or training has run yet. The setup log files stayed empty; the output only reached the page.
