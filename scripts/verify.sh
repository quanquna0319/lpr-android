#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

./gradlew --no-daemon testDebugUnitTest lintDebug assembleDebug assembleRelease

SDK_DIR="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
APKSIGNER="$SDK_DIR/build-tools/35.0.0/apksigner"
if [[ -x "$APKSIGNER" ]]; then
  "$APKSIGNER" verify --verbose app/build/outputs/apk/release/app-release.apk
fi

printf '\nDebug APK:  %s\n' "$ROOT/app/build/outputs/apk/debug/app-debug.apk"
printf 'Release APK: %s\n' "$ROOT/app/build/outputs/apk/release/app-release.apk"
