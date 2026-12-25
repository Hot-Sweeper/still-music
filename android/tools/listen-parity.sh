#!/usr/bin/env bash
# The phone hears what the computer hears: makes the desktop's reference
# (tools/listen-reference.mjs: the songs given, the vibe words, queries and
# names through desktop/embed-worker.mjs) and runs ListenParityTest, the
# phone's own listening code on the JVM, against it. Prints every cosine.
# Needs node 20+, ffmpeg, the desktop's node_modules and its model files
# (STILL_LISTEN_MODELS; else ~/Data/still-music/models when it is there, else
# $XDG_DATA_HOME/still-music/models, as desktop/listening-files.js; only read).
#   tools/listen-parity.sh song.mp3 [song2.flac ...]
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
models="${STILL_LISTEN_MODELS:-$HOME/Data/still-music/models}"
[ -d "$models" ] || [ -n "${STILL_LISTEN_MODELS:-}" ] || models="${XDG_DATA_HOME:-$HOME/.local/share}/still-music/models"
[ -d "$models" ] || { echo "no listening files at $models"; exit 2; }
[ $# -gt 0 ] || { echo "give one or more songs"; exit 2; }
scratch="$(mktemp -d "${STILL_LISTEN_SCRATCH:-/dev/shm}/still-listen.XXXXXX")"
trap 'rm -rf "$scratch"' EXIT
# transformers.js reads the models through links, so nothing is ever written beside them.
mkdir -p "$scratch/models"
cp -rs "$models/." "$scratch/models/"
node "$here/tools/listen-reference.mjs" "$scratch/models" "$scratch/ref" "$@"
# The radio's reference needs no models: app/sound.js on a made up library (written into the tests).
node "$here/tools/radio-reference.mjs"
STILL_LISTEN_MODELS="$models" STILL_LISTEN_REF="$scratch/ref" \
  "$here/tools/build.sh" :app:testDebugUnitTest --tests app.still.music.listen.ListenParityTest --tests app.still.music.listen.RadioParityTest
cat "$scratch/ref/parity.txt"
