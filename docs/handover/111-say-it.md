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
  - Routed when `MartinVoice.enabled(context) && RvcEngine.available(context)` in SpeakForMe (removed in `118/1.1`) (`speak`), `PersonaAudioVault.kt` (`speakTts`), and `ActiveModeService.kt` (`speakForAgent` for non-opening-track `Outcome.Speak` lines with `fallbackText` when no live session or chat is active). Speak policy, timing, and proactive refusals are unchanged.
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

Before this change, speech output was spread across three separate Android `TextToSpeech` instances (SpeakForMe (removed in `118/1.1`), `PersonaAudioVault.kt`, and `MartinVoice.kt`), duplicated `MartinVoice.enabled(...) && RvcEngine.available(...)` checks (also in `ActiveModeService.kt`), and a separate live-conversation PCM path (`LiveSession.kt` -> `AndroidAudio.kt`) that never passed through the voice converter. Recorded clips and chimes were left untouched.

- **One TTS owner (`SystemVoice.kt`):** the only `TextToSpeech` instance in the app, with lazy init (15 s timeout), `speak` (per-caller rate, pitch, utterance id, audio usage, timeout, and audio focus), `synthesizeToFile` (30 s timeout), blocking fallback speaking for sequential sentences, `stop`, and `shutdown`.
- **One speaking decision (`Speaker.kt`):** `Speaker.say`, `Speaker.stop`, `Speaker.active`, and `Speaker.usesConvertedVoice`. Chooses `MartinVoice` when the Martin James voice is enabled and its files exist, else `SystemVoice`, and owns `ActiveModeService.holdListener` and the per-utterance timeout. SpeakForMe (removed in `118/1.1`) (`"gemini-speak"`, `USAGE_MEDIA`, 60 s timeout, `holdListener = true`), `PersonaAudioVault.kt` (`"persona-audio"`, `USAGE_MEDIA`, plugin rate/pitch, stops via `Speaker.stop`), `ActiveModeService.kt` (`speakForAgent` non-opening-track `fallbackText` lines, still falling back to `startSession` when the converted voice is off), and `SettingControls.kt` ("Hear it now") all go through `Speaker.say`.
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

## 1.21 Audio: the Small voice screen, cited as 111/1.21

The owner wants one simple screen to iterate on the small on-device Piper voice (make clips, train, hear, and try again) without navigating multiple Distill steps or tuning hidden settings.

- **Page and registration:** adds `Small voice` (id `audio_small_voice`, order 3) under the `Audio` group right after `Audition` and `Models` via `EXTRA_FEATURES` in `tools/persona_studio/features/audio/feature.py`. Implemented in `tools/persona_studio/features/audio/small_voice_ui.py` and `tools/persona_studio/features/audio/small_voice_handlers.py`. Uses four visible `gr.Group()` blocks stacked top to bottom rather than `tools/persona_studio/studio/wizard.py`, because the wizard hides all steps except the current one and the owner asked to see the whole loop at once.
- **Top summary and API:** shows a one-line summary (lines, clips, trained epoch, last export time) computed from disk and a `Refresh` button. Registered as `ui_audio_small_status`, returning just that summary line; clicking `Refresh` then refreshes all block details. Existing `ui_distill_*` and `ui_audio_*` API names are unchanged.
- **The four blocks (all statuses computed from disk and live process checks, never stored):**
  1. **Lines:** plain text box pre-filled from the saved line list or `starter_text` (`tools/persona_studio/voice/corpus_coach_en.txt`, 81 starter coach sentences), live line count underneath, and a `Save lines` button. No button to auto-add lines.
  2. **Make the clips:** voice model dropdown (default newest from `distill.names` using `stat` only) and pitch in semitones (default 0, -12 to 12), `Make the clips` and `Stop` buttons, and a progress box refreshed every 3 s by `gr.Timer` (e.g. clips done and estimated time left). Never prints the voice model name or its path in logs or status text.
  3. **Train the small voice:** `Train` (resumes from the last checkpoint if any) and `Stop` buttons, current epoch, plain status line, and last log line. Blocked with a plain message while clips are being made or another training is running (`require_no_training`).
  4. **Hear it:** line box defaulting to `DEFAULT_LINE` (first three sentences of `tools/persona_studio/reference/reference_words.txt` via `first_sentences`), `Hear the small voice now` button, result line (trial number, epoch, time), three side-by-side players (cached expressive input before, small voice after, and the Reference recording), and a history table of the last 5 exports (trial, epoch, time).
- **Clip-maker batch job and resume:**
  - `tools/persona_studio/voice/qwen_say.py` gains `--batch`, which calls `load_model` once from `mlx_audio.tts.utils` and writes numbered `000001.wav` ... clips atomically while skipping clips already on disk.
  - `tools/persona_studio/voice/small_voice_job.py` runs as a detached process spawned via `SPAWN` (survives page reloads, tracks pid and progress under the generated dataset folder, and is stopped via `KILL` on the process group). Phase 1 runs `qwen_say.py` `--batch` offline-first with online fallback. Phase 2 converts missing clips through your voice model via `tools/persona_studio/voice/distill_rvc.py` (using `jobs_payload` and `convert_command` so your voice model loads once) and keeps `metadata.csv` updated with `write_metadata`.
  - Editing lines invalidates only changed or removed indices; changing the selected voice model or pitch clears converted wavs while keeping unchanged expressive input wavs so re-conversion does not mix voices or pitches. Logs and error fields are sanitized to replace the voice model name and path with "your voice model".
- **What is reused and hidden defaults:** reuses `tools/persona_studio/features/distill/handlers.py` (`starter_text`, `start_training`, `stop_training`, `train_status`, `is_running`, `require_no_training`, `export`, `say`, `SPAWN`, `COMMAND_OF`, `KILL`, `RUN`), `tools/persona_studio/features/audio/handlers.py` (`DEFAULT_LINE`, `MODEL_INDEX_RATE`, `MODEL_F0_METHOD`, `QWEN_MODEL_DIR`, `QWEN_SCRIPT`, `_check_rvc`, `_normalize_pitch`, `_sanitize`, `model_dropdown_choices`, `newest_export`, `_run_reference`), and `tools/persona_studio/core/distill.py` (`names`, `checkpoints`, `dataset_check`, `model_files`, `jobs_payload`, `convert_command`, `write_metadata`, `engine_status`, `MIN_CLIPS`, `BASE_CKPT`, `PIPER_FILES`, `TRAIN_ENV`). Hidden names: dataset `small_voice` under `converted` and run `small_voice_run` under `train` (separate from earlier plain-Mac-voice data so voices are not mixed). Hidden defaults: `DEFAULT_EPOCHS` 200 (bumped by 200 when resuming at or past 200), `DEFAULT_BATCH` 16, `DEFAULT_ACCELERATOR` `mps`, `MODEL_INDEX_RATE` 0.5, `MODEL_F0_METHOD` `rmvpe`. Note: existing `export` overwrites the run's single export folder, while each trial's synthesized wav is kept under that export's `tries` folder and indexed in `trials.json`.
- **Bruno and tasks:** added `tools/persona_studio/bruno/audio/03_small_voice_status.bru` and `tools/persona_studio/bruno/audio/04_small_voice_status_result.bru`, the `audio-small-status` case in `scripts/studio.sh`, `tilt:studio-audio-small-status` and `studio:audio-small-status` in `mise.toml`, and `studio-audio-small-status` in `Tiltfile`.
- **Risks and status:** generating expressive speech and converting it takes about 18 s per line on the Mac (measured earlier for Qwen3-TTS plus conversion), so 1,000 lines takes roughly 5 hours. The starter list is only 81 clips, far below the ~1,000 clips Piper usually needs for a natural voice. Only `python3 -m py_compile` was run on the changed Python files; nothing was run or tested.

