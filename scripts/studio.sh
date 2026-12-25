#!/usr/bin/env bash
# Persona Studio (plan 77) steps that Tilt runs through mise tasks studio:serve and studio:test.
#   scripts/studio.sh serve   run the Gradio app on http://127.0.0.1:7860
#   scripts/studio.sh api     run the Bruno API checks (bruno/api) against a running Studio; STUDIO_URL picks the server
#   scripts/studio.sh stop    stop the Tilt studio service and every process a Studio left
#   scripts/studio.sh restart stop, then start again (owner profile)
#   scripts/studio.sh beta    stop, then start again in the beta profile (Review page only)
#   scripts/studio.sh beta [network] [live]   flags: live = public gradio.live link via GRADIO_SHARE (146/1.13)
#   scripts/studio.sh beta network   the same, visible to other devices on your Wi-Fi (146/1.12); `beta` alone is this Mac only
#   scripts/studio.sh test    run the pytest suite
#   scripts/studio.sh validate check one pack zip
#   scripts/studio.sh distill add a voice model zip to a running Studio (bruno/distill)
#   scripts/studio.sh pack    run the Bruno flow against the running Studio and push mj.zip to the phone
# uv and ffmpeg come from mise; the virtualenv lives in tools/persona_studio/.venv.
set -euo pipefail
cd "$(dirname "$0")/../tools/persona_studio"
case "${1:-}" in
  serve)
    # 102/1.7 only Tilt runs the Studio; nothing it started outlives it
    [ -n "${STUDIO_VIA_TILT:-}" ] || { echo "Start the Studio with: mise run tilt:studio" >&2; exit 1; }
    export GRADIO_SERVER_NAME="${GRADIO_SERVER_NAME:-127.0.0.1}" GRADIO_SERVER_PORT="${GRADIO_SERVER_PORT:-7860}"
    unset GRADIO_SHARE   # 146/1.13 never inherited from the shell, mise or Tilt: only the live switch below may set it
    profile="$(cat ../../.tilt-inputs/studio-profile 2>/dev/null || true)"
    if [ "$profile" = "beta" ]; then
      # 146/1.2 beta profile: password comes from .tilt-inputs/beta-password (never printed)
      pw_file="../../.tilt-inputs/beta-password"
      [ -f "$pw_file" ] || { echo "Missing .tilt-inputs/beta-password (at least 8 characters)." >&2; exit 1; }
      pw="$(tr -d '\r\n' < "$pw_file")"
      [ "${#pw}" -ge 8 ] || { echo "Beta password in .tilt-inputs/beta-password must be at least 8 characters." >&2; exit 1; }
      export STUDIO_PROFILE=beta STUDIO_BETA_PASSWORD="$pw"
      unset pw
      # 146/1.12 `studio.sh beta network` wrote this flag: listen on the home network (Gradio server_name 0.0.0.0), never for the owner profile
      [ "$(cat ../../.tilt-inputs/studio-bind 2>/dev/null || true)" = network ] && export GRADIO_SERVER_NAME=0.0.0.0
      # 146/1.13 live switch: Gradio's own GRADIO_SHARE=True makes a public https://....gradio.live link (beta only, password stays)
      [ "$(cat ../../.tilt-inputs/studio-live 2>/dev/null || true)" = on ] && export GRADIO_SHARE=True
    else
      unset STUDIO_BETA_PASSWORD
      export GRADIO_SERVER_NAME=127.0.0.1 STUDIO_PROFILE=owner
    fi
    sweep() { uv run python -m core.processes; }
    sweep
    trap 'trap - EXIT INT TERM HUP; sweep' EXIT INT TERM HUP
    uv run python app.py & wait $! ;;
  api) cd bruno && exec bru run api -r --env local --env-var "studio=${STUDIO_URL:-http://127.0.0.1:7860}" ;;
  stop | restart)
    # 102/1.7 stop the Tilt service, then end anything a Studio left behind
    ( cd ../.. && scripts/tilt-ensure.sh && tilt disable studio >/dev/null )
    for _ in $(seq 1 15); do curl -fsS http://127.0.0.1:7860 >/dev/null 2>&1 || break; sleep 1; done
    uv run python -m core.processes
    rm -f ../../.tilt-inputs/studio-profile ../../.tilt-inputs/studio-bind ../../.tilt-inputs/studio-live
    unset STUDIO_PROFILE STUDIO_BETA_PASSWORD
    [ "$1" = stop ] && exit 0
    cd ../.. && exec scripts/tilt-serve.sh studio "curl -fsS http://127.0.0.1:7860 >/dev/null && echo 'Persona Studio restarted: http://127.0.0.1:7860'" ;;
  beta)
    # 146/1.2 restart the Studio in the beta profile (only the Review page; password never printed)
    pw_file="../../.tilt-inputs/beta-password"
    [ -f "$pw_file" ] || { echo "Missing .tilt-inputs/beta-password (put a password of at least 8 characters there)." >&2; exit 1; }
    pw="$(tr -d '\r\n' < "$pw_file")"
    [ "${#pw}" -ge 8 ] || { echo "Beta password in .tilt-inputs/beta-password must be at least 8 characters." >&2; exit 1; }
    unset pw
    ( cd ../.. && scripts/tilt-ensure.sh && tilt disable studio >/dev/null )
    for _ in $(seq 1 15); do curl -fsS http://127.0.0.1:7860 >/dev/null 2>&1 || break; sleep 1; done
    uv run python -m core.processes
    mkdir -p ../../.tilt-inputs
    printf 'beta\n' > ../../.tilt-inputs/studio-profile
    rm -f ../../.tilt-inputs/studio-bind ../../.tilt-inputs/studio-live
    for flag in "${@:2}"; do
      case "$flag" in network) printf 'network\n' > ../../.tilt-inputs/studio-bind ;; live) printf 'on\n' > ../../.tilt-inputs/studio-live ;; esac
    done
    cd ../.. && exec scripts/tilt-serve.sh studio "curl -fsS http://127.0.0.1:7860 >/dev/null && echo 'Persona Studio (beta) restarted: http://127.0.0.1:7860'" ;;
  test) exec uv run pytest -q ;;
  validate)
    # 97/1.7 check one pack zip (the path and mode come from tilt:studio-validate)
    zip="$(cat ../../.tilt-inputs/pack-zip 2>/dev/null || true)"
    mode="$(cat ../../.tilt-inputs/pack-mode 2>/dev/null || true)"
    [ -f "$zip" ] || { echo "No pack zip: mise run tilt:studio-validate <pack.zip>" >&2; exit 1; }
    exec uv run python validate.py "$zip" ${mode:+"--$mode"} ;;
  distill)
    # 97/1.8 add a voice model zip to the running Studio (bruno/distill: upload, add, result)
    curl -fsS http://127.0.0.1:7860 >/dev/null || { echo "The Studio is not running: mise run tilt:studio" >&2; exit 1; }
    zip="$(cat ../../.tilt-inputs/model-zip 2>/dev/null || true)"
    name="$(cat ../../.tilt-inputs/model-name 2>/dev/null || true)"
    [ -z "$zip" ] || [ -f "$zip" ] || { echo "No such zip: $zip" >&2; exit 1; }
    cd bruno && exec bru run distill --env local ${zip:+--env-var "model_zip=$zip"} ${name:+--env-var "model_name=$name"} ;;
  voice-dataset)
    # 111/1.3 make a voice dataset from typed lines through the running Studio (bruno/voice): plain voice, then the voice model
    curl -fsS http://127.0.0.1:7860 >/dev/null || { echo "The Studio is not running: mise run tilt:studio" >&2; exit 1; }
    cd bruno && exec bru run voice --env local ;;
  voice-base)
    # 111/1.4 download the pinned Piper base checkpoint through the running Studio (bruno/voice-base), checked by size and SHA-256
    curl -fsS http://127.0.0.1:7860 >/dev/null || { echo "The Studio is not running: mise run tilt:studio" >&2; exit 1; }
    cd bruno && exec bru run voice-base --env local ;;
  voice-train)
    # 111/1.4 check the dataset and start Piper training through the running Studio (bruno/voice-train); training runs in the background
    curl -fsS http://127.0.0.1:7860 >/dev/null || { echo "The Studio is not running: mise run tilt:studio" >&2; exit 1; }
    cd bruno && exec bru run voice-train --env local ;;
  tts-say)
    # 111/1.19 say the reference words with the expressive voice (local, MLX) and print the time it took
    exec uv run --with mlx-audio python voice/qwen_say.py ;;
  tts-fetch)
    # 111/1.19 fetch the expressive voice (Qwen3-TTS 1.7B CustomVoice 8-bit, 3,080,141,538 bytes, owner approved 2026-12-22) into models/expressive-tts
    exec uv run --with mlx-audio --with huggingface_hub python voice/fetch_expressive.py ;;
  clean-reference)
    # 111/1.17 isolate the voice in reference/reference_speech.wav (UVR MDX vocal model, 66,762,490 bytes, cached in reference/separator-cache), trim to where speech starts
    exec uv run --with audio-separator[cpu] --with audioread python voice/clean_reference.py ;;
  dereverb-reference)
    # 111/1.42 remove room reverb from reference/reference_clean.wav (UVR De-Reverb, 58,928,133 bytes in models/audio-cleanup); writes reference_clean_dereverb.wav
    exec uv run --with audio-separator[cpu] --with audioread python voice/dereverb_reference.py ;;
  transcribe-reference)
    # 111/1.16 write the words spoken in reference/reference_clean.wav to reference/reference_words.txt (local Whisper base.en, 145 MB model cached in reference/whisper-cache)
    exec uv run --with faster-whisper python voice/transcribe_reference.py ;;
  audio-audition)
    # 111/1.13 generate the three Audition clips through the running Studio (bruno/audio)
    curl -fsS http://127.0.0.1:7860 >/dev/null || { echo "The Studio is not running: mise run tilt:studio" >&2; exit 1; }
    cd bruno && exec bru run audio --env local ;;
  audio-small-status)
    # 111/1.21 read the Small voice summary line through the running Studio (bruno/audio/03_small_voice_status.bru)
    curl -fsS http://127.0.0.1:7860 >/dev/null || { echo "The Studio is not running: mise run tilt:studio" >&2; exit 1; }
    cd bruno && exec bru run audio/03_small_voice_status.bru audio/04_small_voice_status_result.bru --env local ;;
  reference-build)
    # 111/1.27 build the per-step acoustic reference files through the running Studio (bruno/audio/05_reference_build.bru)
    curl -fsS http://127.0.0.1:7860 >/dev/null || { echo "The Studio is not running: mise run tilt:studio" >&2; exit 1; }
    cd bruno && exec bru run audio/05_reference_build.bru audio/06_reference_build_result.bru --env local ;;
  audio-autotune)
    # 111/1.28 auto-tune a recipe from reference measurements through the running Studio (bruno/audio/07_autotune.bru)
    curl -fsS http://127.0.0.1:7860 >/dev/null || { echo "The Studio is not running: mise run tilt:studio" >&2; exit 1; }
    cd bruno && exec bru run audio/07_autotune.bru audio/08_autotune_result.bru --env local ;;
  audio-prepare-phone)
    # 111/1.30, 111/1.38 prepare the small voice (model.onnx) for Android through the running Studio (bruno/audio/09_prepare_phone.bru)
    curl -fsS http://127.0.0.1:7860 >/dev/null || { echo "The Studio is not running: mise run tilt:studio" >&2; exit 1; }
    cd bruno && exec bru run audio/09_prepare_phone.bru audio/10_prepare_phone_result.bru --env local ;;
  voice-phone-push)
    # 111/1.30, 111/1.38 push the small voice package (model.onnx) to the phone's app folder (adb; prints names and sizes only)
    req_size="$(cat ../../.tilt-inputs/phone-size 2>/dev/null || true)"
    size="${req_size:-small}"
    src="generated/phone/${size}"
    if [ ! -d "$src" ] && [ -d "generated/phone" ]; then
      newest="$(ls -1t generated/phone 2>/dev/null | head -1 || true)"
      [ -n "$newest" ] && src="generated/phone/${newest}"
    fi
    for f in model.onnx tokens.txt voice.json; do
      [ -f "$src/$f" ] || { echo "Missing $src/$f: run mise run tilt:studio-audio-prepare-phone first." >&2; exit 1; }
    done
    [ -d "$src/espeak-ng-data" ] || { echo "Missing $src/espeak-ng-data: run mise run tilt:studio-audio-prepare-phone first." >&2; exit 1; }
    dest="/sdcard/Android/data/com.kbhatiya999.jarvis/files/voice-direct/martin"
    adb="${ANDROID_HOME:?run via mise}/platform-tools/adb"
    phone="$("$adb" devices | awk 'NR>1 && $2=="device" && $1 !~ /^emulator-/ {print $1; exit}')"
    [ -n "$phone" ] || { echo "No phone connected, so nothing was pushed (mise run tilt:phone-connect)." >&2; exit 1; }
    "$adb" -s "$phone" shell mkdir -p "$dest"
    for f in model.onnx tokens.txt voice.json; do
      "$adb" -s "$phone" push "$src/$f" "$dest/$f" >/dev/null
      echo "$f: $(wc -c < "$src/$f" | tr -d ' ') bytes"
    done
    "$adb" -s "$phone" push "$src/espeak-ng-data" "$dest/" >/dev/null
    [ -f "$src/test_text.txt" ] && "$adb" -s "$phone" push "$src/test_text.txt" "$dest/test_text.txt" >/dev/null && echo "test_text.txt: pushed (not shipped in the APK)"
    echo "espeak-ng-data/: pushed ($(find "$src/espeak-ng-data" -type f | wc -l | tr -d ' ') files)" ;;
  voice-export)
    # 111/1.5 export the newest checkpoint to ONNX and speak a line with it, through the running Studio (bruno/voice-export)
    curl -fsS http://127.0.0.1:7860 >/dev/null || { echo "The Studio is not running: mise run tilt:studio" >&2; exit 1; }
    cd bruno && exec bru run voice-export --env local ;;
  voice-phone)
    # 111/1.6 write the exported voice's phone files into the app's git-ignored assets (bruno/voice-phone)
    curl -fsS http://127.0.0.1:7860 >/dev/null || { echo "The Studio is not running: mise run tilt:studio" >&2; exit 1; }
    cd bruno && exec bru run voice-phone --env local ;;
  voice-rvc)
    # 111/1.7 export the voice converter and ContentVec to ONNX under work/distill/phone/rvc (bruno/voice-rvc)
    curl -fsS http://127.0.0.1:7860 >/dev/null || { echo "The Studio is not running: mise run tilt:studio" >&2; exit 1; }
    cd bruno && exec bru run voice-rvc --env local ;;
  voice-rvc-push)
    # 111/1.7 push the exported voice converter files to the phone's app folder (adb)
    src="work/distill/phone/rvc"
    dest="/sdcard/Android/data/com.kbhatiya999.jarvis/files/voice-rvc"
    for f in generator.onnx contentvec.onnx rvc.json; do
      [ -f "$src/$f" ] || { echo "Missing $src/$f: run mise run tilt:studio-voice-rvc first." >&2; exit 1; }
    done
    adb="${ANDROID_HOME:?run via mise}/platform-tools/adb"
    phone="$("$adb" devices | awk 'NR>1 && $2=="device" && $1 !~ /^emulator-/ {print $1; exit}')"
    [ -n "$phone" ] || { echo "No phone connected, so nothing was pushed (mise run tilt:phone-connect)." >&2; exit 1; }
    "$adb" -s "$phone" shell mkdir -p "$dest"
    for f in generator.onnx contentvec.onnx rvc.json; do
      "$adb" -s "$phone" push "$src/$f" "$dest/$f" >/dev/null
      size="$(wc -c < "$src/$f" | tr -d ' ')"
      echo "$f: $size bytes"
    done ;;
  pack)
    # 77/1.7 build the MJ pack through the running Studio (bruno/pack), then put it in Downloads and on the phone
    curl -fsS http://127.0.0.1:7860 >/dev/null || { echo "The Studio is not running: mise run tilt:studio" >&2; exit 1; }
    log="$(mktemp)"
    (cd bruno && bru run pack --env local) | tee "$log"
    zip="$(sed -n 's/^.*PACK \(.*\.zip\).*$/\1/p' "$log" | tail -1)"
    [ -f "$zip" ] || { echo "No pack was built." >&2; exit 1; }
    cp "$zip" "$HOME/Downloads/mj.zip"
    echo "Saved $HOME/Downloads/mj.zip"
    adb="${ANDROID_HOME:?run via mise}/platform-tools/adb"
    phone="$("$adb" devices | awk 'NR>1 && $2=="device" && $1 !~ /^emulator-/ {print $1; exit}')"
    if [ -n "$phone" ]; then "$adb" -s "$phone" push "$zip" /sdcard/Download/mj.zip
    else echo "No phone connected, so nothing was pushed (mise run tilt:phone-connect)." >&2; exit 1; fi ;;
  *) echo "usage: scripts/studio.sh serve|stop|restart|beta|test|api|validate|distill|audio-audition|audio-small-status|reference-build|audio-autotune|audio-prepare-phone|voice-phone-push|tts-say|tts-fetch|clean-reference|dereverb-reference|transcribe-reference|voice-dataset|voice-base|voice-train|voice-export|voice-phone|voice-rvc|voice-rvc-push|pack" >&2; exit 2 ;;
esac
