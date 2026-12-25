# Still plugins

Comments in the code call this page `plugins/SPEC.md`.

One plugin format for every Still app. A plugin adds something the app does not ship with (a place to find music, later a search source in Still or subtitles in Still Player). Apps ship with **no plugins and no built-in plugin sources**: people add the ones they choose, from an address or a file, after seeing what each may do.

A plugin can have two parts, with one manifest:

- a **home part** (a static palette or an ES module run by a Still home, Node), and
- an **Android part** (its own APK, run by Android in its own sandbox).

A plugin may ship either part or both. Still Music on the phone uses the plugin's Android part when one is installed, and the home's plugins when it is connected to a home.

## The manifest: `still-plugin.json`

```json
{
  "id": "org.example.radio",
  "name": "Example Radio",
  "version": "1.2.0",
  "description": { "en": "Finds songs in Example Radio's archive", "de": "Findet Songs im Archiv von Example Radio" },
  "author": "Example",
  "homepage": "https://example.org/still",
  "app": "still-music",
  "kind": "music-source",
  "entry": "plugin.mjs",
  "idPrefix": "exr",
  "capabilities": ["search", "album", "stream", "save"],
  "permissions": {
    "network": ["api.example.org", "*.cdn.example.org"],
    "programs": ["ffmpeg"]
  },
  "settings": [
    { "key": "token", "type": "secret", "title": "Account key", "note": "From your Example account page" },
    { "key": "hq", "type": "switch", "default": true, "title": "Best sound", "note": "Saves lossless when there is any" }
  ]
}
```

| Field | Rule |
| --- | --- |
| `id` | Lower case words joined by dots or hyphens (`org.example.radio`, `my-radio`), 3 to 64 letters. Never changes. |
| `name` | Up to 40 letters. Shown as is. |
| `version` | Semver (`1.2.0`). |
| `description` | One line in everyday words, what you get (up to 140). A string or `{ "en", "de", ... }`. |
| `author`, `homepage` | Who made it; `homepage` optional, https only. |
| `app` | The app it is for: `still-music` now. Reserved: `still` (browser), `still-player`. |
| `kind` | `still-music` accepts `music-source` and `music-extension`. Reserved: `still` `search-source` and `agent-tool`; `still-player` `subtitle-source`. |
| `entry` | Home modules use an `.mjs` file inside the plugin. Omit for a standalone theme. |
| `idPrefix` | Music sources: 2 to 8 lower case letters or digits. Its songs are `<prefix>:<id>` in queues, and the library keeps a saved song's source id under this key. |
| `capabilities` | What it offers (below). |
| `permissions.network` | Hosts it talks to, `host` or `*.domain`. |
| `permissions.programs` | Programs it runs on the home (`ffmpeg`). Home part only. |
| `icon` | Optional local Still icon name. Still Music accepts `note`, `play`, `radio`, `playlist` or `globe`. The app chooses a default when omitted. No remote images or markup. |
| `signIn` | Optional name of a host-supported account adapter. The host checks the source, account field and permissions. A plugin cannot supply a login window or script. |
| `settings` | Its settings (below). The app draws them; plugins never draw their own UI. |
| `account` | Android part only: `true` when it takes the account its home keeps for it through its `settings` method. |

Files: a plugin gets its own data folder and a temp folder the app gives it, nothing else. There is no field for more.

### Settings

Each field: `key`, `type`, `title` (bold, short), `note` (one muted line that says what you get), optional `default`.