Follow-up size presets (still `111/1.21`): added one `Size` radio (`Quick` / `Small` / `Large`, default `Quick`) at the top of block 2 that applies to blocks 2 to 4, driven by `SIZES` in `tools/persona_studio/features/audio/small_voice_handlers.py`. `Quick` uses the first 30 lines and 30 training epochs (`small_voice_run_quick`, estimate: about 10 minutes of clips and a short train); `Small` uses the first 150 lines and 100 epochs (`small_voice_run_small`, estimate: about an hour); `Large` uses all lines and 200 epochs (`small_voice_run_large`, estimate: hours). Clip making takes about 18 s per line measured; training time is unmeasured and labelled as such on the page. Making clips passes a prefix file (`job_lines.txt`) to `tools/persona_studio/voice/small_voice_job.py` so earlier clips are reused across sizes and a smaller size never deletes later clips; training writes `metadata.csv` to exactly the first N lines whose clips exist and passes the size's epoch count to `start_training` (batch stays hidden) inside that size's own run folder. Exporting and speaking happen per size, `trial_rows` shows the last 5 exports across all sizes with a `Size` column, and `summary_line` (`ui_audio_small_status`, now taking the size string) reports the selected size and its counts. `tools/persona_studio/bruno/audio/03_small_voice_status.bru` was updated to send `Quick`. Only `python3 -m py_compile` was run on the changed Python files; nothing else was run or tested.

## 1.22 Audition tweaks and one recipe for the small voice, cited as 111/1.22

The owner wants the small voice to match the original reference recording as closely as possible using the same words as Audition, and asked for a tidy place to tweak the voice recipe and share it automatically with Small voice.

- **Audition tweaks (`tools/persona_studio/features/audio/ui.py`, `tools/persona_studio/features/audio/handlers.py`):** added one collapsed `Tweaks` accordion below the Voice model and Pitch controls with plain labels and defaults:
  - Voice model strength (index rate): slider 0.0 to 1.0, step 0.05, default 0.5 (`MODEL_INDEX_RATE`).
  - Pitch tracker: dropdown from `distill.F0_METHODS` (`rmvpe`, `fcpe`, `crepe-tiny`), default `rmvpe` (`MODEL_F0_METHOD`). Only values accepted by `distill.settings` are offered.
  - Expressive speaker: dropdown populated by `load_qwen_speakers` from `tools/persona_studio/models/expressive-tts/qwen3-tts-1.7b-customvoice-8bit/config.json` (falling back to Aiden and Ryan), default `Aiden` (`DEFAULT_EXPRESSIVE_VOICE`).
  - Expressive style: text box defaulting to `DEFAULT_EXPRESSIVE_STYLE` ("Speak softly and warmly, at a slow, measured pace, with natural pauses and gentle emphasis.").
  - Expressive speed: slider 0.7 to 1.2, step 0.05, default 1.0 (`DEFAULT_EXPRESSIVE_SPEED`), passed to `tools/persona_studio/voice/qwen_say.py` as `--speed` when changed from 1.0.
  - Mac voice: dropdown from `mac_voices`, defaulting to `_pick_plain_voice`.
  - Small voice pace (length scale, higher is slower): slider 0.8 to 1.4, step 0.05, default 1.0 (`DEFAULT_SMALL_LENGTH_SCALE`), passed to `say` as the inverse speed argument (`distill.synth_command`).
  - Small voice variation (noise scale): slider 0.3 to 0.9, step 0.01, default 0.667 (`DEFAULT_SMALL_NOISE_SCALE`), passed to `say` as noise scale when changed from 0.667.
  - Buttons `Reset tweaks` (`reset_tweaks`) and `Use these for the Small voice` (`use_for_small_voice`). All tweak values are appended after pitch on `audition` (`ui_audio_audition`), preserving earlier positional order; `tools/persona_studio/bruno/audio/01_audition.bru` sends defaults for all arguments.
- **Qwen3-TTS optional flags (`tools/persona_studio/voice/qwen_say.py`, `tools/persona_studio/voice/small_voice_job.py`):** `qwen_say.py` now parses optional `--voice`, `--instruct`, and `--speed` flags for both single-file and `--batch` modes while keeping default behaviour unchanged when omitted. `small_voice_job.py` forwards those values from `clip_spec.json`.
- **One shared recipe file:** `save_audition_settings` writes the current model, pitch, index rate, pitch tracker, expressive speaker, expressive style, and expressive speed atomically to `AUDITION_SETTINGS_FILE` inside the git-ignored `tools/persona_studio/reference/` folder, both when clicking `Use these for the Small voice` and automatically on every Play. `format_recipe_summary` never prints the voice model folder name.
- **Small voice page (`tools/persona_studio/features/audio/small_voice_ui.py`, `tools/persona_studio/features/audio/small_voice_handlers.py`):**
  - Default lines now start with the sentences of `tools/persona_studio/reference/reference_words.txt` (`reference_sentences`), followed by the starter coach lines from `starter_text`, with a note stating how many leading lines come from the reference words.
  - Block 2 drops the duplicate interactive model and pitch controls in favour of one read-only recipe summary loaded via `load_audition_settings` ("change it on Audition", falling back to defaults if the file does not exist). Changing expressive speaker, style, or speed invalidates expressive and converted clips; changing only voice model, pitch, index rate, or pitch tracker keeps unchanged expressive clips and clears only converted clips.
  - Block 4 defaults to `DEFAULT_LINE` (first three reference sentences) and orders the players as Reference first, then Expressive input (before, cache keyed by speaker, style, speed, and line), then Small voice (after). No automatic closeness metric was added.
- **Overfitting note and verification:** training on only the reference sentences makes the small voice good at those exact sentences (overfitting); speaking new text well requires many more lines. Because Quick, Small, and Large cover the first N lines, keep the reference sentences first. Only `python3 -m py_compile` was run on the changed Python files; nothing else was run or tested.

## 1.23 Audition: pick the small voice and the models, cited as 111/1.23

The owner wants to compare the latest or an older small voice export and switch between downloaded expressive models, voice models, Mac voices, and speakers right from Audition.

- **What is pickable (`tools/persona_studio/features/audio/ui.py`, `tools/persona_studio/features/audio/handlers.py`):**
  - **Small voice** export (visible main control): lists every export under `distill.names` (`export`) newest first via `small_voice_choices` (`stat` only for ordering and export date), showing run name, size (`Quick`, `Small`, or `Large` when the folder ends in `_quick`, `_small`, or `_large`), and local export timestamp, defaulting to newest. Choosing an export updates the Small voice caption (run, size if present, export time, and `epoch` when recorded in `provenance.json`, else "early version") and routes the Small voice player through that export. Per-trial wavs are not listed.
  - **Expressive model** (visible main control): lists subfolder names under `tools/persona_studio/models/expressive-tts/` via `expressive_model_choices` (defaulting to `qwen3-tts-1.7b-customvoice-8bit`). `tools/persona_studio/voice/qwen_say.py` gains optional `--model` for both single-file and `--batch` modes and reports plainly when a folder cannot be loaded or run.
  - **Voice model** (visible main control): existing dropdown defaulting to newest.
  - **Mac voice** and **Expressive speaker** (inside `Tweaks`): existing dropdowns; `load_qwen_speakers` reads `config.json` from the selected expressive model folder.
  - **Refresh lists** button refreshes Voice model, Small voice export (and caption), Expressive model, and Mac voice together, matching `load_page`.
- **API, recipe, and Small voice invalidation:** `audition` (`ui_audio_audition`) appends `small_voice_export` and `expressive_model` after the existing tweak arguments (13 total inputs); `tools/persona_studio/bruno/audio/01_audition.bru` sends empty strings for both (newest/default). `save_audition_settings` and `load_audition_settings` persist `small_export` and `expressive_model` alongside the existing recipe fields; `format_recipe_summary` shows the expressive model name (never the voice model folder name). `tools/persona_studio/features/audio/small_voice_handlers.py` and `tools/persona_studio/voice/small_voice_job.py` forward `expressive_model` to `qwen_say.py` `--batch` and cached previews, and changing `expressive_model` invalidates expressive and converted clips so voices are never mixed.
- **Verification:** only `python3 -m py_compile` was run on the changed Python files; nothing else was run or tested.

## 1.24 Audition and Small voice redesigned, cited as 111/1.24

Simplifies Audition around the real target pipeline and gives Small voice ownership of small-voice playback tuning.

