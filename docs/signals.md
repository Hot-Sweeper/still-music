# What every touch says

This is how a touch becomes evidence, where it is kept, and how Still learns whether it means anything. It builds on [mood.md](mood.md) (what fits right now) and [listening-signals.md](listening-signals.md) (what the studies say). Code: `app/signals.js`, `app/mood.js`, `app/upnext.js`, `app/fits.js`, `app/diary.js`; tests: `desktop/test/signals.test.mjs`, `fits.test.mjs`. **Android must match the rules and numbers here.**

## One event per song, now with a strength
A song's end is still one event of the session, `{ id, how, at }`, and now carries `w`, how strongly it counts (1 as usual, .25 to 1.8; left out when it is 1). `moodOf` multiplies a wanted song by it (picked 1, heard .6) and a skipped one by at most 1.

### While a song plays (`TOUCH`; a kind counts at most twice a song, the sum stays within -1.5 and 1.2)
| Touch | Worth | When it counts |
|---|---|---|
| `hit` | .7 | goosebumps |
| `save` | .5 | added to a playlist |
| `like` | .5 | liked; taken back by an unlike |
| `repeat` | .5 | repeat turned on |
| `again` | .5 | back to the start after 30 s or half of it |
| `replay` | .3 | the place moved back by more than 4 s |
| `louder` | .2 | the volume settled (0.9 s) .08 or more higher, not from mute |
| `look` | .15 | its artist or album opened |
| `tuned` | .15 | its own sound changed by hand |
| `softer` | -.1 | settled .12 or more lower, not to mute; often only somebody talking |
| `ahead` | -.15 | jumped 15 s or more ahead, not into the last fifth |
| `unlike` | -.6 | |
| `less` | -1.2 | Less like this |
| `gone` | -1.2 | archived or deleted |

A drag on the seek bar is one touch, from where it began. A move in the first second is the player's own (a handover, a retry) and says nothing. Undo takes a touch back.

### How a song ends (`endWith`)
- **Heard** (two thirds of it, or chosen and past 30 s): `w = 1 + touches`.
- **Skipped**: 1 in the first 30 s, fading to .6 at two thirds, less what was good about it. Touches of .5 or more make it heard. Under .25 it says nothing.
- **Left with Previous**: a skip times .4, and no early skip in the long run. You wanted the song before.
- **Left for a song you chose**: a skip times .7.
- **Back to a song you had skipped** (among the last five events): that skip was a slip and is taken out.
- **Jumped into and left within 15 s of listening**: tried, not taken: a skip of .6. After any other seek, leaving says nothing.
- **Less like this, archived, deleted, or touches of -.6 and less**: a skip of 1, also when it ran to its end.
- **After two or more skips in a row, the one you stay on** gets .6 on top: it is what you were looking for.

### Songs that did not play
- **Jumped over**: choosing a song further down Up next turns down up to five of Still's songs before it, each a skip of .35. Your own songs and a list's are not turned down.
- **Taken out of Up next**: a skip of .7 for one of Still's songs.

Neither counts as a skip in a row, and neither touches the long run.

## The tree goes on
- **Two misses in a row**: the next pick has no chance in it.
- **Three skipped songs that fitted the mood, with nothing let run between them: the mood is over** (`overAt`). Fitted means it sounds like what you wanted (likeness over .25) and has its energy. The next pick is a turn (`turn`): a song you know, unlike the skipped ones, at most .25 over the mood's energy. Whatever you let run then sets the mood; what was wanted before counts a quarter.
- **Songs that did not fit never end a mood.** Three aggressive songs skipped after a calm stretch leave the calm mood as it is.
- What you do in the playing song works out both continuations again (0.6 s after the last touch).

## How a session begins
When nothing is known about the moment, Freeplay begins like an earlier session at this time: within three hours of the time of day, weekend with weekend, recent ones first, one of the best three. The first four songs let run there stand in for the mood until this session has three events of its own. Without such a session the old Freeplay scoring starts, as before. It reads the listening profile, so only with Learn what I like on.

## Learning what a touch means for you (`trustOf`)
The log is the last 90 days of the diary (below), only the touches in the table, ends, passed over, removed, speed and reverb: `[at, kind, id, x]`, at most 20,000 rows, in memory. For each kind Still looks at the next listen of that song in a later session (30 minutes to 30 days on): was it let run more often than other songs? The kind's worth is multiplied by .4 to 1.6 accordingly. Twelve assumed cases stand behind it, so a few listens hardly move it.

**In the long run** `again`, `replay`, `louder`, `look`, `tuned` and `repeat` add .4 of their sum to a listen in the listening profile. A touch against a song stays with the session.

## Speed and reverb that fit (`fits.js`)
Your speed and reverb for a song say something about it too, so Still remembers what fits.

