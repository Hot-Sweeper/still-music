#!/bin/sh
# Still Music's one check (still-ecosystem plans/APP-STRUCTURE.md, The checks). `npm run check`
# in desktop/ runs it; it fails on the first problem:
#   1. sync-kit.sh --check: the kit copy is pinned and current and its icons are inlined;
#   2. the shared kit check (scripts/still/check.mjs, synced from still-ecosystem/kit): typed
#      English, dashes, Never words, missing German, What's new, contracts, stray colours;
#      and release/whatsnew.json is made from the notes (scripts/whatsnew.mjs);
#   3. --all: every unit test (still-app.json check.tests).
set -eu
here="$(cd "$(dirname "$0")/.." && pwd)"
sh "$here/scripts/sync-kit.sh" --check
cd "$here"
node scripts/whatsnew.mjs --check
node scripts/still/check.mjs . --all
