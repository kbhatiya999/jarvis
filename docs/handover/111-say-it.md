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

## 1.8 The Martin James voice on the phone, cited as 111/1.8

Stopgap on-device "Martin James voice" using Android's system `TextToSpeech` followed by an on-device voice converter (`com.microsoft.onnxruntime:onnxruntime-android:1.20.0`, added in `app/build.gradle.kts`, keeping existing `abiFilters`). Never bundled in the APK: pushed to the phone's app folder (`context.getExternalFilesDir("voice-rvc")`, i.e. `/sdcard/Android/data/<pkg>/files/voice-rvc/`).

- **Model files and tensor contract:**
  - `contentvec.onnx`: input `source` float32 `[1, N]` (16 kHz mono samples in `[-1, 1]`, no mean/std scaling) -> output `feats` float32 `[1, T50, 768]` at 50 fps.
  - `generator.onnx`: inputs `phone` float32 `[1, T, 768]`, `phone_lengths` int64 `[1]`, `pitch` int64 `[1, T]` (coarse mel bins `1..255`, unvoiced `1`), `pitchf` float32 `[1, T]`, `ds` int64 `[1]` (`0`), `rnd` float32 `[1, 192, T]` (standard normal noise scaled by `0.66666`) -> output `audio` float32 `[1, 1, N]` at `rvc.json` `sample_rate` (T at 100 fps).
  - `rvc.json`: `sample_rate`, `version`, `f0`, `feature_dim`, `frame_rate`, `hop_16k`, `pitch_bins`, `f0_min`, `f0_max`, `spk_count`.
- **Flow (`RvcDsp.kt`, `RvcEngine.kt`, `MartinVoice.kt`):**
  1. Split text into sentences of at most ~200 characters and run sequentially on a single background thread so the first sentence plays soon.
  2. Lazy system `TextToSpeech` (default locale) calls `synthesizeToFile` to a temp WAV in `cacheDir` (deleted after conversion).
  3. `RvcDsp.kt` reads 16-bit PCM WAV (mono or stereo, any rate), resamples to 16 kHz with a Hann-windowed sinc filter, runs `contentvec.onnx`, upsamples `feats` x2 linearly along time (`F.interpolate` `align_corners=False`), extracts f0 at 10 ms hop (`hop_16k`, 160 samples at 16 kHz) with a YIN / cumulative-mean-normalised-difference tracker (50..1100 Hz, threshold 0.15, unvoiced 0, 3-frame median smoothing), applies optional `pitchShiftSemitones`, maps f0 to coarse mel bins (`1127 * ln(1 + f0 / 700)`), trims features and pitch to the shorter `T`, runs `generator.onnx` (index retrieval off, index rate 0), soft-normalises peak to 0.9.
  4. `MartinVoice.kt` plays the output directly at `rvc.json` `sample_rate` using `AudioTrack` (`MODE_STATIC`, `USAGE_ASSISTANT` / `CONTENT_TYPE_SPEECH`) through `AudioFocus.kt`.
- **Fallback:** if any file is missing, `TextToSpeech` synthesis fails, conversion throws (including OOM), or playback fails, `MartinVoice.kt` falls back silently to speaking directly with Android `TextToSpeech` and logs the reason with `JarvisLog`.
- **Memory warning:** `contentvec.onnx` in fp32 is large (~360 MB). Sessions load lazily with intra-op thread count 4 and stay cached in `RvcEngine` until `RvcEngine.release()` is called (`release()` is not yet wired to a lifecycle trim callback).
- **Routing and setting:**
  - Preference boolean `martin_voice` (default `false`) stored in `SharedPreferences("jarvis_voice")`.
  - Setting catalog entry `martin-voice` in `SettingControls.kt`, drawn in the first group of `SpeakUpScreen` (`JarvisScreen.kt`) right under `speak-aloud`, showing whether the files are present via `RvcEngine.available`.
  - Routed when `MartinVoice.enabled(context) && RvcEngine.available(context)` in `SpeakForMe.kt` (`speak`), `PersonaAudioVault.kt` (`speakTts`), and `ActiveModeService.kt` (`speakForAgent` for non-opening-track `Outcome.Speak` lines with `fallbackText` when no live session or chat is active). Speak policy, timing, and proactive refusals are unchanged.
- **Not verified / caveats:** nothing was compiled, run, or tested in this lane. Voice quality and on-device latency are unknown. f0 uses a simple YIN tracker and index retrieval is off, so the voice is rougher than the Mac's.