- **Set by hand and left alone for 30 s** (a quarter of a song under two minutes; seconds of the song, counted from the slider's last move): the value belongs to the song and comes back with it, in every list and after a restart. Back to 1.00x or no reverb by hand is a setting too. Speed and reverb are kept apart.
- **A try left sooner** is dropped, and what the song had before returns.
- **A speed or reverb set for all songs** becomes a song's own after three listens to two thirds.
- **What comes first:** a song's own setting, then the drawn one (New speed for every song) or the one for all songs, then a guess, only where the song would play as recorded.
- **A guess for a song never set** asks the seven nearest songs whose setting is known (likeness over .15, times e^-(energy apart / .15)²; heard as recorded counts as 1.00x, whole after three times). Three of them must be set and four fifths of the weight agree on slower or on faster. Then it is their mean on the 0.05 (reverb 10 %) grid.
- **Guessing must earn it** (`proves`): it stays off until eight songs were set by hand and at least 85 % of the guesses it would have made for the known songs, each from the others, were right (six or more, within .1 or 20 %). A guess let run is never evidence. A version that is slowed or sped up already is never guessed at. None while the sliders are put away. A guess stays the same for the length of a list.
- **As a touch:** a hand on speed or reverb counts as `tuned` once a song, unless it only goes back to as recorded.

Its switch is Remember it for each song (Settings, Sound, Speed and reverb), on by default, there while Learn what I like is on. Store key `fits`: per song `s` and `r` `[value, at]`, `c` the count at a value for all songs, `o` how often it ran as recorded, at most 3,000 songs.

**Measured** on the vectors of 1,464 songs with made up habits: calm songs slowed, hard songs slowed, one kind of sound slowed, with 30, 60 and 120 songs known: 91 % of the guesses right (3,293 of 3,625). Songs slowed by chance: no guess at all in 72 runs. A first, looser rule was wrong four times in ten and was dropped. After a song it takes about 4 ms, the first time 29 ms.

## The diary (`diary.js`)
Every touch is written down, also those nothing is learned from yet: `[at, kind, song, details]` in a database of its own (`still-music-diary`; the library's is left alone, so an older version still opens it), at most 400 days and 300,000 rows of about 60 bytes. Besides the touches in the table:

| Kind | Details |
|---|---|
| `start` | who chose it (`me`, `still`, `list`), the list it plays from, the page in sight, shuffle |
| `end`, `left` | how and `w` (`left`: it said nothing), who chose it, seconds heard, its length, the volume, speed `sp` and reverb `rv` at the end and where they came from (`sf`, `rf`: `hand`, `song`, `guess`, `drawn`, `all`, `off`, `held`) |
| `speed`, `reverb`, `volume`, `seek` | [from, to], once it settled |
| `sound`, `setting` | the song's own sound; the equalizer, loudness, mono, crossfade, autoplay |
| `paused`, `resumed` | the place in the song; the seconds in between |
| `queued`, `unqueued`, `moved` | next or last; -; how many places |
| `do`, `asked`, `page`, `full`, `undo` | a control, key or gesture; a song's menu; a page opened; the full player; a touch taken back |

A new control gets a row here. What you type in search is not written down, only that you searched.

## What it is good for: a number that can be wrong
**Settings, Recommendations, Your profile, What Still noticed** shows how many of the songs Still itself chose were let run in the last 7 days, the 7 days before, and the last touches in plain words. That is the measure for every change to the picks from here on: on real listening, not on a simulated listener.

## Privacy
The diary and what fits a song stay on the device that made them, are written only while Learn what I like is on, and are deleted when that is turned off. Home and the other devices never get it. Along with the session (Still Connect, `mood`) goes only the strength: `{ id, how, w? }`, `w` a number from .25 to 1.8, left out when it is 1. Anything else is dropped; an older home or device drops or ignores it. Within a session the mood works with learning off too.

## The sound needs no words
How alike two songs are used to wait for the mood words (`vibe-words`). A computer without the listening files gets those from its home, and until they came, or when the home has no listening model, every song was without a vector: Freeplay, radio and autoplay picked without knowing any sound. Now the vectors are worked out at once and only the words, the mixes' names and the drawn covers wait.

## On the phone (25 December 2026)
`android/.../listen/Signals.kt` and `Fits.kt` (the pure parts, same names and numbers; `SignalsParityTest` and `FitsTest`), `MoodPick.kt`, `Touches.kt` (the touches of the song that plays, and the log), `Diary.kt`. Where the phone differs, and why:
- **Each control through one place.** Volume: the media stream as `PhoneVolume` sees it, whoever moved it; a level that moved within 3 s of a change of output is Android's, not a hand. A seek: the player's own report. Previous: the session's player and Still Connect's prev. A song tapped further down Up next: the session's seek to it. Speed and reverb: `Speed.set` and `setReverb`; they do nothing while another device plays.
- **Never a touch, never a skip:** a pause because of a call, lost audio focus, headphones pulled out or a car disconnecting; the volume while Still does not play; a cover peeked at and let go.
- **The diary** is its own SQLite file, `diary.db`, with the same rows. `do` also says where a command came from (app, cover, pill, notification, lock screen, headset, car), and `output` only the kind of output, never a device's name. One write in 4 s while something happens, none while nothing does, at once when the app goes to the background. What fits each song is `files/fits.json`.
- **A skip in a song's first moments** waits up to 400 ms for the skip path of the newest plan; an older plan coming back never sends it down the heard path (`QueuePicks.release`).
