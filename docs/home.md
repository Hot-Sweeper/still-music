# Set up a home

A home is a small server on a computer that stays on. It keeps your songs, likes and playlists, and every device you connect gets them. You do not need one to use Still Music on a single device.

Only your own devices reach it. The home listens on its own machine only, and [Tailscale](https://tailscale.com) carries it to the rest. Your Tailscale login is the key: there is no password, and other people's logins get nothing.

## 1. What you need

- A computer that stays on (Linux, Windows or macOS) with [Node.js](https://nodejs.org) 24 and [ffmpeg](https://ffmpeg.org)
- Tailscale on that computer and on every device, all signed in with the same login

## 2. Start it

```bash
git clone https://github.com/Hot-Sweeper/still-music.git
cd still-music
node server/home.mjs
```

It needs no packages. To choose where things live, put a `server/home.config.json` there first:

```json
{
  "name": "Studio",
  "music": "/srv/music",
  "data": "/srv/still-music"
}
```

| Setting | Or as a variable | What | Without it |
| --- | --- | --- | --- |
| `music` | `STILL_MUSIC_LIBRARY` | Your music folder. Songs sent from devices go into `Still Music` inside it | `Music` in your home folder |
| `data` | `STILL_MUSIC_DATA` | The library, covers and plugins | `server/data` |
| `name` | `STILL_MUSIC_NAME` | The name your devices show | The computer's name |
| `port` | `STILL_MUSIC_PORT` | The port | `4747` |
| `owner` | `STILL_MUSIC_OWNER` | The Tailscale login that may connect | The login of this computer |
| `hosts` | `STILL_MUSIC_HOSTS` | More names it answers to, besides `*.ts.net` | None |

On Windows, write paths with two backslashes: `"D:\\Music"`.

## 3. Put it on your tailnet

```bash
tailscale serve --bg --https=4747 http://127.0.0.1:4747
```

Never use `tailscale funnel` for it: a home is not made to be public, and it refuses requests that come that way.

## 4. Connect your devices

- **Computer:** Settings, Your devices. The app finds the home by itself.
- **Phone:** Settings, and type the home's address, for example `studio.your-tailnet.ts.net`.

Songs then copy to each device, so everything plays offline too. You can switch that off per device.

`https://studio.your-tailnet.ts.net:4747` opens the player in a browser, and `/app` there has the Android app.

## Keep it running

**Linux**, as your own user. Save as `~/.config/systemd/user/still-music-home.service`, with your path:

```ini
[Unit]
Description=Still Music home

[Service]
ExecStart=/usr/bin/node %h/still-music/server/home.mjs
Restart=on-failure

[Install]
WantedBy=default.target
```

```bash
systemctl --user enable --now still-music-home
loginctl enable-linger
```

**Windows:** Task Scheduler, Create Task, trigger At log on, action `node` with `server\home.mjs` as the argument and the `still-music` folder under Start in.

## Update it

```bash
git pull
```

Then start it again. The home never updates itself. Phones connected to it get new versions of the app from the GitHub releases.

## Backup and deleting

- Back up the `data` folder and your music folder. `library.json` has a second copy, `library.json.bak`, beside it.
- Deleting a song in the app moves its file to `.Still Music trash` in the music folder. Empty that by hand.
- A file you remove from the music folder yourself counts as deleted on every device after about ten minutes. Moving or renaming files is fine.
