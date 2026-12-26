#!/bin/bash
# Still Music home on a Linux server: a Debian or Ubuntu machine, virtual machine or container (Proxmox LXC
# too). It installs into one folder, runs as a user of its own, and shows the code your phone scans.
#
#   curl -fsSL https://raw.githubusercontent.com/Hot-Sweeper/still-music/main/server/setup.sh | sudo bash
#
# With choices:  … | sudo bash -s -- --music /data/music --name Basement
#
#   --music <folder>   your music (default /srv/music)
#   --name <name>      what your devices call this home (default: this machine's name)
#   --no-tailscale     leave Tailscale alone (you set it up yourself)
#
# Run it again to change these. Later: still-music-home code | update | log | status | remove
set -euo pipefail

# All of it is read before any of it runs: a download that breaks off does nothing.
main() {
REPO=Hot-Sweeper/still-music
DIR=/opt/still-music
DATA=/var/lib/still-music
CONF=/etc/still-music-home.env
WHO=still-music
UNIT=still-music-home
NODE_LINE=latest-v24.x
PORT=4747

say() { printf '\n\033[1m%s\033[0m\n' "$*"; }
note() { printf '  %s\n' "$*"; }
stop() { printf '\n\033[1mStopped:\033[0m %s\n' "$*" >&2; exit 1; }

MUSIC='' NAME='' TAILNET=1 UPDATE=0
while [ $# -gt 0 ]; do
  case "$1" in
    --music) MUSIC=${2:?--music needs a folder}; shift 2;;
    --name) NAME=${2:?--name needs a name}; shift 2;;
    --no-tailscale) TAILNET=0; shift;;
    --update) UPDATE=1; shift;;
    *) stop "I do not know $1";;
  esac
done

[ "$(id -u)" = 0 ] || stop 'Run it as root: put sudo in front of bash.'
[ -d /run/systemd/system ] || stop 'This needs a system with systemd.'
case "$(uname -m)" in
  x86_64) ARCH=x64;;
  aarch64) ARCH=arm64;;
  *) stop "There is no Node.js 24 for $(uname -m).";;
esac
ldd --version 2>&1 | grep -qi musl && stop 'Alpine is not supported. Use a Debian or Ubuntu container.'

# What an earlier run chose stays, unless it is chosen anew.
before() { [ -f "$CONF" ] && sed -n "s/^$1=//p" "$CONF" | tail -n 1 || true; }
MUSIC=${MUSIC:-$(before STILL_MUSIC_LIBRARY)}; MUSIC=${MUSIC:-/srv/music}
NAME=${NAME:-$(before STILL_MUSIC_NAME)}; NAME=${NAME:-$(hostname)}
case "$MUSIC" in /*) ;; *) stop "--music needs a full path, like /srv/music";; esac
case "$MUSIC$NAME" in *$'\n'*) stop 'Names on one line, please.';; esac

# A machine just started is often still updating itself: apt says so, and gets another try when that is done.
patient() {
  local log=$1 n; shift
  for n in $(seq 1 40); do
    "$@" >"$log" 2>&1 </dev/null && return 0
    grep -qiE 'could not get lock|unable to (lock|acquire)' "$log" || return 1
    [ "$n" != 1 ] || note 'Waiting for another installation to finish'
    sleep 15
  done
  return 1
}
TMP=$(mktemp -d "${TMPDIR:-/var/tmp}/still-music.XXXXXX")
trap 'rm -rf "$TMP"' EXIT

say 'What it needs'
MISSING=''
for t in curl:curl ffmpeg:ffmpeg xz:xz-utils tar:tar; do command -v "${t%%:*}" >/dev/null || MISSING="$MISSING ${t#*:}"; done
[ -e /etc/ssl/certs/ca-certificates.crt ] || [ ! -d /etc/apt ] || MISSING="$MISSING ca-certificates"
if [ -n "$MISSING" ]; then
  command -v apt-get >/dev/null || stop "Please install these first:$MISSING"
  note "Installing$MISSING"
  export DEBIAN_FRONTEND=noninteractive
  { patient "$TMP/apt.log" apt-get update && patient "$TMP/apt.log" apt-get install -y --no-install-recommends $MISSING; } || { tail -n 15 "$TMP/apt.log" >&2; stop 'apt could not install them.'; }
else note 'All there'; fi

mkdir -p "$DIR"
SUMS=$(curl -fsSL "https://nodejs.org/dist/$NODE_LINE/SHASUMS256.txt") || stop 'nodejs.org does not answer.'
WANT=$(printf '%s\n' "$SUMS" | grep "linux-$ARCH.tar.xz\$") || stop 'nodejs.org has no such file.'
SUM=${WANT%% *} FILE=${WANT##* }
if [ "$(cat "$DIR/node/.file" 2>/dev/null || true)" != "$FILE" ]; then
  note "Fetching ${FILE%.tar.xz}"
  curl -fsSL -o "$TMP/$FILE" "https://nodejs.org/dist/$NODE_LINE/$FILE"
  echo "$SUM  $TMP/$FILE" | sha256sum -c --quiet || stop 'The Node.js download is damaged.'
  rm -rf "$DIR/node.new"; mkdir "$DIR/node.new"
  tar -xJf "$TMP/$FILE" -C "$DIR/node.new" --strip-components=1 --no-same-owner
  echo "$FILE" >"$DIR/node.new/.file"
  rm -rf "$DIR/node"; mv "$DIR/node.new" "$DIR/node"
fi

say 'Still Music home'
if [ -n "${STILL_MUSIC_SOURCE:-}" ]; then
  TAG=${STILL_MUSIC_TAG:-test}; cp "$STILL_MUSIC_SOURCE" "$TMP/app.tar.gz"
else
  # The newest release: where the "latest" page leads.
  TAG=$(curl -fsSLI -o /dev/null -w '%{url_effective}' "https://github.com/$REPO/releases/latest"); TAG=${TAG##*/}
  case "$TAG" in v[0-9]*) ;; *) stop 'GitHub does not say which release is the newest.';; esac
  curl -fsSL -o "$TMP/app.tar.gz" "https://github.com/$REPO/archive/refs/tags/$TAG.tar.gz" || stop "Release $TAG could not be fetched."