## 1.7 The voice converter exported for the phone, cited as 111/1.7

Stopgap Studio lane to export the RVC v2 voice model (768-dim, f0) and its ContentVec embedder to ONNX (opset 17, CPU, fp32) so a phone can run them later.

- **Export script:** `tools/persona_studio/voice/export_rvc_onnx.py`, run inside the `rvc-venv` environment (`export <model.pth> <engine_dir> <out_dir>`). Forces `torch.load(weights_only=True)`, blocks downloads (`HF_HUB_OFFLINE=1`, `TRANSFORMERS_OFFLINE=1`, `wget.download` refused), and sets `KMP_DUPLICATE_LIB_OK=TRUE` and `OMP_NUM_THREADS=1`. Writes only pass/fail lines, shapes, and byte sizes (never weights or paths into the model folder). Also runs an `onnxruntime` shape self-check if `onnxruntime` is installed in the venv (otherwise skips it).
- **Files written to `tools/persona_studio/work/distill/phone/rvc/`:**
  - `generator.onnx`: the synthesizer's inference path (`net_g.infer`) with `weight_norm` stripped. Inputs: `phone` float32 `[1,T,768]`, `phone_lengths` int64 `[1]`, `pitch` int64 `[1,T]` (coarse f0 bins 1..255), `pitchf` float32 `[1,T]`, `ds` int64 `[1]` (speaker id), `rnd` float32 `[1,192,T]` (noise supplied by the phone). Output: `audio` float32 `[1,1,N]`. Dynamic axes on `T` and `N`. Uses export-friendly replacements for `SineGenerator`, relative-embedding lookup in `MultiHeadAttention`, and `fused_add_tanh_sigmoid_multiply`.
  - `contentvec.onnx`: the ContentVec embedder loaded via `fast_rvc.utils.load_embedding("contentvec", models_root=engine_dir)`. Input: `source` float32 `[1,N]` (16 kHz mono waveform, already normalised). Output: `feats` float32 `[1,T50,768]` (last hidden state, no `final_proj`). Dynamic axes on `N` and `T50`.
  - `rvc.json`: `sample_rate`, `version` (`"v2"`), `f0` (`true`), `feature_dim` (`768`), `frame_rate` (`100`), `hop_16k` (`160`), `pitch_bins` (`255`), `f0_min` (`50`), `f0_max` (`1100`), and `spk_count` only.
- **Studio, Bruno, Tilt, push:** handler `prepare_phone_rvc` in `tools/persona_studio/features/distill/handlers.py` and accordion "Put the voice converter on the phone (stopgap)" in step 8 of `tools/persona_studio/features/distill/ui.py` (API `ui_distill_prepare_phone_rvc`). Bruno flow `tools/persona_studio/bruno/voice-rvc/`, `scripts/studio.sh` cases `voice-rvc` and `voice-rvc-push`, `mise.toml` tasks `tilt:studio-voice-rvc` and `tilt:studio-voice-rvc-push` (hidden `studio:voice-rvc` and `studio:voice-rvc-push`), and `Tiltfile` steps `studio-voice-rvc` and `studio-voice-rvc-push`. Pushing copies the three files via `adb push` into `/sdcard/Android/data/com.kbhatiya999.jarvis/files/voice-rvc/` and prints only file names and sizes.
- **Size and git warning:** ContentVec in fp32 is roughly 360 MB, so it is pushed to the phone's app folder and never bundled in the APK. The voice model and all exported files stay out of git because they live under `tools/persona_studio/work/`.
- **Not verified:** nothing here was run or tested (no export run, no Bruno run, no adb push, no phone inference).

## 1.9 One speaking seam, cited as 111/1.9

Before this change, speech output was spread across three separate Android `TextToSpeech` instances (`SpeakForMe.kt`, `PersonaAudioVault.kt`, and `MartinVoice.kt`), duplicated `MartinVoice.enabled(...) && RvcEngine.available(...)` checks (also in `ActiveModeService.kt`), and a separate live-conversation PCM path (`LiveSession.kt` -> `AndroidAudio.kt`) that never passed through the voice converter. Recorded clips and chimes were left untouched.

