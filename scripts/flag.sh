#!/usr/bin/env bash
# Project flags (defaults and docs: the [env] section of mise.toml).
#   scripts/flag.sh record      remember the current values for steps that run inside an already running Tilt
#   scripts/flag.sh get NAME    the remembered value, else the environment's, else 0
# `mise run tilt:*` tasks call `record` first, so a flag set for one run (JARVIS_SKIP_TESTS=1 mise run tilt:android-dev)
# reaches the Tilt step that reads it.
set -euo pipefail
cd "$(dirname "$0")/.."
FLAGS="JARVIS_LIVE_EVAL JARVIS_SKIP_TESTS"
case "${1:-}" in
  record)
    mkdir -p .tilt-inputs/flags
    for f in $FLAGS; do printf '%s\n' "${!f:-0}" > ".tilt-inputs/flags/$f"; done ;;
  get)
    f="${2:?flag name}"
    if [ -f ".tilt-inputs/flags/$f" ]; then cat ".tilt-inputs/flags/$f"; else printf '%s\n' "${!f:-0}"; fi ;;
  *) echo "usage: scripts/flag.sh record|get NAME" >&2; exit 2 ;;
esac
