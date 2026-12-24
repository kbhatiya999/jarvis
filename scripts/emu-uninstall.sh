#!/usr/bin/env bash
# Step: remove the app and its data from a running emulator-* (never a phone).
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?run via mise}"
ADB="$ANDROID_HOME/platform-tools/adb"
serial="$("$ADB" devices | awk 'NR>1 && $1 ~ /^emulator-/ && $2=="device" {print $1; exit}')"
[ -n "$serial" ] || { echo "No running emulator-* found." >&2; exit 1; }
"$ADB" -s "$serial" uninstall com.kbhatiya999.jarvis
