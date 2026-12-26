<h1 align="center">Still Music</h1>

<p align="center"><strong>Your own music, on your own devices.</strong></p>

<p align="center">
  <a href="https://github.com/Hot-Sweeper/still-music/releases/latest"><strong>Download</strong></a> &nbsp; · &nbsp;
  <a href="docs/home.md">Set up a home</a> &nbsp; · &nbsp;
  <a href="docs/README.md">Docs</a> &nbsp; · &nbsp;
  <a href="https://github.com/Hot-Sweeper/still-music/issues">Report a bug</a>
</p>

<p align="center"><img src=".github/assets/computer.jpg" width="820" alt="Still Music on the computer: the library on the left, Home in the middle, the playing song on the right"></p>

Still Music plays the music files you own, on the computer and on Android. It looks calm, works offline, and learns what you like without telling anybody. No account, no telemetry, no cloud.

Both apps work on their own. If you want the same library everywhere, run a small **home** on a computer that stays on: it keeps your songs, likes and playlists in sync over [Tailscale](https://tailscale.com), and nothing of it is public.

> Early software (0.9). One person built it for daily use, so expect rough edges and tell me about them.

## Download

From the [newest release](https://github.com/Hot-Sweeper/still-music/releases/latest):

| System | File | Good to know |
| --- | --- | --- |
| Android 12 and newer (arm64) | `still-music.apk` | Allow installs from your browser when Android asks. Works without Google services. |
| Windows 10 and 11 | `still-music-…-win-x64.exe` | It is not code signed, so SmartScreen warns: More info, then Run anyway. |
| Linux | `still-music-…-linux-x86_64.AppImage` | Make it executable (`chmod +x`), then open it. |

Both apps look for new releases on GitHub and can install them by themselves. The switch is in Settings, Updates.

Install [ffmpeg](https://ffmpeg.org) on the computer too, so that it is on `PATH`: the app uses it to listen to your songs.

## What it does

- **Your files, untouched.** FLAC, ALAC, MP3, Opus, AAC, WAV and more. Drop them on the window or share them to the phone.
- **Listens to your songs, on your device.** Similar songs, song radio, mixes and search by description ("calm piano at night"). It needs two models (about 600 MB) and asks before it downloads them.
- **Learns what fits right now.** Every skip changes what comes next. Your listening history stays on the device that recorded it.
- **Smooth sound.** Crossfades on the beat, even loudness, an equalizer, speed and reverb per song.
- **Still Connect.** Start a song on the computer and move it to the phone, or the other way round, without a gap (needs a home).
- **Covers for songs without one,** drawn from how the song sounds.
- **Looks.** OLED black, dark and light, seven looks to pick from, or mix your own.
- **Easy to switch from Spotify.** Paste your profile link, see all your playlists with their covers and pick the ones you want, no sign-in. Copied Liked songs, Apple Music links and library files work too. Songs you do not own yet land in Missing songs, with places to buy them.
- **Plugins.** Still Music ships with no music sources. You can [write or add your own](docs/plugins.md).
- English and German.

<p align="center">
  <img src=".github/assets/phone.jpg" width="400" alt="Still Music on Android: Home and recent searches">
  <img src=".github/assets/looks.jpg" width="400" alt="The looks to pick from in Settings, Packs">
</p>

## Run it from source

You need [Node.js](https://nodejs.org) 24, git and ffmpeg.

```bash
git clone https://github.com/Hot-Sweeper/still-music.git
cd still-music
npm --prefix desktop ci
npm --prefix desktop start
```

The Android app, tests and packing are in [docs/building.md](docs/building.md).

## Where things are

| Folder | What |
| --- | --- |
| `app/` | The interface of the desktop app, plain JavaScript without a build step. The home serves it to browsers too. |
| `desktop/` | The Electron window around it: files, folders, listening, updates |
| `android/` | The Android app, Kotlin and Jetpack Compose |
| `server/` | The home, Node without dependencies |
| `strings/` | Every word people read, English and German, for both apps |
| `contracts/` | What a look or pack may change |
| `docs/` | How things work, [start here](docs/README.md) |

## Help out

Bug reports, translations and fixes are welcome: [CONTRIBUTING.md](CONTRIBUTING.md). Found a security problem? [SECURITY.md](SECURITY.md).

## License

[Mozilla Public License 2.0](LICENSE): use it, change it, share it. If you share a changed version, share the changed files too. Fonts, icons and libraries have their own licenses: [THIRD-PARTY.md](THIRD-PARTY.md).

Still Music is not connected to Spotify, Apple, Tailscale or any other company named here.