fi
rm -rf "$DIR/app.new"; mkdir "$DIR/app.new"
tar -xzf "$TMP/app.tar.gz" -C "$DIR/app.new" --strip-components=1 --no-same-owner
[ -f "$DIR/app.new/server/tailnet.mjs" ] || { rm -rf "$DIR/app.new"; stop "Release $TAG is older than this setup."; }
echo "$TAG" >"$DIR/app.new/.release"
note "Version ${TAG#v}"

id -u "$WHO" >/dev/null 2>&1 || useradd --system --home-dir "$DATA" --shell /usr/sbin/nologin "$WHO"
install -d -o "$WHO" -g "$WHO" -m 750 "$DATA"
# Only a folder made here, or an empty one, is given to the home. Nobody's music changes its owner.
if [ ! -d "$MUSIC" ]; then mkdir -p "$MUSIC"; chown "$WHO:$WHO" "$MUSIC"
elif [ -z "$(ls -A "$MUSIC" 2>/dev/null)" ]; then chown "$WHO:$WHO" "$MUSIC" 2>/dev/null || true; fi

umask 022
cat >"$CONF" <<EOF
STILL_MUSIC_LIBRARY=$MUSIC
STILL_MUSIC_DATA=$DATA
STILL_MUSIC_NAME=$NAME
STILL_MUSIC_PORT=$PORT
EOF
# No sandboxing that needs mounts of its own: a container without nesting cannot do that, and the unit would not start.
cat >/etc/systemd/system/$UNIT.service <<EOF
[Unit]
Description=Still Music home
After=network-online.target tailscaled.service
Wants=network-online.target
RequiresMountsFor="$MUSIC"

[Service]
User=$WHO
EnvironmentFile=$CONF
ExecStart=$DIR/node/bin/node $DIR/app/server/home.mjs
Restart=always
RestartSec=5
NoNewPrivileges=yes
UMask=0022

[Install]
WantedBy=multi-user.target
EOF
cat >/usr/local/bin/still-music-home <<EOF
#!/bin/bash
# Still Music home on this machine (server/setup.sh made this).
set -e
[ "\$(id -u)" = 0 ] || exec sudo "\$0" "\$@"
case "\${1:-}" in
  code) exec env STILL_MUSIC_PORT=$PORT $DIR/node/bin/node $DIR/app/server/tailnet.mjs;;
  update) curl -fsSL https://raw.githubusercontent.com/$REPO/main/server/setup.sh | bash -s -- --update;;
  log) exec journalctl -u $UNIT -n 100 -f;;
  status) echo "Version \$(cat $DIR/app/.release)"; exec systemctl status --no-pager $UNIT;;
  remove)
    systemctl disable --now $UNIT || true
    command -v tailscale >/dev/null && tailscale serve --https=$PORT off >/dev/null 2>&1 || true
    rm -rf $DIR /etc/systemd/system/$UNIT.service $CONF /usr/local/bin/still-music-home
    systemctl daemon-reload
    echo "Removed. Your music stays where it is, and the library (likes, playlists, covers) in $DATA.";;
  *) echo "still-music-home code      the code your phone scans"
     echo "still-music-home update    the newest version"
     echo "still-music-home status    is it running"
     echo "still-music-home log       what it says"
     echo "still-music-home remove    take it off this machine, your music stays"
     [ -z "\${1:-}" ];;
