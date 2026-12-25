# Shuffle that remembers, and goosebumps

Shuffle knows what you heard lately, so it does not repeat itself. And for the moment it finds the perfect next song there is a button: Goosebumps (a switch in Settings, on the computer and the phone).

The logic lives in `app/shuffle.js` (desktop and home share it; tests in `server/test/shuffle-memory.test.mjs`). Android ports it to Kotlin with the same rules and numbers, so a list shuffled on the phone continues the round the computer started.

## Memory

Three maps, kept on every device and merged at home:

- `played`: song id to the last time it played on any device (ms). A song counts as played once it has been heard for 3 seconds, so a skip counts too: it had its turn.
- `rounds`: list key to when that list's current round began. Keys are the queue context keys: `playlist:<id>`, `album:<album key>`, `artist:<name>`, `liked`, `all`.
- `hits`: moment key `<from>><to>` (from may be empty: `>songid`) to `{ on, at }`. The latest `at` wins, like likes.

Before the memory existed a device may know its own last plays (desktop: `stats[id][2]`); those count too, so shuffle is smart from the first day.

## Shuffle order (`smartShuffle`)

- A song is **fresh** when it has not played since the list's round began and not in the last 12 hours.
- Fresh songs come first, shuffled, one artist spread apart (`spreadArtists`).
- Then the songs heard before, longest ago first, shuffled within groups of a quarter of them (at least 3) so the end is not the same every time. Songs heard in the last 12 hours come very last, the latest last of all.
- When no song is fresh, a new round begins now (`rounds[key] = now`) and every song not heard in the last 12 hours is fresh again.
- A song chosen to start (shuffle on, a row tapped) plays first; the shuffle button lets the round choose.
- Settings, Playback, **Shuffle remembers** (on by default) turns all this off: plain shuffle.

## Goosebumps

- Settings, Playback, **Goosebumps button** (off by default): "A star beside the gem for when the next song hits just right. Shuffle and autoplay play that pair together again". German: **Gänsehaut-Taste**, "Ein Stern neben dem Juwel, wenn der nächste Song genau passt. Zufall und Autoplay spielen das Paar wieder zusammen".
- The star (`star`, `star-filled` from the shared icons) sits next to the gem in the bar and in the full player. Pressing it keeps the moment: the song that played just before and the one playing now. Pressed again, the moment is taken back. Toast: `Goosebumps saved. "<now>" will follow "<before>" again` with Undo. It also counts as a save for what you like.
- **Shuffle**: after ordering, each moment's second song moves right after its first, when it comes later in the order and has not played in the last 12 hours (`keepPairs`).
- **Autoplay, radio, Freeplay**: when a song starts and the next place is one Still picked (not your own list, nothing you added waiting), a moment's second song that is in the library and has not played in the last 12 hours is put next (`hitAfter`).

## Home

`POST /api/changes` takes `played`, `rounds` and `hits` beside likes; home keeps the latest of each. A new or changed moment bumps the library revision (other devices hear it at once); played times only ride along, and the home writes them down within a minute (or before it goes), not after every song. `GET /api/library` returns `played` (the last 60 days), `rounds` and `hits` in full. Devices send only what home has not had yet and merge what comes back the same way.
