# One listening profile per home

The home serves one owner. A device is a contributor to that person’s profile. The listening timeline, session transitions, playlist names and IDs, preview history and play times stay on the device that recorded them. Like state already syncs as part of the library.

## Desktop integration

Add **Your profile** under **Learn what I like** in Recommendations. Use the same groups as Android. Rank artists by the sum of positive combined weights, and moods and sounds by the same sum for each of the two words returned by `vibesOf` per song. Show the top four of each, never a guess about how the person feels. Use ordinary plays and early skips and count saves in the bounded history. Show contributing device names and the time of the last successful profile exchange. Keep basic counts locally even when learning is off.

When paired and enabled, show **Where Still learns** with **At home only** and **At home and on this computer**. In the first mode, skip local model loading and downloads, consume synced vectors and use the existing home ranker. In the second, enable local inference and rank locally. Surface the measured local model bytes and offer to free them with Undo only for files owned exclusively by the app. A computer without a home learns locally.

## Exchange

Use the paired bearer token and the same base as library sync. POST JSON to `/api/profile` after library sync, when opening the profile and 2.5 seconds after local changes. Serialize requests. Offline or older home replies leave the previous snapshot and its timestamp intact. Keep this cache scoped to the paired home. Discard in-flight responses on disable or disconnect.

```json
{"device":"desktop-42","name":"Studio","seq":1830000000000,"learn":true,"words":true,"rows":[["song-id",12,2,1,0.3,true]]}
```

Use the stable Connect installation ID and display name. Persist a monotonically increasing safe integer sequence per installation. Each upload replaces its full contribution. A retry or stale sequence cannot add plays or reverse withdrawal. On disable clear local profile data and retry a higher sequence with `learn:false` and empty rows until acknowledged. Keep ordinary counts. Request `words` only when the matching local word vectors are missing.

Each row holds song ID, local plays, local skips, recent save count, local weight minus `vote(plays, 0, liked)`, and a boolean for a deliberate signal or meaningful skip. Use the existing local model and plugin adjustment from `app/for-you.js` before subtracting the base. Exclude previews and archived songs. Omit empty rows and never upload peer data.

```json
{"seq":1830000000000,"devices":[{"name":"Phone","here":false}],"others":[["song-id",3,1,0,0.2,true]],"listening":"ready"}
```

The response contains the accepted sequence and the sum of **other** contributors only. Add plays, skips, saves and weight differences to the live local rows. Combine the flags with OR. Clamp `vote(totalPlays, 0, liked) + totalDifference` to ±4. A song is fresh when unliked, unflagged and zero weight. Use those rows for ranking and discovery. Keep the final session adjustment local. After 90 days without a refresh, the home drops temporary hints from the merge. The optional `words` field has the prompt signature and packed CLAP and Gemma arrays used by the app.

## Home requirements

The home reuses the desktop decode and embedding workers. Install the desktop runtime dependencies beside the workers, put ffmpeg on PATH and point `STILL_MUSIC_MODELS` at the folder with the listening files (without it the home looks in the same places as the desktop app). Remote model loading is disabled for this worker. Sync requests trigger background analysis. Missing dependencies leave existing vectors and ranking available. The response reports `waiting`, `listening`, `ready` or `unavailable`. No client should treat the library sync timestamp as a successful profile exchange.

## Suggestions

The home looks for new songs before a device asks (`server/suggestions.mjs`). It sums every device's contribution as each device does, asks the enabled sources like `app/discovery.js` and keeps the result in `suggestions.json`.

- `GET /api/suggestions?device=ID&name=NAME&finds=1` says that this device has **Discover new music** on, and returns `{ v, at, finder, finders, looking, releases, suggestions }`. `finds=1`: this device could look itself. `looking`: ask again in half a minute, or wait for the live line.
- `POST /api/suggestions { device, finder }` chooses who looks: `home` or the ID of a computer that said `finds=1`.
- `POST /api/suggestions { device, found: { releases, suggestions } }` is the chosen computer's result. Any other device gets a 409.
- `DELETE /api/suggestions?device=ID` when the setting is turned off or the device leaves. With no device left, the home stops looking and forgets what it found.

The home looks every four hours, tries again after half an hour when no source answered, and takes over when a chosen computer has sent nothing for a day. Nothing runs when no device has asked for 30 days. The live line says `suggestions` when there is something new. `POST /api/discover` answers with the prepared songs while they are recent, so older apps profit too.

## One profile you can see (December 2026)

Every device paired with the same home already adds to one profile. These rules make that visible and cover the signals that used to stay on one device.

**Profile code.** On the first exchange the home creates a profile id once (`@profile` in `profile.json`: 8 random characters in Crockford base 32). Every answer carries `profile: "K7QX-2MPD"`. Under **Learn what I like**, each device shows **Profile K7QX-2MPD** with "One profile with Pixel 9. Every device showing this code learns and recommends as one." The same code on every screen proves they share one profile. **Devices** lists every installation that ever joined, with when it last exchanged and whether it learns now (`devices: [{ name, here, at, learns }]`). A device with learning off still appears, marked "not learning".

**Artist rows.** Each upload may carry `artists: [[artist, interest, lessAt]]`. `artist` is lower case and holds one name. `interest` is this device's looks at that artist's page: 0.5 a look, at most one look per ten minutes, halved every 14 days, at most 3. `lessAt` is the latest "Less like this" on one of the artist's songs within 30 days, or 0. The home returns the other devices' artist rows summed: interest only from devices heard within 90 days, `lessAt` as the maximum. A "less" for an artist therefore holds on every device for 30 days.

**Live.** When an upload changes what a device contributes (rows or artists), the home sends a `profile` event on the live line to every other device. Those devices exchange at once instead of waiting for their next library sync. Only new learning counts: a different song set, a change in counts, flags or `lessAt`, or a learned `extra` or artist interest that moved by .05 or more. The fading of extras and looks with no new activity sends no event, so two devices cannot wake each other forever.

**Ranking (`app/recommend.js`, shared by the desktop, the home and the mix worker).** A song's artist string is split into names on `,` `;` `&` `feat.` `ft.`, and each name gets the song's vote. The lean for a candidate is `artistLean(sum) = .12 * tanh(sum / 4)`, where `sum` is that name's votes plus its shared interest. A song with several names uses the name with the strongest lean. One liked song nudges (about .055); a body of liked and played songs gives a clear lean (up to .12). Before this the lean was `.06 * tanh(sum)`, which was already saturated by one liked song, so more songs by an artist added nothing. `/api/recommend` takes `artists: [[artist, interest]]` beside `signals`, and the local ranker receives the same values.

**Android** must match: send and parse `artists` and `profile`, show the code and the devices, record a look when the artist page opens, exchange on the live `profile` event, and port `artistNames` and `artistLean` to `listen/Preference.kt`, so local ranking on the phone gives the same scores as the home.
