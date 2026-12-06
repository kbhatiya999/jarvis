#!/usr/bin/env bash
# Single-use confirmation tokens and release state hygiene for Tilt/CLI actions.
#   scripts/tilt-confirm.sh grant <token>
#   scripts/tilt-confirm.sh consume <token> [hint]
#   scripts/tilt-confirm.sh prompt <token> <action-label> [true|false]
#   scripts/tilt-confirm.sh clear-release
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p .tilt-inputs

cmd="${1:-}"
case "$cmd" in
  grant)
    token="${2:?token required}"
    printf 'yes\n' > ".tilt-inputs/confirm-$token"
    ;;
  consume)
    token="${2:?token required}"
    hint="${3:-Use the confirmation button in Tilt.}"
    if [ "${GITHUB_ACTIONS:-}" = "true" ]; then
      exit 0
    fi
    file=".tilt-inputs/confirm-$token"
    val="$(cat "$file" 2>/dev/null || true)"
    rm -f "$file"
    if [ "$val" != "yes" ]; then
      echo "Refusing unconfirmed action ($token). $hint" >&2
      exit 1
    fi
    ;;
  prompt)
    token="${2:?token required}"
    label="${3:?label required}"
    yes_flag="${4:-false}"
    if [ "$yes_flag" = "true" ]; then
      printf 'yes\n' > ".tilt-inputs/confirm-$token"
      exit 0
    fi
    if [ ! -t 0 ]; then
      echo "Pass --yes or use the Tilt UI confirmation button to $label." >&2
      exit 1
    fi
    printf "Type 'yes' to %s: " "$label"
    read -r ans
    if [ "$ans" != "yes" ]; then
      echo "Cancelled ($label)." >&2
      exit 1
    fi
    printf 'yes\n' > ".tilt-inputs/confirm-$token"
    ;;
  clear-release)
    rm -f \
      .tilt-inputs/version \
      .tilt-inputs/log-level \
      .tilt-inputs/confirm-android-release \
      .tilt-inputs/confirm-ios-release \
      .tilt-inputs/confirm-publish
    ;;
  *)
    echo "Usage: scripts/tilt-confirm.sh {grant|consume|prompt|clear-release} ..." >&2
    exit 1
    ;;
esac