| `type` | Shown as |
| --- | --- |
| `text` | A text field. With `"program": "ffmpeg"`: the path of that declared program (empty: on PATH). |
| `secret` | A password field. Kept at home (or on the phone), never sent back to any app: it only says "set". |
| `file` | A path on the home, or a file sent from a device (kept in the plugin's data folder). `"secret": true` hides it like a secret. The plugin may read it. `"account": true` marks the source's account. |
| `switch` | A settings row that is the switch. |
| `choice` | Chips, `choices: [{ value, title }]`. Use unique, nonempty string values. A default must match one of them. |

`homeConfig: "<key>"` takes a value over from the home's own config the first time the plugin is added (for settings that lived there before plugins).

## Saved sounds and colors in Still Music

A `music-source` may also offer `context`, `theme` or both. Use `music-extension` for these capabilities alone, with no `idPrefix`. An extension never appears as a search or playback source. Each device chooses one provider per feature under Settings, Plugins. Both choices start off. Updating a home package changes its fingerprint and requires a fresh choice.

### Saved sounds

Declare `context` and implement `context({limit})` on the home or the matching Android service method. Android uses the existing `app.still.plugin.MUSIC_SOURCE` discovery action for both kinds. The method receives a limit of 200. It can read a saved list from a user selected file or use the plugin's own authorized source. It receives no library, listening history, mood labels or embeddings from Still.

```json
{"sounds":[{"title":"Example","artist":"Example artist","duration":195}]}
```

Include the full track duration in seconds only if known. Omit it for an excerpt. Each title and artist must be a nonblank string up to 160 characters. Extra fields are discarded, repeated pairs count once, and lists over 200 are ignored. The client matches a single library track by normalized title and artist, with five seconds of tolerance for duration. Ambiguous matches and previews are ignored.

The client requests saved sounds only with recommendations and this provider enabled. Home clients use authenticated `POST /api/plugins/:id/context` with `{"sha256":"<installed fingerprint>"}`. The home checks the package again after the call. The method has eight seconds. Clients keep the hints in memory and refresh on use after an hour, retrying failures after five minutes. A match adds 0.6 to a nonnegative vote up to 4, unless the track has skips. Home ranking can receive the adjusted score. This creates no likes, plays or downloads.

### Colors

A standalone home theme can be a ZIP containing just this `still-plugin.json`. It has no module, settings, network hosts or programs. When combined with `context` or an existing source, only the module for those other features runs. The app always reads colors from the manifest.

```json
{
  "id": "example.ink", "name": "Ink", "version": "1.0.0",
  "description": "A violet accent on black", "author": "Example",
  "app": "still-music", "kind": "music-extension", "capabilities": ["theme"],
  "theme": {
    "oled": {
      "canvas": "#000000", "surface": "#111111", "text": "#ffffff",
      "muted": "#aaaaaa", "accent": "#ffccff"
    }
  }
}
```

Supply one or more of `oled`, `dark` and `light`. System follows dark or light. Missing modes keep Still's colors. Each mode requires exactly these five opaque RGB colors. Text, muted text and accent each need 4.5:1 contrast on both backgrounds, with light foregrounds in dark modes and dark foregrounds in light mode. OLED keeps a black canvas. The host owns layout, controls, warning colors and accessibility. No CSS, scripts or external images are loaded from a palette.

## Capabilities of a music source

Calls carry JSON. Song objects: `{ id, title, artist, album?, albumId?, duration?, cover?, explicit? }`.

| Capability | Call | Answer |
| --- | --- | --- |
| `search` | `search({ q, n })` | `[song]` |
| `album` | `album({ id } or { title, artist })` | `{ id, title, artist, cover, year, type, tracks: [song], versions? }` or null |
| `artist` | `artist({ id } or { name })` | `{ id, name, image, about, top: [song], albums, singles, similar }` or null |
| `faces` | `faces({ names })` | `[{ id, name, image } or null]`, in order |
| `stream` | `stream({ id })`, `warm({ ids })` | `{ file, size, type, done }`: a file in its temp folder that may still be growing; event `stream { id, done, failed, size }` when it is |
| `save` | `save({ song, low })` | `{ file, cover?, title, artist, album, format, quality }`: a tagged file in its temp folder. The app moves it into the library. Progress: `progress(phase, p)` with `finding`, `downloading`, `saving` |
| `match` | `match({ want: { title, artist, seconds, album, isrc } })` | `{ song, fit }` or `{ skip }`. Without it the app matches with its own rules (same title, version, artists, length) over `search`, `album` and `artist` |
| `lyrics` | `lyrics({ id })` | text (also written into saved files) |
| `covers` | (saved files carry the release's cover) | |

Errors: throw with a plain message, plus `code` when it means something: `rate-limited` (the import queue waits 20 minutes, then 40, 80, up to 3 hours, no song loses a try), `needs-account` (skipped and listed with the message), `not-found`.

Search asks the sources in the order the person set (Settings, Plugins) and shows the first that answers, under its name. With no source the app shows the library alone and missing songs stay in Wanted with places to buy them.

## Home runtime (Node)

The home part is a folder: `still-plugin.json`, the entry module and its own files. No npm install: everything it needs is in the folder.

```js
export default async function setup(still) {
  // still.fetch, still.run(program, args, { low, timeout, onLine }), still.spawn(program, args, { low }),
  // still.paths.data, still.paths.temp, still.settings, still.log(...), still.emit(name, data)
  return { async search({ q, n }) { ... }, async save({ song, low }, { progress, signal }) { ... } };
}
```

Each plugin that is on runs in **its own Node process** started with Node's permission model and talks to the home over IPC (JSON messages with ids, timeouts and cancellation). A plugin that crashes is started again after 1, 2, 5, 10, 30, then 60 s; it never takes the home down.

What is **enforced** (Node 24):

- Files: it reads only its own folder, its data and temp folders and files picked in its settings (`--allow-fs-read`), and writes only its data and temp folders (`--allow-fs-write`).
- Programs: without declared programs it cannot start any (`--allow-child-process` is not given). No workers, no native addons, no WASI, no inspector.
- Files a plugin hands back (a stream, a saved song, a cover) are taken only from its own folders.
- Its files: the home pins the sha256 of what was added and checks it at every start. Changed files: it does not start.

What is **declared, checked only inside the plugin's process**:

- Network hosts. Node 24 has no network permission. The `fetch` the plugin gets (and the global one) reaches only the declared hosts, redirects included; raw sockets (`net`, `tls`, `http`, `https`, `http2`, `dgram`, `dns`) and `WebSocket` are refused. This stops mistakes and honest plugins, not a determined attacker in the same process.
- Programs it starts are ordinary processes with the home user's rights. They are not held to the plugin's folders or hosts. The app says so, in one clear line, before such a plugin is added.

## Android runtime

The Android part is **its own APK**: the person installs it themselves, and Android runs it in its own app sandbox with its own permissions. Still Music never loads plugin code into its own process. Built in Still Music for Android (`android/.../plugins/`, `Sources.kt`, `PreviewSource.kt`, `OwnSongs.kt`); a fake plugin for tests is in `android/tools/fake-plugin/`.

- **Finding it.** The APK declares an exported service with an intent filter, action `app.still.plugin.MUSIC_SOURCE` (later `app.still.plugin.<KIND>`), and meta-data `app.still.plugin.manifest` naming `still-plugin.json` in its assets (or a raw resource). The same manifest; `entry`, `programs` and `settings` are ignored on Android for now. The app finds plugins with `PackageManager.queryIntentServices` (plus a `<queries>` entry for the action) and reads the manifest from the APK without starting anything of it.
- **Permissions.** Android's own: `INTERNET` (and `ACCESS_NETWORK_STATE`) only when the manifest declares network hosts; no storage permission (it uses its own app folders). Permissions the package defines for itself (AndroidX adds one) are fine. The app compares the APK's requested Android permissions with the manifest and refuses one that asks for more than it says. Android cannot hold an app to single hosts; the sheet says so.
- **Talking.** The app binds the service (only after Add) and speaks a versioned contract, AIDL package `app.still.plugin`:

  ```aidl
  interface IStillPlugin {
    String hello();   // {"contract":1,"manifest":{...still-plugin.json...}}
    oneway void call(String id, String method, String json, IStillPluginCallback cb);
    oneway void cancel(String id);
  }
  interface IStillPluginCallback {
    oneway void progress(String id, String json);
    oneway void result(String id, String json);
    oneway void error(String id, String message);
  }
  ```

  Methods and JSON are the home runtime's (`search`, `album`, `artist`, `faces`, `stream`, `warm`, `save`, `lyrics`), with the same timeouts, plus `settings` (`{ "cookies": text or null }`, 30 s) for a plugin that says `"account": true`. Errors are plain text; a code goes first with a colon (`rate-limited: ...`, `needs-account: ...`, `not-found: ...`; `{ "message", "code" }` is read too). Unknown contract versions are refused politely ("Update this plugin"). A plugin whose process dies fails its open calls at once and is bound again on the next call, after 1, 2, 5, 10, 30, then 60 s. The binding is let go after three quiet minutes. Callbacks are taken only from the plugin's own uid.
- **Files.** `stream` and `save` answer with a `content://` URI from the plugin's own ContentProvider, read only, granted to the calling package per call with `FLAG_GRANT_READ_URI_PERMISSION`. The app takes only URIs whose provider belongs to the plugin's package. `stream` answers `{ uri, size, type, done }` as soon as the file can be read and then sends events `{ size, done }` (or `{ failed, message }`) on the same call id, also after the answer; an answer with `done: false` may be asked again for the state. The app reads the file while it grows (best a seekable descriptor of the full size whose reads wait for their bytes, or the growing file itself) and plays it at once. `save` answers `{ uri, cover?, title, artist, album, format, quality, lyrics? }` with events `{ phase, p }`; the app copies song and cover into its own library at once.
- **Trust.** Before first use the app shows the plugin's name, author, version, what it may do in plain words and **its signing certificate's SHA-256 fingerprint**, with Add and Cancel. It pins that fingerprint, the hosts and the Android permissions; an APK signed by anyone else (an update or a reinstall), or one that may do more, is not used until the person looks again and agrees (checked again at every binding). Nothing is ever trusted by itself: no plugin is used just because it is installed. Remove forgets the pin at once, with Undo.
- **Which runs.** Settings, Where music comes from: **Home** (only the home's plugins, through `/api/web/*`), **Home, then this phone** (the home when it is linked and answers, else this phone's plugins in their order; a home that was just unreachable is skipped for 30 s, and with a phone plugin to fall back to the home gets 3 s to connect), **Only this phone** (the home is never asked for search, previews or keeping; the library still syncs). Search, albums, artists, pictures, lyrics, previews, keeping and Wanted all go this way. A song kept with a phone plugin goes into the phone's own library with its tags and cover, plays and syncs like any other and is sent home (`PUT /api/songs/:id` with its source id under the source's prefix) when there is one. Settings, Plugins lists both, "On this phone" and "At home".

## Getting plugins

- **A git address** (home part): `https://`, `ssh://`, `git@host:path`, `file://` or a folder on the home. The home runs `git clone --depth 1`; updates compare the remote's HEAD.
- **An https link to a `.stillplugin`**: a zip of the plugin folder (one top folder inside is fine).
- **A dropped `.stillplugin` file**, from any device.
- **An APK** (Android part), installed by the person like any app.

Before anything is added the app shows a sheet: name, author, version, what it may do in plain words ("Reaches music.example.org", "Runs ffmpeg on your home", "Keeps files in its own folder"), its fingerprint (sha256 of the files, or the APK's signing certificate) and where it came from. Add or Cancel.

**Integrity and updates.** The fingerprint of what was added is pinned. Updates are offered, never applied silently. An update that asks for more (a new host, program or kind of file) shows only what is new before it is applied. Share exports the installed plugin as a `.stillplugin` (code only, never settings or secrets). Remove takes effect at once, with Undo for ten minutes.

The fingerprint of a home plugin: sha256 over every file's path and its own sha256 (`<path>\0<sha256>\n`, paths sorted), so a git clone, a `.stillplugin` and a dropped copy of the same folder have the same fingerprint.

## The home's plugin API (Still Music)

Owner only, the same Tailscale login and device token as every other call: `GET /api/plugins`, `POST /api/plugins/preview` (`{ url }` or a `.stillplugin` body: manifest, permissions, fingerprint, without adding), `POST /api/plugins/install` (`{ token }`), `PUT /api/plugins/:id` (`{ enabled }`), `PUT /api/plugins/order`, `GET|PUT /api/plugins/:id/settings`, `PUT /api/plugins/:id/files/:key`, `GET /api/plugins/:id/account`, `POST /api/plugins/:id/check`, `POST /api/plugins/:id/update`, `DELETE /api/plugins/:id`, `POST /api/plugins/:id/restore`, `GET /api/plugins/:id/export`, `GET /api/plugins/:id/log`.

Code: `still-music/server/plugins.mjs` (host), `plugin-runner.mjs` (inside each plugin process), `sources.mjs` (music sources), `zip.mjs`, tests in `server/test/`. UI: `app/plugins.js`, shared parts in `ui/` (`.st-perms`, `.st-plugin-actions`, `.st-review`).
