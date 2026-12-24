#!/usr/bin/env bash
# Step: ensure an Android emulator (emulator-*) is running and booted (sys.boot_completed=1).
# Reuses a running emulator-* if present; otherwise starts the configured or first available AVD.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?run via mise}"
ADB="$ANDROID_HOME/platform-tools/adb"
EMULATOR="$ANDROID_HOME/emulator/emulator"

find_emu() {
  "$ADB" devices | awk 'NR>1 && $1 ~ /^emulator-/ && $2=="device" {print $1; exit}'
}

is_booted() {
  [ "$("$ADB" -s "$1" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]
}

serial="$(find_emu || true)"
emu_pid=""
if [ -z "$serial" ]; then
  avd="${1:-$(cat .tilt-inputs/emu-avd 2>/dev/null || true)}"
  [ -n "$avd" ] || avd="$("$EMULATOR" -list-avds | head -1 || true)"
  [ -n "$avd" ] || { echo "No AVD found. Create one first (e.g. via avdmanager or Android Studio)." >&2; exit 1; }
  # Use the Mac's own name servers first: some networks block outside ones such as 8.8.8.8.
  host_dns="$(scutil --dns 2>/dev/null | awk '/nameserver\[[0-9]+\]/ && $3 ~ /^[0-9.]+$/ && !seen[$3]++ {print $3}' | head -2 | paste -sd, - || true)"
  EMU_DNS="${EMU_DNS:-${host_dns:-8.8.8.8,1.1.1.1}}"
  echo "Booting AVD: $avd (gpu=${EMU_GPU:-swiftshader_indirect}, dns=${EMU_DNS:-8.8.8.8,1.1.1.1})"
  mkdir -p .tilt-inputs/logs
  emu_args=(-avd "$avd" -gpu "${EMU_GPU:-swiftshader_indirect}" -dns-server "${EMU_DNS:-8.8.8.8,1.1.1.1}" -no-snapshot-load -no-snapshot-save)
  if [ "${EMU_HEADLESS:-0}" = "1" ]; then emu_args+=(-no-window -no-audio); fi
  # Its own process group, so Tilt ending this step does not close the emulator.
  set -m
  nohup "$EMULATOR" "${emu_args[@]}" </dev/null >.tilt-inputs/logs/emulator-proc.log 2>&1 &
  emu_pid=$!
  set +m
  disown 2>/dev/null || true
fi

deadline=$((SECONDS + 180))
while [ $SECONDS -lt $deadline ]; do
  serial="$(find_emu || true)"
  if [ -n "$serial" ] && is_booted "$serial"; then
    echo "Emulator ready: $serial ($("$ADB" -s "$serial" shell getprop ro.product.model 2>/dev/null | tr -d '\r'))"
    exit 0
  fi
  if [ -n "$emu_pid" ] && ! kill -0 "$emu_pid" 2>/dev/null; then
    echo "Emulator process exited before boot completed. See .tilt-inputs/logs/emulator-proc.log" >&2
    exit 1
  fi
  sleep 2
done

echo "Timed out waiting for emulator to finish booting. See .tilt-inputs/logs/emulator-proc.log" >&2
exit 1
