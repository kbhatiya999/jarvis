#!/usr/bin/env bash
# Step: build the signed APK. This is the only way Jarvis APKs are made: releases (from the
# Mac or GitHub Actions) and phone installs all use it, signed with the same key, so any copy can update any other.
# Version name: see scripts/version.sh (also used by the iOS build).
set -euo pipefail
cd "$(dirname "$0")/.."
KS="${SIGNING_KEYSTORE_PATH:-$(fnox get SIGNING_KEYSTORE_PATH)}"  # GitHub Actions sets it
[ -n "$KS" ] || { echo "No signing key. Run: mise run tilt:keystore-gen" >&2; exit 1; }
APP_VERSION="$(scripts/version.sh)"
export APP_VERSION
# Version code (what Android compares): minutes since 2020 of a commit, not of the build. A release takes HEAD's commit
# time; a dev build takes the latest release tag's, so it never outranks that release ("can't install older version").
if [ -z "${APP_VERSION_CODE:-}" ]; then
  if [ -s .tilt-inputs/version ]; then ref=HEAD
  else
    ref="$(git describe --tags --abbrev=0 --match 'v[0-9]*.[0-9]*.[0-9]*' 2>/dev/null || true)"
    # A release made before this rule was numbered by build time: keep doing that until a newer release exists.
    [ -n "$ref" ] && git grep -q 'APP_VERSION_CODE=' "$ref" -- scripts/build.sh || ref=""
  fi
  if [ -n "$ref" ]; then
    APP_VERSION_CODE=$(( $(git log -1 --format=%ct "$ref^{commit}") / 60 - 26297280 ))
    export APP_VERSION_CODE
  fi
fi
# How much the app logs by default (the user can change it in Settings > Logs). From LOG_LEVEL, else
# .tilt-inputs/log-level (tilt:release --log-level); else info for a release, debug for a dev build.
if [ -z "${LOG_LEVEL:-}" ]; then
  if [ -s .tilt-inputs/log-level ]; then LOG_LEVEL="$(cat .tilt-inputs/log-level)"
  elif [ -s .tilt-inputs/version ]; then LOG_LEVEL=info
  else LOG_LEVEL=debug; fi
fi
case "$LOG_LEVEL" in error|warn|info|debug) ;; *) echo "Bad log level '$LOG_LEVEL' (error, warn, info or debug)" >&2; exit 1 ;; esac
export LOG_LEVEL
# T121 your own media and voice go only into a dev build; a release (a version is set) or CI never carries them.
if [ -s .tilt-inputs/version ] || [ -n "${CI:-}" ]; then export JARVIS_LOCAL_MEDIA=0; else export JARVIS_LOCAL_MEDIA=1; fi
echo "Own media packed: $JARVIS_LOCAL_MEDIA"
echo "Log level: $LOG_LEVEL"
echo "Building Jarvis $APP_VERSION"
scripts/run.sh ./gradlew --no-daemon assembleRelease
cp app/build/outputs/apk/release/app-release.apk "app/build/outputs/apk/release/jarvis-$APP_VERSION.apk"
echo "APK: app/build/outputs/apk/release/jarvis-$APP_VERSION.apk"
