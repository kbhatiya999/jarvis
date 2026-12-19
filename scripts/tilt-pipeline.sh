#!/usr/bin/env bash
# Wrapper for Tilt 00-run-* pipeline orchestrators so dev/verify flows stay isolated from
# leftover release inputs, and release flows require confirmation + clean up on abort.
#   scripts/tilt-pipeline.sh dev <step...>
#   scripts/tilt-pipeline.sh release <confirm-token> <step...>
set -euo pipefail
cd "$(dirname "$0")/.."

mode="${1:?mode required (dev|release)}"
shift

case "$mode" in
  dev)
    scripts/tilt-confirm.sh clear-release
    if [ "$(scripts/flag.sh get JARVIS_SKIP_TESTS)" = 1 ]; then # only the pipelines that install (06-/07- steps); verify keeps its tests
      case " $* " in
        *" 06-"* | *" 07-"*)
          keep=()
          for step in "$@"; do
            if [ "$step" = 03-test ]; then echo "JARVIS_SKIP_TESTS=1: skipping 03-test"; else keep+=("$step"); fi
          done
          set -- "${keep[@]}" ;;
      esac
    fi
    exec scripts/tilt-run.sh "$@"
    ;;
  release)
    token="${1:?release confirmation token required}"
    shift
    scripts/tilt-confirm.sh consume "$token" "Use the release confirmation button in Tilt (or pass --yes to mise run)."
    cleanup() {
      scripts/tilt-confirm.sh clear-release
    }
    trap cleanup EXIT INT TERM
    scripts/tilt-confirm.sh grant publish
    scripts/tilt-run.sh "$@"
    ;;
  *)
    echo "Unknown pipeline mode '$mode'" >&2
    exit 1
    ;;
esac
