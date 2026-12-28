#!/bin/sh
# The shared Still kit (still-ecosystem/kit/sync.mjs, plans/APP-STRUCTURE.md, The shared kits).
# kit/sync.mjs copies the web kit into app/vendor/still/ (still-app.json kits.web) with KIT.json
# beside it (kit version, ecosystem commit, sha256 of every file). This script then inlines the
# kit's icon sprite into app/index.html, so the app stays self-contained: Electron loads app/
# from disk (file:// pages cannot reach an outside sprite) and the home serves app/ as is.
# The inlined sprite is icons/sprite.svg with the default stroke attributes taken off each
# <symbol>: app.css sets the same ones on .ic (stroke 1.8, round caps and joins, no fill), and
# leaving them to CSS keeps the app's own overrides working (the filled home tab, thinner glyphs
# on big covers, the window controls' 1.75). The paths and their own fills are untouched.
#
#   sync-kit.sh          sync the kit and inline the icons now
#   sync-kit.sh --check  fail (exit 1) when a kit file was edited here (pin), the ecosystem's kit
#                        is newer (fresh) or the inlined icons differ from the kit's. Without the
#                        ecosystem on this machine the pin is checked from KIT.json alone.
#                        scripts/check.sh and server/test/still-sync.test.mjs run it.
set -eu
here="$(cd "$(dirname "$0")/.." && pwd)"
eco="${STILL_ECOSYSTEM:-${STILL_ECOSYSTEM_DIR:-$HOME/Projects/still-ecosystem}}"
kit="$here/app/vendor/still"
sprite="$kit/icons/sprite.svg"
html="$here/app/index.html"
start='<!-- still-icons: start (scripts/sync-kit.sh, do not edit) -->'
end='<!-- still-icons: end -->'

inline() {
  printf '%s\n' "$start"
  sed -e '/^<!--/d' \
      -e 's/<symbol id="\([^"]*\)" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">/<symbol id="\1" viewBox="0 0 24 24">/' \
      "$1"
  printf '%s\n' "$end"
}
current_inline() {
  awk '/^<!-- still-icons: start/ { on = 1 } on { print } $0 == "<!-- still-icons: end -->" { on = 0 }' "$html"
}

if [ "${1:-}" = "--check" ]; then
  if [ -f "$eco/kit/sync.mjs" ]; then
    node "$eco/kit/sync.mjs" "$here" --check >/dev/null || exit 1
  else
    node "$here/scripts/kit-pin.mjs" "$here" || exit 1
  fi
  [ "$(inline "$sprite")" = "$(current_inline)" ] || { echo "error: the icons inlined in app/index.html differ from the kit's; run scripts/sync-kit.sh" >&2; exit 1; }
  node "$here/scripts/notification-icons.mjs" --check
  exit 0
fi

[ -f "$eco/kit/sync.mjs" ] || { echo "no Still ecosystem at $eco (set STILL_ECOSYSTEM)" >&2; exit 1; }
node "$eco/kit/sync.mjs" "$here"
grep -q '^<!-- still-icons: start' "$html" || { echo "markers missing in $html" >&2; exit 1; }
tmp="$html.tmp"
block="$html.icons.tmp"
inline "$sprite" >"$block"
awk -v f="$block" '
  /^<!-- still-icons: start/ { while ((getline l < f) > 0) print l; skip = 1; next }
  $0 == "<!-- still-icons: end -->" { skip = 0; next }
  !skip { print }
' "$html" >"$tmp"
mv "$tmp" "$html"
rm -f "$block"
echo "inlined $(grep -c '<symbol' "$sprite") icons into app/index.html"

node "$here/scripts/notification-icons.mjs"