- **One TTS owner (`SystemVoice.kt`):** the only `TextToSpeech` instance in the app, with lazy init (15 s timeout), `speak` (per-caller rate, pitch, utterance id, audio usage, timeout, and audio focus), `synthesizeToFile` (30 s timeout), blocking fallback speaking for sequential sentences, `stop`, and `shutdown`.
- **One speaking decision (`Speaker.kt`):** `Speaker.say`, `Speaker.stop`, `Speaker.active`, and `Speaker.usesConvertedVoice`. Chooses `MartinVoice` when the Martin James voice is enabled and its files exist, else `SystemVoice`, and owns `ActiveModeService.holdListener` and the per-utterance timeout. `SpeakForMe.kt` (`"gemini-speak"`, `USAGE_MEDIA`, 60 s timeout, `holdListener = true`), `PersonaAudioVault.kt` (`"persona-audio"`, `USAGE_MEDIA`, plugin rate/pitch, stops via `Speaker.stop`), `ActiveModeService.kt` (`speakForAgent` non-opening-track `fallbackText` lines, still falling back to `startSession` when the converted voice is off), and `SettingControls.kt` ("Hear it now") all go through `Speaker.say`.
- **Streaming voice-converter pipeline (`MartinVoice.kt`):** no longer owns `TextToSpeech`; calls `SystemVoice.synthesizeToFile` -> `RvcEngine.convert` -> `AudioTrack`, falling back to `SystemVoice` with the reason kept in logs and the done note. Adds `beginStream`, `enqueue` (cuts deltas at `.`, `!`, `?`, newline, or 200 chars at a space on the single worker thread), `endStream`, `stop`, and `busyMs` (0 when idle, at least 1500 while active). One-shot `speak` is now `beginStream` + `enqueue` + `endStream`. The unused `splitIntoSentences` helper was removed from `RvcDsp.kt`.
- **Live conversation path (`Platform.kt`, `LiveSession.kt`, `SpeakerAudio.kt`, `AndroidAudio.kt`, `AndroidPlatform.kt`):** new pure-Kotlin `SpeechFromText` interface next to `AudioIO` in `Platform.kt` (`AudioIO` itself is unchanged so iOS/Swift implementations stay untouched). `AndroidPlatform.createAudio` now returns `SpeakerAudio(AndroidAudio(context))`. When the Martin James voice is on and ready at the start of a turn (cached per turn so a mid-turn toggle never splits a sentence), `LiveSession.kt` drops Gemini's raw PCM, streams `outputTranscription` deltas to `SpeakerAudio.speakText` under the same `!silent && !rantMode` guard (and `!dropReply`), calls `endOfSpeech()` on `turnComplete`, and stops converted speech via the existing `audio.flush()` on barge-in (`interrupted`) or silence. `SpeakerAudio.remainingMs()` returns `max(inner.remainingMs(), MartinVoice.busyMs())`, and `LiveSession.playbackRemainingMs()` trusts it when `speaksFromText` is true so the echo guard stays up during conversion and playback.
- **Cost & status:** when the Martin James voice is on, a live answer starts after the first sentence is synthesized and converted on device (latency unknown); barge-in stops queued and active playback. Nothing in this change was compiled, run, or tested.

## 1.10 Less latency without a new model, cited as 111/1.10

Improves perceived responsiveness and playback warmth for the existing on-device voice converter without changing models or adding downloads. Only `MartinVoice.kt`, `RvcDsp.kt`, and this doc were changed.

