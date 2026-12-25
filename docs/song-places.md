# Where each song is (December 2026)

Each device tells the home which songs it keeps. The home stores that list with the device's record, so any device can show "Where it is" for a song: the home, this device, and every other device that keeps it, with when that device was last seen.

The desktop sends and reads this from 0.9.26 (`app/song-places.js`, `syncHome` in `app/app.js`). The home side is `server/places.mjs` and its routes in `server/home.mjs`; tests are in `server/test/places.test.mjs`. This page is what the phone (and any later app) has to do.

## When a device may send

`GET /api/library` answers `places: 1` (or higher) when the home knows places. Only then send `keeps`. An older home has no `places` field: send nothing, and don't show other devices in "Where it is". An older home ignores an unknown `keeps` field, so a stray one does no harm.

## What a device sends

The list rides on `POST /api/changes`, the call a sync makes anyway. No extra call, no new timer, no polling.

- Send only when the list changed since the home last confirmed it. With nothing changed and nothing else to send, skip `/api/changes` as before.
- The ids are the home's song ids (`lib.tracks` keys) of songs the device keeps as files: downloaded, mirrored or kept from a stream. Leave out songs the home does not have, previews and songs only cached for a while.
- `kind` is one of `computer`, `phone`, `tablet`, `watch`. The home picks the icon from it.

The first time, and whenever the device has no confirmed list for this home, send the whole list:

```json
{ "keeps": { "all": ["id1", "id2", "..."], "kind": "phone" } }
```

After that, send what came and went, plus `n`, the count the home confirmed last time:

```json
{ "keeps": { "n": 812, "add": ["id9"], "drop": ["id4"], "kind": "phone" } }
```

When the changes are as many as the list itself, send `all` again instead. Both go next to the usual fields (`liked`, `plays`, ...) in the same body; `keeps` alone is fine too.

## What the home answers

The answer to `/api/changes` gets a `keeps` field:

- `{ "n": 813 }`: stored. If `n` equals the length of the device's list, remember that list as confirmed for this home (the desktop keeps it as `keeps-told` with the home's address).
- `{ "again": true }`: the home could not apply the change set (it lost the list, or the count differs). Forget the confirmed list, so the next sync sends `all`.
- No `keeps` field: an old home. Change nothing.

`keeps` never bumps the library's `rev`: other devices don't pull the library again because of it.

## Reading "Where it is"

`GET /api/places?ids=a,b,c` (up to 500 ids, only ids the home has) answers:

```json
{
  "v": 1,
  "name": "ARES",
  "devices": [
    { "name": "Pixel 9", "kind": "phone", "me": true, "seen": 1766570000000, "told": 1766569000000, "keeps": ["a"] },
    { "name": "Laptop", "kind": "computer", "me": false, "seen": 1765530000000, "told": 1765529000000, "keeps": ["a", "c"] }
  ]
}
```

- Every device that ever sent `keeps` is listed, newest `seen` first. Devices on older apps are not listed (the home does not know what they keep).
- `me` marks the asking device. Show yourself from your own files, not from this.
- `seen` is when the home last heard from the device (kept in memory at once, written to disk at most once an hour), `told` when it last sent its list. Both are milliseconds since 1970.
- Show a device as stale when `seen` is over a day old: "Last seen 12 days ago" (`keep.seen` with `Intl.RelativeTimeFormat`).
- A device that keeps none of the asked songs comes with `keeps: []`; leave it out of the list for that song.
- The home is always a place: it keeps every song (`keep.yourHome`, "Your home").

## Forgetting

Disconnecting a device (`DELETE /api/pair`) removes its record and with it its list. On the device, leaving a home clears the confirmed list, so a new pairing starts with `all`.

## Words

Use the desktop's words from `strings/*.json`, `keep.*`: "Where it is" / "Wo er liegt", "Streams from {h}" / "Streamt von {h}", "On this computer" (`keep.onHere`; the phone says "On this phone"), "Last seen {when}" / "Zuletzt gesehen {when}", "Update {h} to see your other devices" for an old home.
