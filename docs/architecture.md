# How it fits together

```
 Android app ──┐                        a computer that stays on
 Computer ─────┼── Tailscale only ──▶   home (server/home.mjs)  ──▶  your music folder
 Browser ──────┘                        library, likes, playlists, plugins
```

Every device works alone and offline. The home is the place they meet.

**The interface (`app/`)** is plain JavaScript modules without a build step. The desktop app loads it from disk, the home serves the same files to browsers. `app.js` holds the pages, the player and syncing; the parts with rules of their own sit beside it, each with tests: `blend.js` (crossfades), `chain.js` (loudness, equalizer), `sound.js` (similar songs, radio, mixes), `mood.js` and `signals.js` (what fits next), `match.js` and `importers.js` (playlists), `soundart.js` and `art/` (drawn covers).

**The desktop app (`desktop/`)** is a sandboxed Electron window. The page reaches files only through `preload.js`, and only songs or files you picked. Listening runs in its own process (`embed-worker.mjs`) with ONNX models: EmbeddingGemma for sound and words, CLAP for detail. `listening-files.js` is the only code that downloads them, after you said yes.

**The Android app (`android/app/`)** is native Kotlin and Compose. It ports the same rules line by line, and tests compare both with shared fixtures (`*ParityTest`, written by `android/tools/*.mjs`). Playback is Media3. It stores the device token with a key from Android's Keystore.

**The home (`server/`)** is Node without dependencies. It scans the music folder, keeps `library.json`, streams with ranges, and carries Still Connect (`connect.mjs`). Requests need the owner's Tailscale login and a token each device gets when it connects. Its files are written whole or not at all, with a copy beside each.

**Plugins** run apart: on the home each in its own Node process with limited rights, on Android as an app of its own. See [plugins.md](plugins.md). `app/account-service.js` and its two halves are an empty place for a sign-in that a source may need; nothing uses it here.

**Looks and packs** change colours, fonts, layout, icons and gestures within `contracts/`.

## What leaves your device

- To your home, if you have one: songs, likes, playlists, what a song sounds like, and per song counts for recommendations. Not your listening timeline.
- To GitHub: a look for a new version. You can switch it off in Settings, Updates.
- To Hugging Face: the download of the listening models, once, after you said yes.
- To Spotify or Apple: only when you paste one of their links to import a playlist.
- To plugins you add: what you search for, and artist names while discovery is on.

## Notes in the code

Comments mention `DESIGN.md`, `NOTES.md` and `still-ecosystem`. Those are working notes and the shared kit's repository, which are not public. What you need to know is meant to be here. If something is missing, open an issue.
