#!/usr/bin/env bash
# Still Connect end to end, without a phone: starts a throwaway home on this
# computer (empty library, its own data, a free port), pairs, and runs
# ConnectLiveTest, where the phone's real Connect code (live line, reports,
# commands) plays against tools/connect-desktop.mjs as the desktop. The home
# and its folders are gone afterwards. Needs node 20+; uses tools/build.sh.
# Include --tests '*ConnectFadeTest' for tap-to-audio measurements and the
# scripted two-way overlap. Timings are in the test report's standard output.
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
scratch="$(mktemp -d "${STILL_CONNECT_SCRATCH:-/dev/shm}/still-connect.XXXXXX")"
port="${STILL_CONNECT_PORT:-$((47000 + RANDOM % 1000))}"
mkdir -p "$scratch/library" "$scratch/data"
STILL_MUSIC_LIBRARY="$scratch/library" STILL_MUSIC_DATA="$scratch/data" STILL_MUSIC_PORT="$port" STILL_MUSIC_NAME=Test \
  node "$here/../server/home.mjs" > "$scratch/home.log" 2>&1 &
home=$!
trap 'kill $home 2>/dev/null || true; rm -rf "$scratch"' EXIT
for _ in $(seq 50); do curl -fs "http://localhost:$port/api/hello" >/dev/null 2>&1 && break; sleep 0.2; done
token="$(curl -fs -X POST -H 'content-type: application/json' -d '{"device":"connect-check"}' "http://localhost:$port/api/pair" | python3 -c 'import json,sys;print(json.load(sys.stdin)["token"])')"
STILL_CONNECT_HOME="http://localhost:$port" STILL_CONNECT_TOKEN="$token" \
  "$here/tools/build.sh" :app:testDebugUnitTest --tests app.still.music.ConnectLiveTest "$@"
