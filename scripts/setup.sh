#!/usr/bin/env bash
# 147/1.1 First-time setup, safe to repeat. Run with: mise run setup  (the Android SDK step runs first)
#   1. tools from mise.toml are installed (mise install)
#   2. folders Tilt and the scripts write to exist
#   3. Gollum (the notes wiki) gem is installed into .tilt-inputs/gems
#   4. the Persona Studio virtualenv is synced (uv sync) so serve does not stall on a first download
#   5. fnox config resolves and which secrets are still empty is listed (never their values)
set -euo pipefail
cd "$(dirname "$0")/.."
step() { printf '\n== %s\n' "$*"; }

step "Tools (mise install)"
mise install

step "Folders"
mkdir -p .tilt-inputs/logs
echo ".tilt-inputs/ ready"

step "Gollum (notes wiki)"
export GEM_HOME="$PWD/.tilt-inputs/gems" PATH="$PWD/.tilt-inputs/gems/bin:$PATH"
if command -v gollum >/dev/null; then echo "gollum present"; else gem install gollum --no-document; fi

step "Persona Studio virtualenv"
( cd tools/persona_studio && uv sync --frozen )

step "Secrets (fnox)"
if fnox check >/dev/null 2>&1; then
  echo "fnox config resolves"
else
  echo "fnox check reported problems; run: fnox check" >&2
fi
if [ -f fnox.local.toml ]; then echo "fnox.local.toml present (your own values)"; else echo "no fnox.local.toml: copy your keys in only when a task needs them"; fi

printf '\nSetup done. Next: mise run serve\n'
