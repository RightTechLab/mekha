#!/usr/bin/env bash
# Runs the shared module's Compose UI tests on an iOS simulator.
# Usage: ui-test.sh [screenshot dir]   (PNG screenshots the tests take go there)
# The Kotlin Toolchain does not bundle compose resources into the iOS test binary (observed: fonts
# fail with MissingResourceException), so this stages them where the binary looks, links, and runs.
set -euo pipefail
APP=$(cd "$(dirname "$0")/../app" && pwd)
OUT=${1:-}
RES=$APP/build/tasks/_shared_linkIosSimulatorArm64TestDebug/compose-resources/composeResources/com.mekha.app.resources
# The tests link the Rust library ffi.sh builds; a stale one tests old Rust without any warning.
"$(dirname "$0")/ffi.sh" build >/dev/null
cd "$APP"
stage() { mkdir -p "$RES" && cp -R "$APP/shared/composeResources/." "$RES/"; }
stage
# The first run of a clean tree links the binary, which can clear the staged files; stage again and rerun once.
if [ -n "$OUT" ]; then export SIMCTL_CHILD_MEKHA_SHOTS="$OUT"; fi
# AdoptFlowTest opens the Expo app's schema-v6 database that the Rust tests use.
export SIMCTL_CHILD_MEKHA_FIXTURES="$(cd "$APP/../../mekha-core/tests/fixtures" && pwd)"
./kotlin test -m shared -p iosSimulatorArm64 || { stage; ./kotlin test -m shared -p iosSimulatorArm64; }