- **Two-stage pipeline (`MartinVoice.kt`):** splits the old single worker into a producer thread (`martin-voice-producer`) and a player thread (`martin-voice-player`) connected by a bounded queue of capacity 2 sentences. The producer is the only thread that calls `RvcEngine.convert` (one ONNX Runtime session, never concurrent), runs `warmPlayback`, appends 250 ms of trailing silence, and queues PCM. The player plays converted audio via `AudioTrack` or system-voice fallback sentences strictly in order so they never overlap. `stop()` clears the queue, interrupts both threads (clearing interrupt flags on exit), stops `AudioTrack` and `SystemVoice`, and lets a new stream start cleanly.
- **Pre-roll (`MartinVoice.kt`, `RvcDsp.kt`):** `generatePreRoll` synthesizes a gentle 150 ms 220 Hz sine lead-in (amplitude `0.06`, raised-cosine fade in/out, no asset). It plays once per turn on the player thread only when the first sentence is not ready within 400 ms of the first enqueue, and is skipped if audio arrives sooner.
- **Warm playback (`RvcDsp.kt`):** `warmPlayback(pcm, rate)` applies a one-pole low-pass at ~7 kHz, a -2.5 dB high-shelf above 3 kHz, a soft 2:1 compressor (threshold -18 dBFS, 6 dB knee, 10 ms attack / 120 ms release), RMS normalisation to -20 dBFS RMS (approximating -18 LUFS, capped at +12 dB gain), and a soft-knee limiter approaching -3 dBFS. `appendSilence` adds a 250 ms trailing pause after every converted sentence (after RMS calculation so the pause does not skew gain). System-voice fallback does not pass through this file as PCM, so no second route was added for it.
- **Timing logs (`adb logcat -s MartinVoice:*`):** key=value lines via `JarvisLog` under tag `MartinVoice` (no per-sample logging):
  - `event=stream_start gen=<n>` on the first non-empty enqueue of a turn.
  - `event=t_enqueue gen=<n> idx=<i> t_ms=<ms> chars=<len>` per queued sentence.
  - `event=t_synth_done gen=<n> idx=<i> t_ms=<ms> synth_ms=<ms>` after `SystemVoice.synthesizeToFile`.
  - `event=t_convert_done gen=<n> idx=<i> t_ms=<ms> convert_ms=<ms> audio_ms=<ms> rtf=<x.xx>` (includes `cold_load_ms=<ms>` once on the first conversion; since `RvcEngine.kt` was not modified, that first measurement includes both session loading and the first sentence's conversion).
  - `event=first_audio gen=<n> first_audio_ms=<ms>` once per turn when the first speech sample starts playing.
  - `event=t_first_write gen=<n> idx=<i> t_ms=<ms>` per sentence when audio is written and playback begins (`fallback=true` on system-voice fallback).
  - `event=gap gen=<n> idx=<i> gap_ms=<ms>` between the end of sentence N playback and the start of N+1.
- **Still expensive & next step:** the dominant costs remain ContentVec fp32 (378 MB) and full-sentence system-voice synthesis before conversion begins. The next step is a direct streaming voice, which requires model downloads and the owner's explicit yes. Nothing in this change was compiled, run, or tested.

Measured on the Pixel (2026-12-22, first test after 1.10, from `jarvis.log`): one 42-character line took `first_audio_ms=4508` (system voice render 860 ms, converter load 1.1 s once per process, convert 3.5 s for 2.4 s of audio, so a real-time factor of about 1.5 cold and about 1.0 warm in the earlier test). The converter runs at about real time, so sentence after sentence cannot stay ahead of playback; resident memory is about 1.3 GB (PSS). Conclusion: a direct streaming voice is needed for low latency (the plan in 1.11, awaiting the owner's yes to the downloads). The app writes `MartinVoice` lines to its own log file (`files/logs/jarvis.log` in the app's folder), not to logcat.

## 1.12 Distill as guided pages, cited as 111/1.12

Replaces the crowded Distill sections one guided page at a time, hiding advanced options and keeping defaults silent.

- `1.12a`: Shared wizard kit (`tools/persona_studio/studio/steps.py`, `tools/persona_studio/studio/wizard.py`) and guided page V1 Prepare (`tools/persona_studio/features/distill/pages/prepare.py`, package `tools/persona_studio/features/distill/pages/__init__.py`).
  - `studio/steps.py` adds `StepState` and pure `status_prepare(root)` checking `distill.engine_status` for `rvc` and `piper`, `Path.is_file()` on `distill.BASE_CKPT` and `distill.RVC_FILES` destinations (matching `engine_report`), and `distill.names(root, "models")`.
  - `studio/wizard.py` adds `wizard(demo, steps, status_fn, root_fn)` (with `WizardStep` and `Wizard`) showing a step-status header (tick, filled dot, or lock with one-line reason), a "Step N of M" heading, one `gr.Column` per step, Back / Refresh / Next buttons (Next disabled until the current step is done), and a `gr.State` holding only the 1-based step number. Doneness is recomputed on `demo.load`, Refresh, Back, Next, and after each page action via `Wizard.after`. Does not use `gr.Walkthrough`.
  - `features/distill/pages/prepare.py` adds `build_prepare(ctx, loads)` with three simple steps (set up both engines, download the base files, upload a `.zip` voice model with a short name), backed by new `api_name=False` wrappers in `tools/persona_studio/features/distill/handlers.py` (`prepare_setup_both_engines`, `prepare_download_base_files`, `prepare_base_status`, `prepare_add_model_zip`, `prepare_models_text`) that reuse `setup_engine`, `download_base`, `distill.download_files`, and `add_model`.
  - `tools/persona_studio/features/distill/ui.py` replaces old sections "1 Engine" and "3 Voice model" with "V1 Prepare" (first in the Prepare group), keeping the old `engine` and `model` components inside a collapsed `gr.Accordion("Developer tools (Bruno uses these)", open=False)` at the bottom of V1 so `ui_distill_status`, `ui_distill_setup_rvc`, `ui_distill_setup_piper`, `ui_distill_add_model`, and `ui_distill_delete_models` stay registered exactly once (`ui_distill_download_base` remains registered once in section "6 Train").
  - Pages V2 to V5 follow one by one in later lanes; the remaining old Sections ("2 Train my voice", "4 Try 10 clips", "5 Convert all", "6 Train", "7 Test and export", "8 Say it") stay unchanged until then.
  - Nothing was run or tested.

## 1.13 Audio: the Audition page, cited as 111/1.13

The owner wants to hear the final product before building it so they can lock the voice configuration they want. Their top-level studio classification is by medium (Audio first), so a new top-level group `Audio` appears first in `tools/persona_studio/studio/shell.py` (`GROUP_ORDER`) with one page, `Audition`, implemented in `tools/persona_studio/features/audio/feature.py`, `tools/persona_studio/features/audio/ui.py`, and `tools/persona_studio/features/audio/handlers.py` while leaving the existing Distill pages unchanged.

- **Single screen, no settings:** a `Line to say` textbox with a default coach line and three preset buttons (Alarm, Encouragement, Two-sentence reply), one large `Play all three` button, three side-by-side audio players with headings, one-line captions and result lines (audio duration and generation time), and one quiet closing line (`Like a version? Tell Claude which one to lock.`).
- **Three sources and hidden defaults:**
  1. `Plain voice`: the Mac's built-in `say` command (via `h.RUN`), using `Samantha` when listed by `h.mac_voices()`, else the first English voice.
  2. `Your voice model`: reuses `h.say_in_voice` with the first entry from `distill.names` (`models`), pitch `0`, index rate `0.5`, f0 method `rmvpe`, and the same plain voice.
  3. `The small voice that will be made`: reuses `h.say` with defaults (`1.0`, `None`, `None`, `0.0`) on the newest folder from `distill.names` (`export`), selected by `newest_export` using folder modification time (`stat` only, no reading); `small_voice_caption` states that training run name, export timestamp, and that it is an early version.
- **Missing-source behaviour and streaming:** `audition` is a generator that yields `"making..."` while pending and yields again after each source completes so earlier clips are playable while later ones run. When a model, engine (`distill.engine_status`), RVC base file (`distill.RVC_FILES`), plain voice, or export is missing (or a source fails), that player returns no audio and shows a short plain sentence naming what is missing and which Distill page fixes it (`V1 Prepare` or `7 Test and export`), while the remaining sources still play. Error text for the voice model replaces the model's folder name with `your voice model`.
- **API, Bruno, and tasks:** registered as `ui_audio_audition` taking the line as its only input and returning three audio paths and three result texts. Added `tools/persona_studio/bruno/audio/01_audition.bru` and `tools/persona_studio/bruno/audio/02_audition_result.bru` (neither names the model), plus `tilt:studio-audio-audition` and hidden `studio:audio-audition` in `mise.toml`, the `audio-audition` case in `scripts/studio.sh`, and `studio-audio-audition` in `Tiltfile`.
- **Status:** nothing was run or tested.

## 1.14 The reference recording on the Audition page, cited as 111/1.14

The Audition page (`tools/persona_studio/features/audio/ui.py`) now has a fourth player, "Reference", first in the row: the audio of the sample video the owner shared, played as it is (no model made it), so the three voices can be heard against the feel to aim for. The file is `tools/persona_studio/reference/reference_speech.wav` (mono, 44.1 kHz, 58 s, extracted with ffmpeg) and the folder is git-ignored: it is a recording of a real person and is never committed or used as training data. If the file is missing the column says where to put it. Nothing run or tested beyond compiling.

## 1.15 The stock-voice engine is removed, cited as 111/1.15

The owner does not want public stock voices: the voice must come from their own voice model. Commit b5a663b (1.11: sherpa-onnx, three stock Piper voices, a Fast/Converted engine choice, `scripts/voices-push.sh`) was reverted, the downloaded files under `third_party/` were deleted and the `voice-direct` folder on the phone was removed. The converter route (1.8 to 1.10) stays. Where 1.10 and the paragraph on the app side of 1.7 mention a direct engine, read them as superseded: nothing from 1.11 exists now.

## 1.16 The reference words, cited as 111/1.16

`mise run tilt:studio-transcribe-reference` runs local Whisper (`faster-whisper`, model `base.en`, 145,216,508 bytes, cached in the git-ignored `tools/persona_studio/reference/whisper-cache`, owner approved the download 2026-12-22) over `reference_clean.wav` and writes `tools/persona_studio/reference/reference_words.txt` through `tools/persona_studio/voice/transcribe_reference.py`. The Audition page uses those words as its default line, so the reference and the three voices say the same thing. The words are a real speaker's own words (an AI voice saying them is labelled AI; no invented words). Whisper may mishear over the music. Nothing else tested.

## 1.17 Music removed from the reference, cited as 111/1.17

`mise run tilt:studio-clean-reference` (script `tools/persona_studio/voice/clean_reference.py`, Python packages `audio-separator` 0.49.1 and `audioread`, model `UVR-MDX-NET-Voc_FT.onnx`, 66,762,490 bytes, owner approved 2026-12-22) isolates the voice of `reference_speech.wav`, trims to where it starts and writes `reference_clean.wav` (55.5 s) for the Audition page. The model is cached in the git-ignored `tools/persona_studio/reference/separator-cache`; it is a private tool for the owner's reference clip and is not shipped. The transcription was run again on the cleaned file (only punctuation differences from the first run). Not listened to.

## 1.18 Audio: the Models page, cited as 111/1.18

Adds a second page, `Models` (`order=2`, id `audio_models`), under the `Audio` group right after `Audition` (`order=1`). No downloads happen from this page and there are no settings.

- **Files and registration:** catalog data lives in `tools/persona_studio/features/audio/models_catalog.py` (`ModelOption`, `Purpose`, `PURPOSES`) and the page UI in `tools/persona_studio/features/audio/models_ui.py` (`build`, `ensure_folders`, `list_folder_files`, `open_in_finder`). `tools/persona_studio/features/audio/feature.py` keeps `FEATURE` unchanged and exports `EXTRA_FEATURES` for `Models`; `tools/persona_studio/studio/registry.py` now reads optional `EXTRA_FEATURES` alongside `FEATURE` so `features/audio` stays self-contained under the layering rules in `tools/persona_studio/tests/test_layers.py`.
- **Purposes (one `gr.Group` block each, no accordions or tabs):** `expressive-tts`, `small-tts`, `voice-conversion`, `speech-to-text`, `vocal-separation`, and shorter entries for `vocoders` and `style-and-prosody`. Each block shows what it does, what this project uses it for (making human-sounding input for your voice model, comparing alternatives, cleaning reference audio, etc.), a Markdown table (`Name | Architecture family | Rough size | Runs where | Licence note | Search for`), Hugging Face task tags (`text-to-speech`, `audio-to-audio`, `automatic-speech-recognition`) and GitHub/leaderboard search notes, and one line on how to judge quality by ear. Ends with a `How to choose` block covering pre-rendered lines vs free text on the phone, licence checks, and Mac CPU/MPS speed.
- **Folders and Finder buttons:** `tools/persona_studio/models/` is git-ignored in `.gitignore`. On page load (`demo.load`), `ensure_folders` creates `tools/persona_studio/models/` and the seven purpose subfolders using `mkdir` only (never reading `tools/persona_studio/work/`). Top-level `Open the models folder` and per-purpose `Open folder in Finder` buttons call `subprocess.run(["open", str(folder)])` after `mkdir` (`api_name=False`). Each purpose block shows its path read-only and lists regular file names and sizes directly inside that folder via `os.scandir` (refreshed on page load and via `Refresh`).
- **Facts and verification:** model entries combine lightly checked web search facts from 2026-12-22 (marked `known`) with items left `unverified` (exact file sizes, community weight licences, Mac/phone speeds, and the Piper licence conflict between archived MIT and current GPL-3.0 fork). Check each model card before use. Only `python3 -m py_compile` was run; nothing else was run or tested.

## 1.19 The expressive voice on Audition, cited as 111/1.19

The owner found the Mac `say` voice robotic, so your voice model re-speaking it sounds robotic too because the converter keeps the input's delivery. A more expressive input is needed before judging your voice model.

- **Model and fetch:** Qwen3-TTS 1.7B CustomVoice 8-bit, built-in voice Aiden with the instruction "soft, warm, measured", no cloning, Apache-2.0 per its model card. Fetched with `mise run tilt:studio-tts-fetch` (3,080,141,538 bytes) into `tools/persona_studio/models/expressive-tts/qwen3-tts-1.7b-customvoice-8bit/`. Tested once: 13.6 s for ~15 s of speech.
- **CLI and subprocess design:** the studio venv does not include mlx-audio, so `tools/persona_studio/voice/qwen_say.py` is now a CLI taking `<text_file> <out_wav>` (moving the generated wav from a temp directory to `out_wav` and printing one line "seconds: N"), while keeping its no-args default (first three sentences of `tools/persona_studio/reference/reference_words.txt` into `tools/persona_studio/reference/qwen/`). `tools/persona_studio/features/audio/handlers.py` resolves `uv` with `shutil.which("uv")` and runs `uv run --with mlx-audio python voice/qwen_say.py <text_file> <out_wav>` with working directory `tools/persona_studio`. If the model folder is missing, it returns "Not downloaded: see Audio > Models".
- **Audition page (`tools/persona_studio/features/audio/ui.py`, `tools/persona_studio/features/audio/handlers.py`):** laid out as two rows of three players with plain headings and one-line captions, no settings:
  1. Reference (static player, unchanged)
  2. Plain Mac voice
  3. Expressive voice (Qwen3-TTS via subprocess)
  4. Expressive voice through your voice model (feeds step 3's wav into `convert_wav` in `tools/persona_studio/features/distill/handlers.py`, sharing `_run_rvc_job` with `say_in_voice`, hidden defaults pitch 0, index rate 0.5, f0 method `rmvpe`)
  5. Mac voice through your voice model (existing `say_in_voice` path)
  6. Small voice (existing exported Piper voice path)
- **Default text and API:** "Line to say" defaults to the first three sentences of `tools/persona_studio/reference/reference_words.txt` (so conversion stays quick), with a small "Use the full reference words" button beside the presets. `audition` (`ui_audio_audition`) keeps its single input, yields after each of the five generated sources, and now outputs five audio paths and five result texts. `tools/persona_studio/bruno/audio/02_audition_result.bru` does not assert output positions, so it was left unchanged.
- **Verification:** only `python3 -m py_compile` was run on the changed Python files; nothing else was run or tested.

## 1.20 Audition: choose the voice model and the pitch, cited as 111/1.20

The owner added a second voice model and wants to compare it with a pitch shift using male source voices.

- **Controls (`tools/persona_studio/features/audio/ui.py`, `tools/persona_studio/features/audio/handlers.py`):** added two controls above the players: a "Voice model" dropdown (choices from `distill.names` for models, defaulting to the newest folder by modification time via `newest_model` using `stat` only, `allow_custom_value=True`, refreshed on page load via `load_page`) and a "Pitch (semitones)" number control (default 0, minimum -12, maximum 12, step 1, `precision=0`).
- **API and conversion behaviour:** `audition` (`ui_audio_audition`) now takes `[line, model, pitch]` and passes the chosen model and integer semitone pitch shift (normalised to -12..12 by `_normalize_pitch`) to both conversion players (`h.convert_wav` for the expressive voice through your voice model, and `h.say_in_voice` for the Mac voice through your voice model). Pitch is in semitones (positive raises, negative lowers, matching `rvc.infer` via `distill.settings` and `distill.jobs_payload`). `MODEL_INDEX_RATE` (0.5) and `MODEL_F0_METHOD` (`rmvpe`) remain hidden defaults; `MODEL_PITCH` was removed. If the model name is empty or unknown, `_check_rvc` falls back to the newest model and appends a plain note to both conversion result lines.
- **Male source voices:** `_pick_plain_voice` now prefers `PREFERRED_PLAIN_VOICES` (Alex, Daniel, Fred, Tom, in order) when present in `h.mac_voices()`, else the first English voice. The expressive voice already uses the built-in male speaker Aiden (`tools/persona_studio/voice/qwen_say.py`).
- **Bruno (`tools/persona_studio/bruno/audio/01_audition.bru`):** request body now sends the line, an empty model string (falls back to the newest model), and pitch 0, with no model name hardcoded.
- **Verification:** only `python3 -m py_compile` was run on the changed Python files; nothing else was run or tested.
