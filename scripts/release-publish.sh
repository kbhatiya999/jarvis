#!/usr/bin/env bash
# Step: tag and publish the GitHub release:
#   scripts/release-publish.sh [all|android|ios]
#     all      (default, CI): APK (Obtainium) + optional IPA + altstore-source.json
#     android  Android APK only (Obtainium)
#     ios      iOS IPA + altstore-source.json (creates release or attaches to existing vX.Y.Z)
set -euo pipefail
cd "$(dirname "$0")/.."

mode="${1:-all}"
case "$mode" in all|android|ios) ;; *) echo "Unknown publish mode '$mode'" >&2; exit 1 ;; esac

scripts/tilt-confirm.sh consume publish "Use the confirmation button in Tilt (or pass --yes to mise run tilt:release)."
cleanup() {
  rm -f .tilt-inputs/version .tilt-inputs/log-level .tilt-inputs/confirm-publish
}
trap cleanup EXIT INT TERM

V="$(cat .tilt-inputs/version 2>/dev/null || true)"
[ -n "$V" ] || { echo "No release in progress; run the release pipeline." >&2; exit 1; }

APK="app/build/outputs/apk/release/jarvis-v$V.apk"
IPA="ios/build/jarvis-v$V.ipa"
assets=()

# T121 the last gate: nothing of the owner's own goes into a public download.
if [ "$mode" != ios ]; then
  [ -f "$APK" ] || { echo "Missing $APK; the build step must run first." >&2; exit 1; }
  private="$(unzip -Z1 "$APK" | grep -E '^assets/(voice-local/|personas/)' | grep -vE '^assets/personas/mj/' || true)"
  if [ -n "$private" ]; then
    echo "Not publishing: this APK carries your own media:" >&2
    echo "$private" | head -20 >&2
    exit 1
  fi
fi

ensure_tag_and_push() {
  git push -q origin main
  if ! git rev-parse -q --verify "refs/tags/v$V" >/dev/null; then
    git tag -a "v$V" -m "Jarvis $V"
  fi
  git push -q origin "v$V"
}

case "$mode" in
  all)
    [ -f "$APK" ] || { echo "Missing $APK; the build step must run first." >&2; exit 1; }
    assets=("$APK")
    if [ -f "$IPA" ]; then
      scripts/altstore-source.sh "$V" "$IPA" > ios/build/altstore-source.json
      assets+=("$IPA" ios/build/altstore-source.json)
    else
      echo "No iOS build for v$V (needs Xcode); publishing Android only."
    fi
    ensure_tag_and_push
    gh release create "v$V" "${assets[@]}" --verify-tag --title "Jarvis $V" --generate-notes
    echo "Published v$V. Obtainium will offer it on its next check."
    ;;
  android)
    [ -f "$APK" ] || { echo "Missing $APK; the Android build step must run first." >&2; exit 1; }
    assets=("$APK")
    ensure_tag_and_push
    gh release create "v$V" "${assets[@]}" --verify-tag --title "Jarvis $V" --generate-notes
    echo "Published Android v$V. Obtainium will offer it on its next check."
    ;;
  ios)
    [ -f "$IPA" ] || { echo "Missing $IPA; the iOS build step must run first." >&2; exit 1; }
    scripts/altstore-source.sh "$V" "$IPA" > ios/build/altstore-source.json
    assets=("$IPA" ios/build/altstore-source.json)
    if gh release view "v$V" >/dev/null 2>&1; then
      gh release upload "v$V" "${assets[@]}" --clobber
      echo "Uploaded iOS v$V assets to existing GitHub release v$V."
    else
      ensure_tag_and_push
      gh release create "v$V" "${assets[@]}" --verify-tag --title "Jarvis $V" --generate-notes
      echo "Published iOS v$V."
    fi
    ;;
esac
