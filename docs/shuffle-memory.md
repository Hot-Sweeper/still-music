# Shuffle that remembers, and goosebumps

Shuffle knows what you heard lately, so it does not repeat itself. And for the moment it finds the perfect next song there is a button: Goosebumps (a switch in Settings, on the computer and the phone).

The logic lives in `app/shuffle.js` (desktop and home share it; tests in `server/test/shuffle-memory.test.mjs`). Android ports it to Kotlin with the same rules and numbers, so a list shuffled on the phone continues the round the computer started.

## Memory

Three maps, kept on every device and merged at home:

- `played`: song id to the last time it played on any device (ms). A song counts as played once it has been heard for 3 seconds, so a skip counts too: it had its turn.
- `rounds`: list key to when that list's current round began. Keys are the queue context keys: `playlist:<id>`, `album:<album key>`, `artist:<name>`, `liked`, `all`.
- `hits`: moment key `<from>><to>` (from may be empty: `>songid`) to `{ on, at, path? }`. The latest `at` wins, like likes. `path` is the way to the moment: up to eight songs that ran before it, oldest first, each `h:<id>` (heard), `p:<id>` (you chose it) or `s:<id>` (skipped).

Before the memory existed a device may know its own last plays (desktop: `stats[id][2]`); those count too, so shuffle is smart from the first day.

## Shuffle order (`smartShuffle`)

- A song is **fresh** when it has not played since the list's round began and not in the last 12 hours.
- Fresh songs come first, shuffled, one artist spread apart (`spreadArtists`).
- Then the songs heard before, longest ago first, shuffled within groups of a quarter of them (at least 3) so the end is not the same every time. Songs heard in the last 12 hours come very last, the latest last of all.
- When no song is fresh, a new round begins now (`rounds[key] = now`) and every song not heard in the last 12 hours is fresh again.
- A song chosen to start (shuffle on, a row tapped) plays first; the shuffle button lets the round choose.
- Settings, Playback, **Shuffle remembers** (on by default) turns all this off: plain shuffle.

## Goosebumps

- Settings, Playback, **Goosebumps button** (on by default): "A star beside the gem for when the next song hits just right. Still plays the two together again and learns what led up to it.". German: **Gänsehaut-Taste**, "Ein Stern neben dem Juwel, wenn der nächste Song genau passt. Still spielt das Paar wieder zusammen und lernt, was dazu geführt hat.".
- The star (`star`, `star-filled` from the shared icons) sits next to the gem in the bar and in the full player, also while another device plays: then the pair is the one in that device's queue. It is pale for a song only listened to on the computer, and the phone shows Add to library instead. Pressing it keeps the moment: the song that played just before and the one playing now. Pressed again, the moment is taken back. Toast: `Goosebumps saved. "<now>" will follow "<before>" again` with Undo. It also counts as a save for what you like.
- **Shuffle**: after ordering, each moment's second song moves right after its first, when it comes later in the order and has not played in the last 12 hours (`keepPairs`).
- **Autoplay, radio, Freeplay**: when a song starts and the next place is one Still picked (not your own list, nothing you added waiting), a moment's second song that is in the library and has not played in the last 12 hours is put next (`hitAfter`).

### What a moment teaches

A moment is more than two songs. `app/goosebumps.js` (phone: `listen/Goosebumps.kt`, checked against it in `MoodParityTest`) keeps how the session came to it and looks for the same situation again:

- **Where a session stands** (`arcOf`): its last six songs that ran, the newest counting most: their sound, their energy, whether the energy was rising or falling, and how many songs in a row had been like that. Skipped songs do not count.
- **How alike two situations are** (`alike`, 0 to 1): energy first, then sound, direction and length. Three calm songs stand like three other calm songs, whatever they are called.
- **What the song did there** (`learned`): how far its energy stepped and how far it turned from the sound before. A song that does the same here, and sounds like the one that hit, gains up to .2 in every radio walk. Several moments that agree add up.
- **A leap**: when the session stands very much like a moment (.6 or more), two in five of the places where a probe is allowed (`docs/mood.md`, rule 6) go to the song that best does what that one did, even when it leaves the mood: the loud song after three calm ones. Skipped, it counts as a skipped probe.

A moment kept before December 2026 has no path. The device takes what its own listening log says ran before it, else only the first song of the pair. A home that does not know `path` yet drops it, the device keeps its own.

## Home

`POST /api/changes` takes `played`, `rounds` and `hits` beside likes; home keeps the latest of each. A new or changed moment bumps the library revision (other devices hear it at once); played times only ride along, and the home writes them down within a minute (or before it goes), not after every song. `GET /api/library` returns `played` (the last 60 days), `rounds` and `hits` in full. Devices send only what home has not had yet and merge what comes back the same way.
