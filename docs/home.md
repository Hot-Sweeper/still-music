# Set up a home

A home is a small server on a computer that stays on. It keeps your songs, likes and playlists, and every device you connect gets them. You do not need one to use Still Music on a single device.

Only your own devices reach it. The home listens on its own machine only, and [Tailscale](https://tailscale.com) carries it to the rest. Your Tailscale login is the key: there is no password, and other people's logins get nothing.

There are three ways to have one:

- **[The app on your computer](#the-app-on-your-computer).** Two clicks. It is there while the app is open.
- **[A Linux server](#a-linux-server-or-proxmox)**, a virtual machine or a Proxmox container. One command, always on.
- **[By hand](#by-hand)**, on Linux, Windows or macOS.

## The app on your computer

Settings, Your devices, **Use this computer as your home**. Then **Connect your phone** shows a code: scan it with the phone's camera. The page it opens installs Still Music, or connects it if it is there already.

Both need [Tailscale](https://tailscale.com/download), signed in with the same login. The app says so if it is missing. Songs are in sync while Still Music is open on this computer. What a device keeps plays any time.

## A Linux server or Proxmox

Debian or Ubuntu, as a machine, a virtual machine or a container:

```bash
curl -fsSL https://raw.githubusercontent.com/Hot-Sweeper/still-music/main/server/setup.sh | sudo bash
```

Your music is in `/srv/music` then. For another folder or name, end the line with `sudo bash -s -- --music /data/music --name "Basement"`. It installs Node.js and Still Music into `/opt/still-music`, starts the home with the system as a user of its own, installs Tailscale, and shows two codes: one to sign in to Tailscale, then the one your phone scans.

| Later | |
| --- | --- |
| `still-music-home code` | The code for another phone |
| `still-music-home update` | The newest version. If it does not start, the one before comes back |
| `still-music-home status`, `log` | Is it running, and what it says |
| `still-music-home remove` | Take it off. Your music and the library stay |

Run the first command again to choose another folder or name.

### Proxmox

1. Create a container from a Debian template. Unprivileged is fine, and 1 GB of memory and 8 GB of disk are enough.
2. Give it your music folder, in the shell of the Proxmox machine (101 is the container's number):

   ```bash
   pct set 101 -mp0 /tank/music,mp=/srv/music
   ```

3. In the container's console, as root:

   ```bash
   apt update && apt install -y curl
   curl -fsSL https://raw.githubusercontent.com/Hot-Sweeper/still-music/main/server/setup.sh | bash
   ```

The home only reads your songs at first. To let it save songs that come from your phone, it needs to write there too: the setup tells you the exact `chown` for the Proxmox machine. Tailscale works in the container as it is, without extra devices.

Songs you put into the folder yourself show up on every device within ten minutes.

## By hand

### 1. What you need

- A computer that stays on (Linux, Windows or macOS) with [Node.js](https://nodejs.org) 24 and [ffmpeg](https://ffmpeg.org)
- Tailscale on that computer and on every device, all signed in with the same login

### 2. Start it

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

### 3. Put it on your tailnet

```bash
tailscale serve --bg --https=4747 http://127.0.0.1:4747
```

Never use `tailscale funnel` for it: a home is not made to be public, and it refuses requests that come that way.

### 4. Connect your devices

- **Computer:** Settings, Your devices. The app finds the home by itself.
- **Phone:** `node server/tailnet.mjs` shows a code to scan. Or type the home's address in Settings, for example `studio.your-tailnet.ts.net`.

Songs then copy to each device, so everything plays offline too. You can switch that off per device.

`https://studio.your-tailnet.ts.net:4747` opens the player in a browser, and `/app` there has the Android app.

### Keep it running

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

**Windows**, in PowerShell inside the `still-music` folder. It starts when you sign in, without a window, and stays on without the time limit and battery rules tasks usually get:

```powershell
$node = (Get-Command node).Source
$run = New-ScheduledTaskAction -Execute conhost.exe -Argument "--headless `"$node`" server\home.mjs" -WorkingDirectory $PWD
$stay = New-ScheduledTaskSettingsSet -ExecutionTimeLimit 0 -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -RestartCount 3 -RestartInterval (New-TimeSpan -Minutes 1)
Register-ScheduledTask "Still Music home" -Action $run -Settings $stay -Trigger (New-ScheduledTaskTrigger -AtLogOn -User $env:USERNAME)
Start-ScheduledTask "Still Music home"
```

## Update it

The app and the Linux server update with their own command (above). By hand:

```bash
git pull
```

Then start it again. The home never updates itself. Phones connected to it get new versions of the app from the GitHub releases.

## Backup and deleting

- Back up the `data` folder and your music folder. `library.json` has a second copy, `library.json.bak`, beside it.
- Deleting a song in the app moves its file to `.Still Music trash` in the music folder. Empty that by hand.
- A file you remove from the music folder yourself counts as deleted on every device after about ten minutes. Moving or renaming files is fine.
