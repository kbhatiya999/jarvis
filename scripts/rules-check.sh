#!/usr/bin/env bash
# Step: run shared rule cases (:rules-check) on a throwaway local embedded Neo4j Community database.
# Never invokes fnox / scripts/run.sh and strips any real database environment variables first.
set -euo pipefail
cd "$(dirname "$0")/.."

env \
  -u JARVIS_EVAL_NEO4J_URL \
  -u JARVIS_EVAL_NEO4J_USER \
  -u JARVIS_EVAL_NEO4J_PASSWORD \
  -u NEO4J_URI \
  -u NEO4J_USERNAME \
  -u NEO4J_PASSWORD \
  ./gradlew --no-daemon :rules-check:testDebugUnitTest --rerun-tasks
