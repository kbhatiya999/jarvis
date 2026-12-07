#!/usr/bin/env bash
# Step: install the latest signed APK explicitly onto a running emulator-* (never a Pixel).
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?run via mise}"
ADB="$ANDROID_HOME/platform-tools/adb"
serial="$("$ADB" devices | awk 'NR>1 && $1 ~ /^emulator-/ && $2=="device" {print $1; exit}')"
[ -n "$serial" ] || { echo "No running emulator-* found. Run 06-emu-boot (mise run tilt:emu-boot) first." >&2; exit 1; }
export ANDROID_SERIAL="$serial"
exec scripts/install-apk.sh