- **Audition layout (`tools/persona_studio/features/audio/ui.py`, `tools/persona_studio/features/audio/handlers.py`):**
  - Top to bottom: `Line to say` (with presets and `Use the full reference words`); a `Recipe` group with visible Voice model, Pitch, Expressive speaker, and Expressive style, a collapsed `Tweaks` accordion (index rate, pitch tracker, expressive speed, Mac voice, expressive model), and buttons `Play`, `Reset tweaks`, and `Save this recipe for the small voice`; a `Listen` row of four players (Reference, Plain Mac voice, Expressive voice, and Expressive voice through your voice model, captioned "this is what the small voice trains on"); and a `Small voice` row containing only the export picker (newest first) with `Refresh lists`, player, caption, and result line.
  - **What was removed:** the robotic "Mac voice through your voice model" player and its generation inside `audition`, plus the small-voice pace and variation sliders from Audition.
- **Save-on-button rule:** `audition` (`ui_audio_audition`) no longer writes `AUDITION_SETTINGS_FILE`. Only `Save this recipe for the small voice` (`save_recipe_button`) writes it atomically (keeping the same recipe fields as before minus the removed small-voice pace/variation settings) and prints "Saved. The Small voice screen will use this recipe." Below the buttons, `saved_recipe_markdown` shows the currently saved recipe (never printing the voice model folder name) and `unsaved_recipe_note` shows "Not saved yet" whenever current controls differ from the saved file.
- **Small-voice tune file:** Pace (`length_scale`, 0.8 to 1.4, default 1.0) and Variation (`noise_scale`, 0.3 to 0.9, default 0.667) moved to block 4 `Tune and hear` in `tools/persona_studio/features/audio/small_voice_ui.py` and `tools/persona_studio/features/audio/small_voice_handlers.py`. `save_small_voice_tune` writes them atomically to `SMALL_VOICE_TUNE_FILE` (inside the git-ignored `tools/persona_studio/reference/` folder), read by both `hear_small_voice` and Audition's small voice player (`_run_small`).
- **Small voice screen:** block 2 keeps the read-only recipe line ("change it on Audition", or "No recipe saved yet: save one on Audition" when `has_saved_audition_settings` is false, falling back to defaults). Block 4 keeps Reference, Expressive input (before), and Small voice (after), and its trials table now lists every trial across all sizes (`trial_rows`); clicking any row triggers `play_selected_trial` to play that trial's wav.
- **API and Bruno:** `audition` (`ui_audio_audition`) now takes 11 inputs (line, model, pitch, index rate, pitch tracker, expressive speaker, expressive style, expressive speed, Mac voice, expressive model, small voice export) and returns 4 audio paths and 4 result texts. `tools/persona_studio/bruno/audio/01_audition.bru` sends defaults for those 11 inputs. `ui_audio_small_status` is unchanged.
- **Verification:** only `python3 -m py_compile` was run on the changed Python files; nothing else was run or tested.

## 1.25 Audition as labelled stages, curated catalogue, recipes, in-place downloads, tidy files, cited as 111/1.25

Rebuilds Audition around self-contained labelled pipeline stages backed by a curated catalogue, named recipes, explicit click-to-download support, and tidy folders.

- **Curated catalogue (`tools/persona_studio/features/audio/catalogue.py`):** pure data module defining `Stage` and `Option` (`id`, `label`, `kind`, `source`, `download_bytes`, `size_note`, `licence`, `folder`, `settings`) across five stages:
  1. `Reference`: static sample recording, no options.
  2. `Plain voice`: `None`, `Mac voice` (`mac_voice`).
  3. `Expressive voice`: `None`, `Qwen3-TTS 1.7B CustomVoice 8-bit` (repo `mlx-community/Qwen3-TTS-12Hz-1.7B-CustomVoice-8bit`, `3,080,141,538` bytes, Apache-2.0 per its model card, settings speaker/style/speed), `Kokoro-82M (bf16, MLX)` (repo `mlx-community/Kokoro-82M-bf16`, about 389 MB marked "about", Apache-2.0 per its model card, not yet wired to a runner), plus any extra subfolder under `tools/persona_studio/models/expressive-tts/` shown as `other:` (size and licence unknown).
  4. `Voice model`: `None`, `Your voice model` (RVC v2, settings model/pitch/index rate/pitch tracker).
  5. `Small voice`: `None`, plus every export newest first.
  Any stage set to `None` is skipped and reports `"skipped (None)"`.
