#!/usr/bin/env bash
# Persona Studio (plan 77) steps that Tilt runs through mise tasks studio:serve and studio:test.
#   scripts/studio.sh serve   run the Gradio app on http://127.0.0.1:7860
#   scripts/studio.sh test    run the pytest suite
#   scripts/studio.sh pack    run the Bruno flow against the running Studio and push mj.zip to the phone
# uv and ffmpeg come from mise; the virtualenv lives in tools/persona_studio/.venv.
set -euo pipefail
cd "$(dirname "$0")/../tools/persona_studio"
case "${1:-}" in
  serve) export GRADIO_SERVER_NAME=127.0.0.1 GRADIO_SERVER_PORT=7860; exec uv run python app.py ;;
  test) exec uv run pytest -q ;;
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
  *) echo "usage: scripts/studio.sh serve|test|pack" >&2; exit 2 ;;
esac
