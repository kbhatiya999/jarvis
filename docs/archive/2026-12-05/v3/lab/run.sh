#!/usr/bin/env bash
# Dry-runs the PARA-close schema on a throwaway Neo4j 5 in Docker (never AuraDB, no secrets).
#   docs/v3/lab/run.sh [scenario ...]        e.g. s01 s03; all if omitted
#   LAB_KEEP=1 keeps the container between runs (fast iteration); remove it with: docker rm -f jarvis-para-lab
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
name="jarvis-para-lab"
if ! docker info >/dev/null 2>&1; then
  command -v colima >/dev/null && { echo "==> starting Colima"; colima start --cpu 2 --memory 4; } \
    || { echo "Docker isn't running" >&2; exit 1; }
fi
if ! docker ps --format '{{.Names}}' | grep -qx "$name"; then
  echo "==> starting a disposable neo4j:5-community ($name)"
  docker run -d --rm --name "$name" -p 127.0.0.1::7687 -e NEO4J_AUTH=none -e NEO4J_dbms_usage__report_enabled=false \
    -e NEO4J_server_memory_heap_max__size=1G neo4j:5-community >/dev/null
fi
[ -n "${LAB_KEEP:-}" ] || trap 'docker rm -f "$name" >/dev/null 2>&1 || true' EXIT
port="$(docker port "$name" 7687/tcp | head -1 | sed 's/.*://')"
export LAB_URI="bolt://127.0.0.1:$port"
cd "$here" && uv run --quiet --script suite.py "$@"