- **Audition stage blocks (`tools/persona_studio/features/audio/ui.py`, `tools/persona_studio/features/audio/handlers.py`):** removes the global Tweaks accordion. Each stage is a separate `gr.Group` with a left border (`Step N: <name>`, one-line description, option dropdown, ONLY the selected option's settings directly underneath, player, and result line). `Play` runs stages in order; Step 4 converts Step 3's output, or Step 2's output if Step 3 is `None`, and reports plainly if both are `None`.
- **In-place download rule (`tools/persona_studio/voice/fetch_model.py`, `start_download`, `download_box_state`):** when a selected option has a `source` and is not on disk, Step 3 shows a box stating label, size, source, licence, and a `Download` button. `Play` never downloads silently; clicking `Download` is the owner's approval. Downloads run in a background thread using `huggingface_hub.snapshot_download` when installed in the studio venv, else the existing offline-first `uv` subprocess calling `voice/fetch_model.py` with online fallback. Progress is polled every 3 s by `gr.Timer`; total bytes are checked against `download_bytes` when known and mismatches are reported without deleting files.
- **Named recipes (`tools/persona_studio/features/audio/recipes.py`):** top Recipe bar with saved recipes dropdown, `Load`, name box, `Save as`, `Delete` (with `Confirm delete`), and `"Not saved yet"` indicator when controls differ from the loaded recipe. Recipes are stored atomically as JSON files inside the git-ignored `tools/persona_studio/recipes/` folder, saving only each stage's selected option and its own settings. `migrate_legacy_settings` migrates an existing legacy settings file to `recipes/first.json` once without deleting the original. `tools/persona_studio/features/audio/small_voice_ui.py` and `tools/persona_studio/features/audio/small_voice_handlers.py` add a `Recipe` dropdown labelled `"Recipe used for the clips:"`, use that recipe's stage 3 and 4 settings for clip making and previews, and record the recipe name in `convert.json`, `recipe.json`, and `trials.json` (the trials table adds a `Recipe` column).
- **File layout (`tools/persona_studio/features/audio/paths.py`):** documents and returns every path without touching `tools/persona_studio/work/`: downloaded models under `tools/persona_studio/models/` (per purpose and option id), named recipes under `tools/persona_studio/recipes/`, owner reference files under `tools/persona_studio/reference/` with helper caches under `_cache` (`migrate_reference_caches` moves existing caches idempotently without deletion), and new Audition/Small voice outputs under `tools/persona_studio/generated/` (both `recipes/` and `generated/` added to `.gitignore`). Updated `tools/persona_studio/voice/transcribe_reference.py`, `tools/persona_studio/voice/clean_reference.py`, `tools/persona_studio/voice/qwen_say.py`, and `tools/persona_studio/features/audio/models_ui.py` accordingly.
- **API and Bruno:** `audition` (`ui_audio_audition`) now takes 13 inputs (line plus each stage's option and settings) and returns 4 audio paths and 4 result texts; `tools/persona_studio/bruno/audio/01_audition.bru` sends defaults (empty strings = defaults). `ui_audio_small_status` is preserved.
- **Verification:** only `python3 -m py_compile` was run on the changed Python files; nothing else was run or tested.

## 1.26 A Play button on each Audition stage, cited as 111/1.26

Adds a `Play this step` button to Steps 2 to 5 on Audition so the owner can test one stage at a time without re-running the whole chain.

- **Buttons and behaviour (`tools/persona_studio/features/audio/ui.py`, `tools/persona_studio/features/audio/handlers.py`):**
  - Steps 2 (`Plain voice`), 3 (`Expressive voice`), 4 (`Voice model`), and 5 (`Small voice`) each get a `Play this step` button directly under that stage's settings and above its player, wired with `api_name=False` to `play_plain_step`, `play_expressive_step`, `play_voice_model_step`, and `play_small_voice_step`. Each reuses the existing `_run_plain`, `_run_expressive`, `_run_model_on_wav`, and `_run_small` helpers and updates only that stage's player and result line. Missing-download rules are unchanged (never downloads silently).
  - The top button is renamed `Play all steps` and keeps `audition` (`ui_audio_audition`) with the exact same 13 inputs and 8 outputs, so `tools/persona_studio/bruno/audio/01_audition.bru` stays valid.
- **Session states and Step 4 upstream input:** adds four `gr.State` values (`last_plain_audio`, `last_expr_audio`, `last_vm_audio`, `last_small_audio`), updated both by per-stage plays and after `Play all steps` completes. `play_voice_model_step` uses the most recent Step 3 audio if present on disk, else Step 2's; if neither exists yet it generates the nearest non-`None` upstream stage (Step 3, else Step 2) and appends a plain note to Step 4's result line ("used a fresh Expressive voice as input" or "used a fresh Plain voice as input"). If both upstream stages are `None`, it reports "Nothing to convert: set Step 2 or Step 3."
- **Pitch tracker help text:** adds a one-line caption directly under the `Pitch tracker` dropdown in Step 4: "algorithm for finding the voice pitch; rmvpe is the default" (since `core/distill.py` and `voice/distill_rvc.py` list `F0_METHODS` without documenting algorithm details).
- **Verification:** only `python3 -m py_compile` was run on the changed Python files; nothing else was run or tested.

## 1.27 The Reference page: one reference per step, cited as 111/1.27

Owner intent: each step should have a reference file optimised for that step, stripped down and transformed for that step, so every parameter decision is guided by measured numbers rather than guesswork, with a dedicated `Reference` page that builds those files and never mixes steps.

- **Analysis script (`tools/persona_studio/voice/reference_analyze.py`):** runs inside the conversion engine venv (`venv_python` in `tools/persona_studio/core/distill.py`, which already has `librosa`, `numpy`, and `soundfile`), setting `KMP_DUPLICATE_LIB_OK` and `OMP_NUM_THREADS` like `tools/persona_studio/voice/distill_rvc.py`. Supports `build` and `measure`, printing one `STUDIO-RESULT` JSON line with plain measured acoustic numbers: trimmed speech duration, median f0 (Hz) and 10th-90th percentile range and std in semitones (`librosa.pyin`, 60-500 Hz), speaking rate (words per second from `reference_words.txt` or `--words`), pause share and mean pause length, 5-band long-term average spectrum percentages (<300, 300-1k, 1k-3k, 3k-6k, >6k Hz), and RMS loudness (dBFS).
- **Four per-step reference files (under the git-ignored `tools/persona_studio/reference/` folder, in `steps`):**
  - `step2_plain`: exact reference words (`words.txt`, no audio) and `basis.txt`.
  - `step3_delivery`: harmonic hum synthesised from the reference f0 contour (unvoiced = silence) shaped by the reference energy envelope at 24 kHz (`delivery.wav`), plus `delivery.json` (rate, pause share, pitch variation) and `basis.txt`.
  - `step4_timbre`: 10 s of noise shaped by the smoothed long-term average spectrum at -20 dBFS (`timbre.wav`), plus `pitch_target.json` (median f0, percentile range, spectrum bands) and `basis.txt`.
  - `step5_pace`: reference with pauses longer than 400 ms shortened to 400 ms and silences trimmed (`pace.wav`), plus `pace.json` (tightened words per second and mean pause) and `basis.txt`.
- **Reference page (`tools/persona_studio/features/audio/reference_ui.py`, `tools/persona_studio/features/audio/reference_handlers.py`):** registered first in the `Audio` group (`id="audio_reference"`, `title="Reference"`, `order=0`) via `EXTRA_FEATURES` in `tools/persona_studio/features/audio/feature.py`. Top bar has `Build the reference files` (background subprocess polled every 3 s by `gr.Timer`, registered as `ui_audio_reference_build`) and `Refresh`. Below are four self-contained blocks (`Step 2: Plain voice`, `Step 3: Expressive voice`, `Step 4: Voice model`, `Step 5: Small voice`), each with what it decides, plain basis text, reference file/table, and `Measure my latest output` showing a `Measure | Reference (measured) | Your output (measured) | Difference` table and an arithmetic suggested change only for that step's own settings:
  - Step 2: plain voice only gives the words.
  - Step 3: speed ratio `out_rate/ref_rate` (suggesting an Expressive speed value and noting style pauses when pause share differs by more than 5 points).
  - Step 4: pitch shift in semitones = `round(12 * log2(ref_median_f0 / out_median_f0))` (noting the current saved recipe pitch when present).
  - Step 5: pace ratio `out_rate/ref_rate` applied to the current length scale.
- **Honesty line:** "These are measurements, not a score of 'how close': your ears decide; use the numbers to choose which way to move a setting." Every number is labelled `measured`.
- **Audition integration and task wiring:** `tools/persona_studio/features/audio/handlers.py` records each step's latest output and word count via `_record_latest_step` (in `AUDITION_LATEST_FILE`) and exposes compact per-step references (`step_references_ui`) shown above each stage's player in `tools/persona_studio/features/audio/ui.py` only when built (no accordions). Added `tools/persona_studio/bruno/audio/05_reference_build.bru`, `tools/persona_studio/bruno/audio/06_reference_build_result.bru`, the `reference-build` case in `scripts/studio.sh`, `tilt:studio-reference-build` and `studio:reference-build` in `mise.toml`, and `studio-reference-build` in `Tiltfile`.
- **Verification:** only `python3 -m py_compile` was run on the changed and created Python files; nothing else was run or tested.

## 1.28 Auto-tune the recipe from the reference numbers, cited as 111/1.28

Adds a standalone `Auto-tune the recipe` block at the top of the `Reference` page and a background worker that derives Step 3 speed, at most one Step 3 pause phrase, and Step 4 pitch from the measured reference numbers rather than manual guesses.

- **Worker (`tools/persona_studio/voice/autotune_job.py`):** detached subprocess spawned via `SPAWN` by `start_autotune` in `tools/persona_studio/features/audio/reference_handlers.py`, reusing `tools/persona_studio/voice/qwen_say.py`, `tools/persona_studio/voice/reference_analyze.py` (`measure` inside the conversion engine venv), and `tools/persona_studio/voice/distill_rvc.py` (via `jobs_payload` and `convert_command` in `tools/persona_studio/core/distill.py`). Logs, state, and report never print the voice model folder name or path.
- **Algorithm and tolerances:** runs up to `max_rounds` (default 4, clamped 1 to 8):
  - Generates Step 3 expressive audio for the line (default `DEFAULT_LINE`, first three reference sentences) and measures it with `--words`.
  - **One-time pause-share check:** if pause share differs from the reference by more than 5 percentage points (`PAUSE_TOLERANCE`), appends `"with slightly longer natural pauses"` or `"with short natural pauses"` to the style text once, regenerates, and re-measures. This is the only automatic text change.
  - **Speed:** when speaking rate differs from the reference by more than 5% (`RATE_TOLERANCE`), updates `speed` to `speed / (out_rate / ref_rate)`, clamped to 0.6 to 1.4 (`MIN_SPEED`, `MAX_SPEED`).
  - **Pitch:** converts the Step 3 wav through your voice model, measures median f0, and when error exceeds 0.5 semitones (`PITCH_TOLERANCE_ST`), updates `pitch` to `pitch + round(12 * log2(ref_median_f0 / out_median_f0))`, clamped to -12 to 12 (`MIN_PITCH`, `MAX_PITCH`).
  - Stops early when speaking rate is within 5% and median f0 is within 0.5 semitones. Keeps the round with the smallest combined relative error (`_round_error`), saves it via `tools/persona_studio/features/audio/recipes.py`, and writes every round's measurements and final decision to `report.json` inside `AUTOTUNE_DIR` (`tools/persona_studio/generated/`).
- **UI, API, and task wiring:** `tools/persona_studio/features/audio/reference_ui.py` adds `Auto-tune the recipe` at the top with a recipe name box (default `tuned`), `Auto-tune` button (`api_name="ui_audio_autotune"`, inputs: recipe name, line, model, expressive speaker, max rounds; the last four are hidden widgets so the block stays clean), progress text polled by `gr.Timer`, saved recipe name, and a per-round table (`Round`, `Speed`, `Pitch`, `Rate ratio`, `Median pitch error (st)`, `Pause share`, `Chosen`). Added `tools/persona_studio/bruno/audio/07_autotune.bru`, `tools/persona_studio/bruno/audio/08_autotune_result.bru` (no model name in body), `audio-autotune` in `scripts/studio.sh`, `tilt:studio-audio-autotune` and `studio:audio-autotune` in `mise.toml`, and `studio-audio-autotune` in `Tiltfile`.
- **Slider ranges:** widened Small voice `Pace` (`length_scale`) to 0.8 to 1.8 in `tools/persona_studio/features/audio/small_voice_ui.py`, `tools/persona_studio/features/audio/handlers.py`, and the Step 5 suggestion clamp in `tools/persona_studio/features/audio/reference_handlers.py`. Widened `Expressive speed` to 0.6 to 1.4 in `tools/persona_studio/features/audio/ui.py`, `tools/persona_studio/features/audio/handlers.py`, and the Step 3 suggestion clamp so auto-tuned speeds are not clipped.
- **Verification:** only `python3 -m py_compile` was run on the changed and created Python files; nothing else was run or tested.

## 1.30 Shrink the small voice for Android (int8), cited as 111/1.30

Adds dynamic int8 quantization to phone packaging so the exported Piper voice (about 63.5 MB in fp32) can be shrunk for on-device use without modifying the existing `prepare_phone` API.

- **Quantization (`tools/persona_studio/voice/prepare_phone.py`):** adds an optional `--int8` flag alongside the existing `prepare` command. After writing metadata to `model.onnx` (fp32), it runs `quantize_dynamic` (`QuantType.QInt8`) with `op_types_to_quantize=["MatMul", "Gemm"]` (leaving `Conv` layers in fp32 to limit accuracy loss), re-attaches the same sherpa-onnx metadata keys via `_apply_metadata` (because quantization drops them), writes `model_int8.onnx`, and records `variant`, `fp32_bytes`, and `int8_bytes` in `voice.json`. Accuracy of the int8 voice is unverified until heard on the phone.
- **Handler, UI, and API (`tools/persona_studio/features/audio/phone_handlers.py`, `tools/persona_studio/features/audio/small_voice_ui.py`):** adds `prepare_phone_small` (`ui_audio_prepare_phone`, leaving `ui_distill_prepare_phone` unchanged). Picks the chosen size's export (default `Small`, falling back to the newest export), runs `prepare_phone.py` with `--int8` into the git-ignored `app/src/main/assets/voice-local/martin/` folder, copies the same package into `tools/persona_studio/generated/` (under `phone/<size>`), and returns both byte sizes plus the push command. Adds a `Prepare for the phone` button and status box under block 4 of the `Small voice` screen.
- **Bruno and push task:** added `tools/persona_studio/bruno/audio/09_prepare_phone.bru` and `tools/persona_studio/bruno/audio/10_prepare_phone_result.bru`, cases `audio-prepare-phone` and `voice-phone-push` in `scripts/studio.sh`, `tilt:studio-audio-prepare-phone`, `studio:audio-prepare-phone`, `tilt:studio-voice-phone-push`, and `studio:voice-phone-push` in `mise.toml`, and corresponding steps in `Tiltfile`. Pushing uses `adb push` inside `scripts/studio.sh` to copy `model_int8.onnx` (renamed to `model.onnx`), `tokens.txt`, `voice.json`, and `espeak-ng-data` to `/sdcard/Android/data/com.kbhatiya999.jarvis/files/voice-direct/martin/`, printing only file names and sizes and exiting 1 if no phone is connected.
- **Verification:** only `python3 -m py_compile` was run on the changed and created Python files; nothing else was run or tested.

## 1.31 The small voice on the phone, cited as 111/1.31

Wires our own trained small synthetic voice ("Martin James", labelled AI) into the restored streaming sherpa-onnx path behind the `Speaker.kt` seam, removing the obsolete stock multi-voice picker.

- **Direct streaming engine (`DirectVoice.kt`):**
  - Fixed voice folder `context.getExternalFilesDir("voice-direct")/martin/` (`model.onnx`, `tokens.txt`, `espeak-ng-data/`, and optional `voice.json`). Removed the voice list/picker (`voices`, `selectedVoice`, `setSelectedVoice`) and the `martin_voice_direct` preference; if required files are missing, `DirectVoice.available` returns `false` and speech falls back to `SystemVoice.kt` with the reason logged.
  - Reads `length_scale`, `noise_scale`, `noise_scale_w` (defaults `1.0`, `0.667`, `0.8`) and `label` from `voice.json`, invalidating the cached `OfflineTts` when `model.onnx`, `voice.json`, or those parameters change.
  - Removed the 7 kHz one-pole low-pass filter; keeps a fixed `0.9f` output gain to avoid clipping, sentence splitting (`SpeechBackend.kt`), `180 ms` trailing silence per sentence, `stop()`, `busyMs()`, `release()` from `JarvisApp.kt` `onTrimMemory`, and fallback to `SystemVoice.kt`.
  - Logs `cold_load_ms`, `first_audio_ms`, `rtf`, and process memory after cold load (`mem_pss_kb`, `java_used_kb`, `java_max_kb`) via `JarvisLog` under tag `DirectVoice`. Exposes `lastFirstAudioMs` (cleared on each stream start and recorded on the first direct audio chunk).
- **Seam and settings UI (`Speaker.kt`, `SpeakerAudio.kt`, `MartinVoice.kt`, `SettingControls.kt`, `docs/ui-design/requirements.md`):**
  - Keeps the `martin-voice` toggle ("Martin James voice") and routing (`DirectVoice.kt` -> `MartinVoice.kt` -> `SystemVoice.kt`).
  - Engine choices are plain: `"Small voice (fast, default)"` and `"Converted (slower, needs the big model files)"`. Removed the voice `ChoiceRow`.
  - Status line reports whether the small voice files exist (`model.onnx` size in MB) and the `voice.json` AI label, or states that it falls back to the normal voice when missing.
  - `"Hear it now"` speaks `"Good morning. Let us pick one clear thing to do next."` through `Speaker.say` and appends `(first_audio_ms=...)` when the direct small voice ran and recorded a value.
- **Studio packaging (`tools/persona_studio/features/audio/phone_handlers.py`):**
  - `prepare_phone_small` now updates `voice.json` atomically with `length_scale` and `noise_scale` from `tools/persona_studio/reference/small_voice_tune.json` (defaults `1.0` / `0.667`) before copying to `generated/phone/<size>/`.
- **Gradle and AAR check (`app/build.gradle.kts`):**
  - Uses `com.microsoft.onnxruntime:onnxruntime-android:1.28.0`, `pickFirsts += "**/libonnxruntime.so"`, and existing `abiFilters` (`arm64-v8a`, `armeabi-v7a`, unchanged; both are present in the AAR).
  - Fails fast with `GradleException` if the AAR is absent: `"Missing third_party/sherpa/sherpa-onnx-2.0.4.aar: see docs/handover/111-say-it.md 1.31"`.
  - Verified with `javap` on `classes.jar` extracted from `third_party/sherpa/sherpa-onnx-2.0.4.aar`: `OfflineTts`, `OfflineTtsConfig`, `OfflineTtsModelConfig`, `OfflineTtsVitsModelConfig`, `generateWithCallback`, `sampleRate`, and `release` match `DirectVoice.kt`.
- **How to get the files:**
  1. Download `https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar` (`58117176` bytes) into `third_party/sherpa/` (already present locally; git-ignored).
  2. Run `mise run tilt:studio-audio-prepare-phone` to export and quantize the voice with the saved `small_voice_tune.json` pace and variation.
  3. Run `mise run tilt:studio-voice-phone-push` to push `model.onnx` (int8), `tokens.txt`, `voice.json`, and `espeak-ng-data/` to `/sdcard/Android/data/com.kbhatiya999.jarvis/files/voice-direct/martin/`.
- **Verification:** nothing was compiled, built, run, or tested in this lane (only `javap` on the AAR `classes.jar` and `python3 -m py_compile` on `tools/persona_studio/features/audio/phone_handlers.py`).

## 1.38 Ship the small voice inside the APK, cited as 111/1.38

Bundles the trained small voice inside the APK under `app/src/main/assets/voice-local/martin/` so users do not download anything, and shrinks the APK by dropping the duplicate int8 model and 32-bit native libraries.

- **What is bundled and sizes:** `model.onnx` (fp32, about 64 MB; local file is 63,516,181 bytes), `espeak-ng-data/` (about 19 MB, 373 files), `tokens.txt` (under 1 KB), and `voice.json` (includes `"bundle_id"`).
- **First-run copy and `bundle_id` rule (`BundledVoice.kt`, `DirectVoice.kt`, `JarvisApp.kt`):**
  - `BundledVoice.ensureAsync` runs off the main thread on a single daemon executor (`bundled-voice-copy`), started from `JarvisApp.kt` (`onCreate`) and also triggered lazily from `DirectVoice.kt` (`available` and `status`). At most one check/copy runs per process (retries on a later call only if `getExternalFilesDir` returned `null`).
  - If `assets/voice-local/martin/` is absent or lacks required files (`model.onnx`, `tokens.txt`, `espeak-ng-data`), it logs `event=bundle_absent` and does nothing.
  - Otherwise it copies the asset folder recursively into `getExternalFilesDir("voice-direct")/martin/` **only** when the installed folder is missing/incomplete or its `voice.json` `"bundle_id"` differs from the asset `voice.json` `"bundle_id"`. A copy pushed by `mise run tilt:studio-voice-phone-push` without `"bundle_id"` counts as differing, so the bundled voice replaces it once on the next app start.
  - Copies into a sibling `.tmp` directory first, verifies completeness, swaps via `.old` backup and rename so readers never see a half-copied folder, deletes `.old` (or restores it if the final rename fails), and logs `event=bundle_copied`, `bundle_id`, `bytes`, and `copy_ms` via `JarvisLog` under tag `DirectVoice`. While copying, `DirectVoice.kt` falls back to `SystemVoice.kt`.
- **Single model file and `bundle_id` (`tools/persona_studio/voice/prepare_phone.py`, `tools/persona_studio/features/audio/phone_handlers.py`, `scripts/studio.sh`):**
  - Only one `model.onnx` (fp32) is produced and bundled; `model_int8.onnx` is no longer built by default or copied (int8 saved only ~0.4 MB / on the local export was 63,898,880 bytes vs 63,516,181 bytes for fp32). The `--int8` code path remains in `tools/persona_studio/voice/prepare_phone.py` defaulting OFF, and stale `model_int8.onnx` files are removed from both `app/src/main/assets/voice-local/martin/` and `generated/phone/<size>/` on prepare.
  - `tools/persona_studio/voice/prepare_phone.py` computes `bundle_id` as the first 12 hex characters of SHA-256 over `model.onnx` bytes followed by `tokens.txt` bytes and writes it into `voice.json` (preserved when `prepare_phone_small` applies `small_voice_tune.json`).
  - `scripts/studio.sh` (`voice-phone-push`) now pushes `model.onnx` (instead of `model_int8.onnx`) along with `tokens.txt`, `voice.json`, and `espeak-ng-data/`. The Studio Prepare button and Bruno flow (`tools/persona_studio/bruno/audio/09_prepare_phone.bru`, `tools/persona_studio/bruno/audio/10_prepare_phone_result.bru`) keep working unchanged.
- **arm64-v8a only (`app/build.gradle.kts`):** `ndk { abiFilters += listOf("arm64-v8a") }`. 32-bit phones (`armeabi-v7a`) are no longer supported; saves about 40 MB. Keeps `pickFirsts += "**/libonnxruntime.so"` harmlessly and keeps the `GradleException` for missing `third_party/sherpa/sherpa-onnx-static-link-onnxruntime-1.13.8.aar`.
- **Docs (`docs/ui-design/requirements.md`):** Martin James voice line states the small voice is bundled in the APK and nothing is downloaded.
- **Caveats and licences:**
  - **CI caveat:** `app/src/main/assets/voice-local/` is git-ignored (`.gitignore`), so a GitHub Actions build has no voice unless the files are supplied.
  - **What never ships:** the voice converter files (`voice-rvc`) and the owner's voice model (`tools/persona_studio/work/`) never ship.
  - **Licence note:** `espeak-ng-data/` carries GPL terms (alongside Piper's GPL-3.0 note in `111/1.6`); review before distributing the APK beyond the owner's phone.
- **Verification:** nothing was compiled, built, run, or tested (only `python3 -m py_compile` on `tools/persona_studio/voice/prepare_phone.py` and `tools/persona_studio/features/audio/phone_handlers.py`).

## 1.39 Play buttons: unmake and remake, cited as 111/1.39

Layout-only fix so play controls are always visible without scrolling (all existing handlers and API signatures stay unchanged, including the 13-input `ui_audio_audition`).

- **Sticky play bar CSS (`STAGE_CSS` in `tools/persona_studio/features/audio/ui.py`):** adds `.sticky-play-bar` (`position: sticky`, `top: 0`, `z-index: 40`, solid theme background, bottom border and subtle shadow), shared with `tools/persona_studio/features/audio/small_voice_ui.py`.
- **Audition (`tools/persona_studio/features/audio/ui.py`):** moves **Line to say**, presets, **Use the full reference words**, and the primary **Play all steps** button into the sticky bar at the top of the page (above the Recipe bar). Replaces every bottom-of-block `Play this step` button on Steps 2 to 5 with a single `Play step 2`, `Play step 3`, `Play step 4`, or `Play step 5` button on the same row as that step's heading.
- **Small voice (`tools/persona_studio/features/audio/small_voice_ui.py`):** puts the summary, **Refresh**, **Line to hear**, and the primary **Play the small voice** button in the sticky bar at the top of the page, moves `hear_result` and the three side-by-side players (**Reference**, **Expressive input (before)**, **Small voice (after)**) directly underneath the sticky bar, and removes the lower **Line to hear** box and **Hear the small voice now** button from block 4. All event bindings and handlers are unchanged.
- **Screen requirements (`docs/ui-design/requirements.md`):** documents the studio play-button rule under `111/1.39`.
- **Verification:** only `python3 -m py_compile` was run on `tools/persona_studio/features/audio/ui.py` and `tools/persona_studio/features/audio/small_voice_ui.py`; nothing else was run or tested.

## 1.40 Rounds, cited as 111/1.40

Adds a `Rounds` page so the owner can name a round (a saved bundle of settings, recipe, lines, pace, variation, and epochs), run it end to end in the background, hear it next to another round and the clean reference, and see measured changes against tolerance bands.

- **Data and folder layout (`tools/persona_studio/features/audio/rounds.py`, `tools/persona_studio/features/audio/paths.py`):**
  - Round definitions live under `ROUNDS_DIR` (git-ignored `tools/persona_studio/rounds/` added to `.gitignore`). Measurements and active job state live under `ROUNDS_GENERATED_DIR` (`tools/persona_studio/generated/`).
  - Each new round gets its own folder name (`small_voice_round_<n>`) for converted clips, training, and export.
  - Existing runs are adopted in place with zero files moved under `tools/persona_studio/work/`: `round-1` maps to `small_voice_run_small_v1` (baseline export and its tries), and `round-2` maps to `small_voice_run_small` (active training run, recipe `tuned2`, pitch +5, tightened clips). `round_status` reads disk only.
- **Tolerance colours:** `format_compare_cells` colours each measured table cell green (`#16a34a`) when within tolerance against the measured reference, else red (`#dc2626`): median pitch within 1 st (`TOL_PITCH_ST`), speaking rate within 10% (`TOL_RATE_PCT`), pause share within 3 percentage points (`TOL_PAUSE_PTS`), and pitch range within 2 st (`TOL_RANGE_ST`).
- **Page and registration (`tools/persona_studio/features/audio/rounds_ui.py`, `tools/persona_studio/features/audio/rounds_handlers.py`, `tools/persona_studio/features/audio/feature.py`):** registered as `audio_rounds` (`title="Rounds"`, `order=2` between `Audition` and `Small voice`; `Models` moved to `order=3`, `Small voice` to `order=4`). Follows `111/1.39` play-button placement: sticky top bar with **Line to hear**, Short/Medium/Long quick picks, and **Play this round**; heading-row **Run this round** / **Stop** / **Measure** buttons; heading-row **Play A, then B** button with side-by-side **Reference (clean)**, **Round A**, and **Round B** players and measured captions; and a **New round** block that copies the selected round and saves only on button. Running a round reuses `tools/persona_studio/voice/small_voice_job.py`, `start_training`, and `export` (and `say` / `_run_measure` for playback and measurement), refuses adopted read-only runs, and refuses concurrent rounds or trainings. Existing handler names and `api_name` routes are unchanged; no downloads happen.
- **New corpus (`tools/persona_studio/voice/corpus_coach_en_medium.txt`):** 120 new original medium-length coach lines (20-45 words, 2-3 sentences each, plain spoken English, no names or quotes). Registered in `CORPORA` (`tools/persona_studio/features/audio/rounds.py`) and offered optionally in `tools/persona_studio/features/audio/small_voice_ui.py` (`corpus_choices`, `append_corpus_lines`) without changing the default list.
- **Docs (`docs/ui-design/requirements.md`):** added the `Rounds` page requirement.
- **Verification:** only `python3 -m py_compile` was run on the changed and created Python files; nothing else was run or tested.

## 1.41 Round 1 small voice versus the reference: issues and fixes, cited as 111/1.41

Measured on 2026-12-22 on the Reference page (Step 5, "Measure my latest output"): the round 1 small voice saying the first 44 reference words (16.8 s), against the reference (53.5 s, tightened). Heard by nobody yet: these are measurements, and the owner reported "doesn't sound clear".

| Measure | Reference | Round 1 | Gap |
|---|---|---|---|
| Median pitch | 181.9 Hz | 244.2 Hz | +62 Hz (about +4.7 st) |
| Pitch range 10th-90th | 6.2 st | 9.2 st | +3.0 st |
| Pitch variation (std) | 3.11 st | 3.60 st | +0.49 st |
| Pause share | 9.9% | 22.6% | +12.7 points (mean pause 0.22 s, so many short pauses) |
| Speaking rate | 2.64 words/s | 2.61 words/s | fine |
| Loudness | -16.5 dBFS | -16.0 dBFS | fine |
| Spectrum below 300 Hz | 27.1% | 18.7% | -8.4 points (thin body) |
| Spectrum 300 Hz to 1 kHz | 62.6% | 70.6% | +8.0 points |
| Spectrum 3 to 6 kHz | 1.9% | 0.4% | -1.5 points (dull consonants) |

### Issues, in order of likely effect on "not clear"

1. **Dull consonants:** almost no energy at 3 to 6 kHz (0.4% against 1.9%), so s, t, k and f blur. Likely from the voice-conversion step (it works at a lower sample rate) and carried into every training clip.
2. **Pitch too high:** +4.7 st, so the voice sounds thin and light, and the body below 300 Hz is missing.
3. **Pitch moves too much:** the range is 3 st wider than the reference, which sounds sing-song and unstable.
4. **Choppy:** 22.6% pauses made of many short gaps (staccato) instead of a few natural ones.
5. **Only short lines trained:** median 11 words, none over 18 in the coach set, so long sentences lose pace and clarity.
6. **Unheard by ear:** the numbers do not catch artefacts such as buzz or breathiness.

### Strategies, in the order to try

1. **Round 2 (training now):** pitch +5 instead of +8 and clips tightened (pauses capped at 0.3 s, ends trimmed). Expect pitch near 190 to 205 Hz and pauses near 10 to 12%. Measure it the same way.
2. **Treble lift on the training clips:** a gentle high-shelf (about +4 dB above 3 kHz) on each clip before training, so the small voice learns brighter consonants. Add it as a recipe option, not as a fix applied after training. Measure the 3 to 6 kHz band; the target is about 1.5 to 2%.
2b. **Quick check without retraining:** the phone app can apply the same shelf at playback; if it clearly helps by ear, keep it.
3. **Steadier pitch:** make the input voice calmer (style text "calm, steady, even pitch") and lower the small voice's randomness at playback (noise scale 0.667 to 0.5, duration noise 0.8 to 0.6) in "Tune and hear". Target range about 6 to 7 st.
4. **Natural pauses:** the pause cap in round 2, plus a lower duration noise. Target 10%.
5. **Medium-length lines (round 3):** 120 new lines of 28 to 35 words (`corpus_coach_en_medium.txt`) with the rest, as a Large run; then judge on a medium test line.
6. **Checkpoint choice:** export the best validation checkpoint instead of the newest.
7. **If it is still unclear:** the limit is the 64 MB model and the synthetic teacher. Options: a larger Piper base, or a better teacher voice.

Success test for each round: pitch within 1 st, range within 2 st, pause share within 3 points, and 3 to 6 kHz at least 1.2%. Nothing was changed in code for this section.

## 1.42 De-reverb reference and round 2 result, cited as 111/1.42

- **Reference:** `voice/dereverb_reference.py` (task `tilt:studio-dereverb-reference`) runs the UVR De-Reverb model (58,928,133 bytes, `models/audio-cleanup/`) on `reference_clean.wav` and writes `reference_clean_dereverb.wav`. The measuring reference is now the de-reverbed file; the earlier file is kept as `reference_clean_original.wav`. Measured effect: background floor about 3 dB lower, other numbers unchanged.
- **Round 2 (tuned2: pitch +5, pauses capped at 0.3 s), 44 reference words, same measuring script for all three:**

| | Reference | Round 1 | Round 2 |
|---|---|---|---|
| Median pitch | 182 Hz | 242 Hz | 202 Hz |
| Pitch range | 6.7 st | 9.8 st | 9.0 st |
| Pause share | 8.1% | 16.7% | 15.1% |
| Energy 3 to 6 kHz | 1.9% | 0.4% | 0.5% |
| Energy below 300 Hz | 27.1% | 18.2% | 17.2% |

- **Reading:** pitch moved most of the way (+4.7 st to +1.8 st off). Pitch range, pauses, thin body and dull consonants barely moved, so they come from the clips' source, not from pitch alone. Next round: treble lift on the clips, pitch +3, steadier input style, medium lines.

## 1.43 Round 3 levers for clarity, cited as 111/1.43

- **Why:** Round 2 measured almost no energy at 3 to 6 kHz (0.5% against 1.9% in the reference) and thin body below 300 Hz (17.2% against 27.1%). Other-AI listening notes also pointed to muffled consonants, grainy pitch-shifted vowels, and abrupt gated pauses.
- **Optional recipe fields (saved in recipe JSON under `stages.voice_model.settings`, defaults preserve earlier output verbatim):**
  - `protect` (float `0..0.5`, default `0.33`): passed to `fast_rvc` `infer` in `tools/persona_studio/voice/distill_rvc.py` on both the main conversion call and the no-index retry. Lower values preserve more of the input's consonants.
  - `index_rate` (`0..1`, existing field): kept as the recipe value and forwarded through `jobs_payload` in `tools/persona_studio/core/distill.py` so the saved recipe always wins.
  - `treble_db` (float, default `0.0`): after `tighten`, `apply_treble_shelf` in `tools/persona_studio/voice/distill_rvc.py` applies a smooth numpy FFT-domain gain curve (`+treble_db` above 3 kHz plus `+treble_db / 2` air shelf above 6 kHz, smoothed over 500 Hz via `tanh`), then peak-normalises back to the pre-EQ peak so loudness is unchanged. Skipped when zero.
  - `tail_s` (float, default `0.0`) and `fade_ms` (float, default `0.0`): in `tighten`, `tail_s > 0` keeps `tail_s` seconds of natural decay after the last loud frame and a lead of `max(lead_s, 0.1)`. When `fade_ms > 0`, linear fade-in/out of `fade_ms` is applied at clip ends and a linear crossfade joins both seams whenever a pause longer than `max_pause_s` is capped.
- **Plumbing and UI:**
  - `tools/persona_studio/features/audio/recipes.py`: `build_recipe_dict` accepts and stores the four optional fields; `recipes_differ` fills defaults when comparing against older recipes so existing recipes (`tuned`, `tuned2`) do not spuriously show "Not saved yet".
  - `tools/persona_studio/features/audio/handlers.py`: `load_recipe_for_small_voice` returns the four fields; `format_recipe_summary` displays any non-default values (never printing any voice model folder name). `ui_audio_audition` stays at 13 inputs and 8 outputs.
  - `tools/persona_studio/features/audio/small_voice_handlers.py` and `tools/persona_studio/voice/small_voice_job.py`: the four fields are written into `convert.json`, `clip_spec.json`, and forwarded into `jobs.json` via `jobs_payload`; changing any of them triggers re-conversion (keeping expressive clips). Small voice "Tune and hear" is unchanged.
  - `tools/persona_studio/features/audio/rounds_handlers.py` and `tools/persona_studio/features/audio/rounds_ui.py`: **New round** adds a collapsed **Advanced (clarity)** accordion of four number inputs (`Protect (0-0.5)`, `Treble boost (dB)`, `Tail decay (s)`, `Fade (ms)`). Explicit values in the chosen recipe override round values; defaults apply otherwise. Values are saved into `convert.json`, `clip_spec.json`, and `recipe.json`, and non-default values appear in the selected-round summary and table row hover note.
- **Helper note:** a tuned3 recipe file is not created here; to try Round 3, save a new recipe JSON (or set values in the Rounds **Advanced (clarity)** accordion) with e.g. `protect` 0.25, `treble_db` 4.0, `tail_s` 0.15, and `fade_ms` 15.
- **Verification:** syntax-checked only (`python3 -m py_compile`). Nothing was run against audio, training, or `fast_rvc` on device/Mac; whether `fast_rvc`'s `RVCInference.infer` accepts the `protect` keyword argument is not verified here because `tools/persona_studio/work/` is not inspected.

## 1.44 Round 3 result against the de-reverbed reference, cited as 111/1.44

- **Run:** `round-3` (recipe `tuned3`, 131 lines, 100 epochs) trained to the end. The trainer process did not exit after "train ok" (a leftover helper kept the round waiting 15 hours), so it was stopped by hand. The round then exported the newest checkpoint, and the best checkpoint (epoch 90, val_mel 0.3636, round 2's best was 0.3563) was re-exported over it through the Distill export call.
- **Fair comparison:** all three voices said the full reference text (780 characters, about 44 s), measured by the same script.

| | Reference | Round 1 | Round 2 | Round 3 |
|---|---|---|---|---|
| Median pitch | 182 Hz | 218 Hz | 182 Hz | 152 Hz |
| Pitch range | 8.4 st | 13.0 st | 12.5 st | 13.5 st |
| Pause share | 17.5% | 16.6% | 17.0% | 18.9% |
| Energy 3 to 6 kHz | 1.90% | 0.63% | 0.64% | 1.51% |
| Energy below 300 Hz | 27.0% | 19.8% | 17.7% | 19.8% |

- **Reading:** consonant energy more than doubled (the clarity lever worked). Pitch overshot downward by 3 st: the calm input style lowered the voice, so `tuned3` pitch +3 should be about +6. Pitch range is unchanged and too wide in every round, so it comes from the input style, not the converter. Measured only, not heard.
- **Earlier numbers:** 1.41 and 1.42 measured the first 44 words only; this table uses the whole text, so the absolute values differ.

## 1.45 Round 4 result, stage-by-stage review and round 5 plan, cited as 111/1.45

- **Round 4** (`tuned4`: pitch +6, treble +2 dB, tail 0.3 s, fade 40 ms) trained to the end; the finished trainer hung again and was stopped by hand, and the best checkpoint (epoch 61, validation mel 0.3710) was exported. Measured on the full text: median pitch 187 Hz (reference 182), range 14.1 st, pause share 19.8%, 3 to 6 kHz 0.89%, below 300 Hz 20.7%.
- **The de-reverbed reference is almost the original**: the two files correlate at 0.998, so room tails and the background pad are still there. Pause share and low-end numbers against it are unreliable; pitch and treble are less affected.
- **Stage-by-stage listening** (the owner's AI heard the reference, the expressive voice, the voice-model output and the small voices on the same text): the voice-model output was closest to the human; the small voices were further, thinner, hollow and buzzy. Lengths: human about 52 s of speech, expressive 53.6 s, voice-model output 53.6 s, small voices 43.6 to 44.2 s.
- **Pause test:** round 4 sentence by sentence gives 43.7 s of speech, the same as the full text, so the voice adds no silence of its own and its words are about 15 to 20% too fast. With 500 ms gaps the passage is 49.2 s; the listener preferred it and suggested about 600 ms after a full stop and a slower `lengthScale` (about 1.15). Not yet tried in the app.
- **Pitch sweep** (same expressive voice, shifts -2 to +10): output pitch follows the shift exactly; by ear 0 to +2 is cleanest, +4 is acceptable and closest in colour, +6 and above is strained and buzzy. So the +6 of round 4 cost quality.
- **Expressive speaker test** at their best shifts: the same voice at +4 was preferred over three other built-in speakers (one added a filler word, one had wide pitch swings, one was slow with wide gaps).
- **Round 5** (`round-5`, recipe `tuned5`, files git-ignored): the same expressive voice at +4, protect 0.35, index rate 0.25, no treble boost, 0.25 s tails, 25 ms fades; only the 120 medium coach lines (the reference passage is held out, so it tests unseen text); 250 epochs; export the best checkpoint by listening, not the newest.
- **Next, not built:** phone-side sentence splitting with about 600 ms gaps and `lengthScale` near 1.15 (`DirectVoice.kt` already reads the three scales from the voice's config); a fixed-input pitch sweep; compare baked treble against playback treble.

## 1.46 Round 5 result and the voice on the phone, cited as 111/1.46

- **Round 5** (`tuned5`) finished 250 epochs; the best validation mel was 0.3491 at epoch 227 (round 4: 0.3710). The finished trainer hung again and was stopped by hand. On the held-out reference passage the voice has median pitch 174 Hz (reference 183), range 13.9 st, pause share 19.8%, 3 to 6 kHz 0.62%, length 44.8 s against 55.5 s for the human.
- **Listening** (the owner's AI): epoch 227 slightly better than epoch 148 with no sign of overtraining; clearly better than round 4 on buzz, hollowness and consonants; breathiness still missing; closeness to the human 5 out of 10 (round 4: 4). Splitting by sentence with 600 ms silence scored 6 out of 10 and the words were still 10 to 15% fast.
- **On the phone now:** round 5 epoch 227, `length_scale` 1.08 (first 1.16) and `noise_scale_w` 0.5 (set in the saved Small voice tune `reference/small_voice_tune.json` and the export's inference block; the tune file used to hold 1.31), and `DirectVoice.kt` now leaves 250 ms of silence after a sentence that ends in a full stop, `!` or `?` (180 ms after a chunk cut mid-sentence). First tried 600 ms with `length_scale` 1.16: on the phone the dead air between sentences was over a second (600 ms plus the 0.25 s tail the voice learned plus 0.3 to 0.9 s to start the next sentence), so it was cut to 250 ms and the pace to 1.08.
- **Studio:** `tools/persona_studio/features/audio/phone_handlers.py` now makes Small prefer the highest-numbered `small_voice_round_N` export, so "Prepare for the phone" ships the latest round and not the old `small_voice_run_small` run.
- **Not verified:** the owner has not yet heard it on the phone; no release was published (CI releases do not contain the voice).

## 1.47 Review page: rate each round's clips in the studio, cited as 111/1.47

- **Page:** a **Review** entry in the studio sidebar under Rounds (`features/audio/review_ui.py` and `review_handlers.py`, registered in `features/audio/feature.py`). Pick a round, listen to its sample clips one at a time with the words hidden, give a clarity score 0 to 10, mark Usable or Garbage with reasons (buzz, unclear word, choppy, too fast, clipped, other) and an optional note, then **Save and next**. A table shows each line type with clips, rated, usable, garbage, mean clarity and garbage share, with a warning above 25% garbage.
- **Files** (git-ignored, `tools/persona_studio/work/ratings/<round>/`): `clips.json` and `clips/` (made for the round), `ratings.jsonl` (last row per clip wins), `approved.json` and `drops.txt` (written by **Approve for training**, which needs every clip rated; **Withdraw approval** deletes `approved.json`).
- **Gate:** a round whose JSON has `"review_required": true` cannot start in `rounds_handlers.start_round` until `approved.json` exists. Round 6 has it set and its 12 sample clips are loaded.
- **Not yet done:** `drops.txt` is written but the clip builder does not read it yet; clips for later rounds are placed by hand until the studio makes them; automatic checks and the checkpoint picker (the design's later steps) are not built.
- **Verification:** the page loads in the browser with round 6 and its first clip; no rating was saved in the test.
