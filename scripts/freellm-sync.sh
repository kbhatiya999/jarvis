#!/usr/bin/env bash
# Update the bundled copy of FreeLLMAPI's public model catalogue (handover 25/2.2).
#
#   mise run freellm:sync            fetch the latest public (monthly, no key) catalogue, check it, replace the bundled copy
#   mise run freellm:sync -- --check say whether a newer one exists, change nothing
#   mise run freellm:sync -- --no-test   skip the module's tests (not recommended)
#
# The file is stored exactly as fetched (its Ed25519 signature is over those bytes). What is checked: it is a monthly-tier catalogue (never the
# paid live feed), it is valid JSON with models[], the signature verifies against the key pinned in FreeLLMAPI's own source when this
# machine's openssl can (the module's SignatureTest always does), and the module's tests pass (they read it with the library's parser, so a
# changed format fails here and not in the app). On any failure the old files are put back.
set -euo pipefail
cd "$(dirname "$0")/.."

URL="${FREELLM_CATALOG_URL:-https://api.freellmapi.co/v1/latest}"
REPO="https://github.com/tashfeenahmed/freellmapi"
DIR=freellm/src/androidMain/resources/dev/freellm
CATALOG="$DIR/freellmapi-catalog.json"
SOURCE="$DIR/freellmapi-source.json"
# FreeLLMAPI's pinned catalogue key (server/src/services/catalog-sync.ts, PINNED_CATALOG_PUBKEY)
PUBKEY_B64="MCowBQYDK2VwAyEAq9yv4+3EeyMHKsfVYBhkcz1lYgIXSUeHNnN6tNgYX3k="

check_only=0; run_tests=1
for a in "$@"; do
  case "$a" in
    --check) check_only=1 ;;
    --no-test) run_tests=0 ;;
    *) echo "unknown argument: $a" >&2; exit 2 ;;
  esac
done

work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
echo "Fetching $URL"
curl -fsS -D "$work/headers" -o "$work/catalog.json" "$URL"
hdr() { grep -i "^$1:" "$work/headers" | head -1 | cut -d: -f2- | tr -d '\r' | sed 's/^ *//'; }
signature="$(hdr x-catalog-signature)"; tier="$(hdr x-catalog-tier)"; version="$(hdr x-catalog-version)"
[ -n "$signature" ] || { echo "The response carries no x-catalog-signature: refusing it." >&2; exit 1; }
[ "$tier" = "monthly" ] || { echo "The response is the '$tier' tier. Only the public monthly catalogue is bundled: refusing it." >&2; exit 1; }
jq -e '(.models | type == "array" and length > 0) and (.version | type == "string") and (.generatedAt | type == "string")' "$work/catalog.json" >/dev/null \
  || { echo "The response is not a catalogue with models[]: refusing it." >&2; exit 1; }
body_version="$(jq -r .version "$work/catalog.json")"
[ "$body_version" = "$version" ] || { echo "Header version $version and body version $body_version differ: refusing it." >&2; exit 1; }

# signature, when this openssl can do raw Ed25519 (the module's SignatureTest checks it on the JVM in any case)
if printf '%s' "$PUBKEY_B64" | base64 -d > "$work/pub.der" 2>/dev/null && printf '%s' "$signature" | base64 -d > "$work/sig.bin" 2>/dev/null; then
  if openssl pkey -pubin -inform DER -in "$work/pub.der" -out "$work/pub.pem" 2>/dev/null \
     && openssl pkeyutl -verify -pubin -inkey "$work/pub.pem" -rawin -in "$work/catalog.json" -sigfile "$work/sig.bin" >/dev/null 2>&1; then
    echo "Signature verified with openssl."
  else
    echo "openssl could not verify the signature here (older openssl?); the module's SignatureTest will."
  fi
fi

old_version="none"; [ -f "$SOURCE" ] && old_version="$(jq -r .snapshotVersion "$SOURCE")"
echo "Bundled: $old_version   Latest: $version ($(jq -r '.models | length' "$work/catalog.json") models, generated $(jq -r .generatedAt "$work/catalog.json"))"
if [ "$check_only" = 1 ]; then
  [ "$old_version" = "$version" ] && echo "Up to date." || echo "A newer catalogue exists: run mise run freellm:sync"
  exit 0
fi

mkdir -p "$DIR"
[ -f "$CATALOG" ] && cp "$CATALOG" "$work/catalog.old"; [ -f "$SOURCE" ] && cp "$SOURCE" "$work/source.old"
restore() {
  if [ -f "$work/catalog.old" ]; then cp "$work/catalog.old" "$CATALOG"; else rm -f "$CATALOG"; fi
  if [ -f "$work/source.old" ]; then cp "$work/source.old" "$SOURCE"; else rm -f "$SOURCE"; fi
}

commit="$(git ls-remote "$REPO" HEAD | cut -f1)"
[ -n "$commit" ] || commit="unknown"
cp "$work/catalog.json" "$CATALOG"
jq -n \
  --arg url "$URL" --arg version "$version" --arg generatedAt "$(jq -r .generatedAt "$work/catalog.json")" --arg tier "$tier" \
  --arg fetchedAt "$(date -u +%Y-%m-%dT%H:%M:%SZ)" --arg sha "$(shasum -a 256 "$work/catalog.json" | cut -d' ' -f1)" --arg sig "$signature" \
  --arg repo "$REPO" --arg commit "$commit" \
  '{url:$url, snapshotVersion:$version, generatedAt:$generatedAt, tier:$tier, fetchedAt:$fetchedAt, sha256:$sha, signature:$sig,
    repository:$repo, repositoryCommit:$commit, licence:"MIT (the repository code, (c) 2026 Tashfeen Ahmed)",
    licenceNote:"The catalogue data is served by api.freellmapi.co and its own licence is not stated; only the repository code is MIT. The public monthly tier is what every free install of FreeLLMAPI fetches without a key. Keep the MIT notice and credit FreeLLMAPI (https://github.com/tashfeenahmed/freellmapi) where this data is shipped; ask the author before redistributing it in a published library."}' > "$SOURCE"

if [ "$run_tests" = 1 ]; then
  echo "Running the module's tests against the new catalogue..."
  if ! mise exec -- ./gradlew -q :freellm:testDebugUnitTest; then
    restore
    echo "The tests failed against catalogue $version: the old files are back. Fix the parser (or the overrides in freellm/.../overrides.json, or the app's own) and run again." >&2
    exit 1
  fi
fi

if [ -f "$work/catalog.old" ]; then
  echo "Models added:   $(jq -n --slurpfile a "$work/catalog.old" --slurpfile b "$CATALOG" '[$b[0].models[] | "\(.platform)/\(.modelId)"] - [$a[0].models[] | "\(.platform)/\(.modelId)"] | length')"
  echo "Models removed: $(jq -n --slurpfile a "$work/catalog.old" --slurpfile b "$CATALOG" '[$a[0].models[] | "\(.platform)/\(.modelId)"] - [$b[0].models[] | "\(.platform)/\(.modelId)"] | length')"
fi
echo "Bundled catalogue $version (FreeLLMAPI commit ${commit:0:10}). Review with git diff --stat freellm/ and commit it."