esac
EOF
chmod 755 /usr/local/bin/still-music-home

# The new version goes in the old one's place, and the old one comes back if the new one does not answer.
answers() { for _ in $(seq 1 40); do curl -fsS "http://127.0.0.1:$PORT/api/hello" 2>/dev/null | grep -q still-music-home && return 0; sleep 0.5; done; return 1; }
systemctl daemon-reload
systemctl stop $UNIT 2>/dev/null || true
if curl -s -o /dev/null --max-time 2 "http://127.0.0.1:$PORT/"; then rm -rf "$DIR/app.new"; stop "Something else already uses port $PORT here."; fi
rm -rf "$DIR/app.old"
[ -d "$DIR/app" ] && mv "$DIR/app" "$DIR/app.old"
mv "$DIR/app.new" "$DIR/app"
systemctl enable --quiet $UNIT
systemctl restart $UNIT
if ! answers; then
  journalctl -u $UNIT -n 15 --no-pager -o cat >&2 || true
  if [ -d "$DIR/app.old" ]; then
    rm -rf "$DIR/app"; mv "$DIR/app.old" "$DIR/app"; systemctl restart $UNIT
    stop 'The new version does not start. The one before runs again.'
  fi
  stop 'It does not start. The lines above say why.'
fi
rm -rf "$DIR/app.old"
note "Running as \"$NAME\", music in $MUSIC"

if ! runuser -u "$WHO" -- test -r "$MUSIC" -a -x "$MUSIC"; then
  note "It may not read $MUSIC. Allow it for the user $WHO, or for everyone: chmod -R a+rX"
elif ! runuser -u "$WHO" -- test -w "$MUSIC"; then
  UIDN=$(id -u "$WHO") SHIFT=$(awk 'NR==1 { print $2 }' /proc/self/uid_map)
  note "It can play what is in $MUSIC, but not add songs: songs from your phone cannot be saved."
  if [ "$SHIFT" != 0 ]; then note "To allow it, on the Proxmox machine itself: chown -R $((SHIFT + UIDN)):$((SHIFT + UIDN)) <the folder there>"
  else note "To allow it: chown -R $WHO:$WHO $MUSIC"; fi
fi

[ "$UPDATE" = 0 ] || { say "Up to date (${TAG#v})"; exit 0; }
[ "$TAILNET" = 1 ] || { say 'Done'; note 'When Tailscale is set up here: still-music-home code'; exit 0; }

say 'Tailscale, so only your own devices reach it'
if ! command -v tailscale >/dev/null; then
  note 'Installing it'
  curl -fsSL https://tailscale.com/install.sh >"$TMP/tailscale.sh"
  patient "$TMP/tailscale.log" sh "$TMP/tailscale.sh" || { tail -n 15 "$TMP/tailscale.log" >&2; stop 'Tailscale could not be installed.'; }
fi
# A container without the network device (Proxmox's default) works all the same, in Tailscale's own way.
if [ ! -c /dev/net/tun ] && [ -f /etc/default/tailscaled ] && ! grep -q userspace-networking /etc/default/tailscaled; then
  sed -i 's/^FLAGS=.*/FLAGS="--tun=userspace-networking"/' /etc/default/tailscaled
  systemctl restart tailscaled
fi
# Started, not restarted: whoever sits here over Tailscale stays connected.
systemctl enable --quiet --now tailscaled 2>/dev/null || true
for _ in $(seq 1 20); do tailscale status --json >/dev/null 2>&1 && break; sleep 0.5; done
if ! tailscale status >/dev/null 2>&1; then
  note 'Sign in with the login your phone and computer use:'
  tailscale up --qr
fi

say 'Connect your devices'
still-music-home code || note 'Then: still-music-home code'
}
main "$@"
