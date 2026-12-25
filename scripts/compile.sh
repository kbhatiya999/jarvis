#!/usr/bin/env bash
# Step: compile Kotlin only (145/40.122). No APK, signing, shrinking or lint, and no test is run. Keeps the Gradle daemon warm.
# "tests" also compiles every module's unit-test sources.
set -euo pipefail
cd "$(dirname "$0")/.."
targets=(:app:compileDebugKotlin)
if [ "${1:-}" = "tests" ]; then targets+=(compileDebugUnitTestKotlin compileDebugUnitTestKotlinAndroid); fi
scripts/run.sh ./gradlew --continue "${targets[@]}"
