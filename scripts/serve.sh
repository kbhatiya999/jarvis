#!/usr/bin/env bash
# 147/1.2 Start Tilt; Tilt then serves Gollum and the Persona Studio on its own.
#   mise run serve
# Tilt stays in this terminal (Ctrl-C stops it and what it serves). If Tilt is already running (started by a tilt:* task),
# nothing is restarted, because a restart would kill a Studio that may be training; Gollum and the Studio are only started if they are not up.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p .tilt-inputs/logs
if tilt get uiresource '(Tiltfile)' >/dev/null 2>&1; then
  echo "Tilt is already running (http://localhost:10897). Starting what is not up yet."
  curl -fsS http://localhost:4567 >/dev/null 2>&1 || scripts/tilt-serve.sh gollum "curl -fsS http://localhost:4567 >/dev/null && echo 'Gollum: http://localhost:4567'"
  curl -fsS http://127.0.0.1:7778 >/dev/null 2>&1 || scripts/tilt-serve.sh runbook "curl -fsS http://127.0.0.1:7778 >/dev/null && echo 'Runbook: http://127.0.0.1:7778'"
  curl -fsS http://127.0.0.1:7860 >/dev/null 2>&1 || scripts/tilt-serve.sh studio "curl -fsS http://127.0.0.1:7860 >/dev/null && echo 'Persona Studio: http://127.0.0.1:7860'"
  exit 0
fi
rm -f .tilt-inputs/studio-profile .tilt-inputs/studio-bind .tilt-inputs/studio-live   # 147/1.7 a fresh serve is always the owner Studio: no leftover beta, Wi-Fi or public-link note
echo "Tilt dashboard: http://localhost:10897   Gollum: http://localhost:4567   Persona Studio: http://127.0.0.1:7860   Runbook: http://127.0.0.1:7778"
JARVIS_SERVE=1 exec tilt up --stream=true
