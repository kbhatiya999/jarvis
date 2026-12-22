#!/usr/bin/env bash
# 111/1.11 Push extracted Piper int8 voices from third_party/voices/ to the phone's app folder.
# Prints folder names and sizes only.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC_ROOT="$ROOT/third_party/voices"
DEST_ROOT="/sdcard/Android/data/com.kbhatiya999.jarvis/files/voice-direct"

if [ ! -d "$SRC_ROOT" ]; then
  echo "Missing $SRC_ROOT: see docs/handover/111-say-it.md 1.11." >&2
  exit 1
fi

adb="${ANDROID_HOME:-}/platform-tools/adb"
if [ ! -x "$adb" ]; then
  adb="$(command -v adb || true)"
fi
if [ -z "$adb" ]; then
  echo "adb not found (run via mise or set ANDROID_HOME)." >&2
  exit 1
fi

phone="$("$adb" devices | awk 'NR>1 && $2=="device" && $1 !~ /^emulator-/ {print $1; exit}')"
if [ -z "$phone" ]; then
  echo "No phone connected, so nothing was pushed (mise run tilt:phone-connect)." >&2
  exit 1
fi

found=0
for dir in "$SRC_ROOT"/*/vits-piper-*/; do
  [ -d "$dir" ] || continue
  found=1
  short="$(basename "$(dirname "$dir")")"
  onnx_count="$(find "$dir" -maxdepth 1 -type f -name '*.onnx' | wc -l | tr -d ' ')"
  if [ "$onnx_count" -ne 1 ]; then
    echo "Skipping $short: expected 1 .onnx file in $dir, found $onnx_count." >&2
    continue
  fi
  onnx="$(find "$dir" -maxdepth 1 -type f -name '*.onnx' | head -n 1)"
  if [ ! -f "$dir/tokens.txt" ] || [ ! -d "$dir/espeak-ng-data" ]; then
    echo "Skipping $short: missing tokens.txt or espeak-ng-data in $dir." >&2
    continue
  fi

  dest="$DEST_ROOT/$short"
  "$adb" -s "$phone" shell mkdir -p "$dest/espeak-ng-data"
  "$adb" -s "$phone" push "$onnx" "$dest/model.onnx" >/dev/null
  "$adb" -s "$phone" push "$dir/tokens.txt" "$dest/tokens.txt" >/dev/null
  "$adb" -s "$phone" push "$dir/espeak-ng-data/." "$dest/espeak-ng-data/" >/dev/null

  model_size="$(wc -c < "$onnx" | tr -d ' ')"
  tokens_size="$(wc -c < "$dir/tokens.txt" | tr -d ' ')"
  data_size="$(du -sk "$dir/espeak-ng-data" | awk '{print $1}')"
  echo "$short: model.onnx=${model_size}B tokens.txt=${tokens_size}B espeak-ng-data=${data_size}KB"
done

if [ "$found" -eq 0 ]; then
  echo "No extracted voices found under $SRC_ROOT/*/vits-piper-*/." >&2
  exit 1
fi
