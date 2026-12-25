#!/usr/bin/env bash
# Runs Gradle for the Android app: the tasks given, else the release build. The tools here call it.
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
props=()
[ -n "${STILL_MUSIC_HOME:-}" ] && props+=("-PstillMusicHome=$STILL_MUSIC_HOME")
[ -n "${STILL_MUSIC_RELEASE:-}" ] && props+=("-PstillMusicRelease=$STILL_MUSIC_RELEASE")
[ $# -eq 0 ] && set -- :app:assembleRelease
exec "$here/gradlew" -p "$here" "${props[@]}" "$@"
