#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
export KITSU_NATIVE_EXPORT="$PWD/app/src/beta/assets"
bash ./gradlew -PkitsuBeta "$@" :app:testDebugUnitTest --tests '*NativeFilmTableTest.nativeCatalogMatchesSource' --rerun-tasks
test "$(find "$KITSU_NATIVE_EXPORT/film49" -name '*.klut' | wc -l)" -eq 48
bash ./gradlew -PkitsuBeta "$@" :app:assembleDebug
