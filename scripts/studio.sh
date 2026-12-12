#!/usr/bin/env bash
# Persona Studio (plan 77) steps that Tilt runs through mise tasks studio:serve and studio:test.
#   scripts/studio.sh serve   run the Gradio app on http://127.0.0.1:7860
#   scripts/studio.sh test    run the pytest suite
# uv and ffmpeg come from mise; the virtualenv lives in tools/persona_studio/.venv.
set -euo pipefail
cd "$(dirname "$0")/../tools/persona_studio"
case "${1:-}" in
  serve) export GRADIO_SERVER_NAME=127.0.0.1 GRADIO_SERVER_PORT=7860; exec uv run python app.py ;;
  test) exec uv run pytest -q ;;
  *) echo "usage: scripts/studio.sh serve|test" >&2; exit 2 ;;
esac
