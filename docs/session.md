# The player in other Still apps

Still Control's music card and Still Launcher show and work Still Music's player through its media session. This page is the contract, version 1. A name here keeps its meaning. New ones raise `app.still.music.CONTRACT`, and a reader ignores what it does not know. Code: `SessionCard.kt` (extras, commands, `StillApps`, `CoverProvider`), tests: `SessionCardTest.kt`.

## Connect

`PlaybackService` is a Media3 `MediaSessionService` (1.11.1). A `MediaController` gets play, pause, seek, next, previous, shuffle, repeat, the queue and its real order while this phone plays.

While **another device plays** (Still Connect) the session holds only that one song. Play, pause, seek, next, previous and the volume go to that device. Shuffle, repeat and the songs either side are then only in the extras and commands below, so read those in both cases.

Loading: `STATE_BUFFERING` with `playWhenReady` is the whole truth here. The app shows the same.

## Session extras

Told again whenever one of them changes. A change of the player light or of a cover may take up to 5 seconds.

| Key (`app.still.music.` before it) | Type | Meaning |
|---|---|---|
| `CONTRACT` | Int | 1 |
| `SONG` | String | id of the song playing, absent when it is not known |
| `LIKE` | Int | the gem: 1 not liked, 2 liked, absent without a song |
| `GOOSEBUMPS` | Int | the star: 0 not there (switched off, or a song only listened to), 1 there, 2 kept |
| `SHUFFLE` | Int | 1 off, 2 on |
| `REPEAT` | Int | 1 off, 2 all, 3 one (another device: only 1 and 2) |
| `DEVICE` | String | name of the other device that plays, absent when this phone does |
| `LIGHT` | String | Settings, Cover light, Player: `off`, `glow` or `deep` |
| `ARTWORK` | String | address of the large cover |
| `OPEN` | Int | 1 while Now Playing is fully open on the screen, its cover drawn, otherwise 0 |
| `NEXT`, `PREVIOUS` | String | id of the song Next brings and of the one before, absent when there is none |

Three bundles without a prefix, `next`, `afterNext` and `previous`: `id`, `title`, `artist` (String), `duration` (Long, ms), `liked` (Int, as `LIKE`), `artwork` (String, address) and `cover` (ByteArray, JPEG of 256 px, may follow a moment later).

`NEXT` follows the skip path (`mood.md`, rule 5): early in a song it can be another one than the queue's next, and it changes back while the song plays.

Every app with access to media sessions can read the extras, like the title. There is never an address of the home or its token in them.

## Commands

`SessionCommand(name, Bundle.EMPTY)`, arguments in `args`. Answers: `RESULT_SUCCESS`, `RESULT_ERROR_INVALID_STATE` (nothing plays, no star here, or another song plays by now), `RESULT_ERROR_BAD_VALUE` (no such song), `RESULT_ERROR_NOT_SUPPORTED`.

| Command (`app.still.music.` before it) | Does |
|---|---|
| `LIKE` | the gem, for the song playing or for `id` |
| `GOOSEBUMPS` | the star, for the moment playing now |
| `SHUFFLE` | shuffle on or off |
| `REPEAT` | off, all, one, off |
| `PREVIOUS_SONG` | the song before, also from the middle of this one (the player's swipe right) |

- `id` (String): the song the hand saw. Send it always: the star does nothing when another song plays by now, the gem likes the song that was seen.
- `on` (Boolean): what is wanted, instead of the other way round (not for `REPEAT`).
- `onlyOn` (Boolean): only ever on (the double tap on the cover).

The heart and the jewel are one thing: the gem likes the song. The star has no position. It keeps two songs in a row and the songs that led to them (`shuffle-memory.md`).

**Who may.** `LIKE` is open to every controller, because the system's own player shows it. The others, and `LIKE` with another `id` than the song playing, are only for `app.still.control` and `app.still.launcher`, by package, uid and signing certificate (SHA-256 in `StillApps`). A debug build also accepts their `.test` builds signed with its own debug key. A new signing key needs a new line there.

## Covers

`content://app.still.music.covers/song/<id>` for any song id of the library or the queue, read only, for the same two apps. It is the original where there is one, otherwise the largest there is, as `image/*`. Decode it to the size you need. The addresses in the extras also carry `?v=`, which changes with the picture, so they are safe to cache by. Opening one may fetch from home: never on the main thread, and `FileNotFoundException` means there is none now.

The reader needs `<queries><package android:name="app.still.music" /></queries>`. A test build's provider is `app.still.music.test.covers`.

## Opening the player

`Intent("app.still.music.PLAYER").setPackage("app.still.music")` opens Now Playing. Optional String extra `panel`: `queue`, `lyrics`, `menu` or `device`.

Optional Boolean extra `at_once`: Now Playing is there without its opening motion, on a cold start in the first frame the app draws. It is for a card that has already grown into the player's place. Keep the card's picture on top until `OPEN` is 1: that comes after the cover (waited for at most 400 ms) and a drawn frame. `OPEN` goes back to 0 with every pause of the app, also the short one a new intent brings, and as soon as the player is pulled down. When no known song is loaded the app opens without the player and `OPEN` stays 0, so do not wait for it without a limit.

## The player's gestures

A person or a pack may choose other actions (`contracts/gestures.json`); these are the defaults.

| Where | Gesture | Does |
|---|---|---|
| Mini player | tap, or swipe up | opens the player |
| Mini player | swipe left / right | next / the song before; cover and words slide as one strip |
| Cover | tap | play or pause |
| Cover | double tap | likes, never takes a like back |
| Cover | swipe left / right | next / the song before (carousel) |
| Cover | two fingers | zoom, springs back |
| Player | swipe down | closes it |
| Player | swipe up | the queue |
| Line | drag | scrub, a tick every 10 s |

- **Axis:** decided once past the touch slop; sideways when `|dx| > 1.15 * |dy|` (`decideAxis`).
- **Cover:** skips past 30 % of a step, or from 650 dp/s after at least 12 dp. No song that way: rubber band of 14 %. A neighbour waits at 86 % size, 45 % darker, 24 dp away.
- **Mini player:** skips past 28 % of the lane, or from 0.75 lanes per second after at least 14 dp.
- **Haptics:** one as the threshold arms, one as it disarms, 8 dp of play between the two. Settling is Still's `dropSpring`, in the mini player `ringSpring`.

There is no tap on the cover that opens it large in the player: there a tap is play and pause. The viewer (`ui/CoverViewer.kt`) opens from covers on pages.

## Where it lives

`android/app/src/main/java/app/still/music/ui/`: `Player.kt` (mini player, Now Playing, scrubber, title row, drags), `CoverDeck.kt` (carousel and strip, `DeckMath`), `Gestures.kt` and `NowPlayingGestures.kt` (thresholds, `NowLayout`, queue), `NowTransport.kt`, `NowRest.kt`, `NowBackdrop.kt`, `CoverPinch.kt`, `CoverViewer.kt`, `Gem.kt`, `Goosebumps.kt` (star), `Marquee.kt`. Colours, springs and haptics come from `still-kit`.
