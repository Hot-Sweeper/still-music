# What fits right now: the mood of a session

You queue a calm stretch by hand. When it ends, the next song must still be calm, and if you skip one that is not, the one after it must not repeat the mistake. So Still keeps a tree: if you skip, it plays this song next, if you let it run, it plays that one.

## The rules
1. **One mood, everywhere.** Freeplay, autoplay, a radio and the tail after your own list all pick through `moodOf` (`app/mood.js`) and `radio(..., { mood })` (`app/sound.js`). The old Freeplay scoring only starts a session nothing is known about.
2. **Your hand sets the mood.** Songs you tapped or queued count fully, also after they played; what ran before two of them counts a quarter. Songs Still chose and you heard through count .6.
3. **A song Still put on and you do not let run is a "not now",** liked or known songs included, also when you leave it after a minute (before two thirds of it). It changes the picks for this session only. The long term rules (a known song rests, three such skips count) stay as they are. "Something new for a while" starts only when both skipped songs fitted the mood, since only then was it about knowing them.
4. **Every skip changes what comes next, at once, in every mode.** Never two songs of the skipped sort in a row while anything else is left.
5. **The tree.** While a song plays, two continuations are ready: one if it is heard, one if it is skipped. Up next shows the first. A skip switches to the second with no gap and no wait, and the queue shows it. Both are worked out again when something changes the mood.
6. **Something risky is a probe.** Off the mood's path only after three songs in a row were heard through, never right after songs you added, never twice in a row. A skipped probe is followed by the safest pick, and there is no probe for the next eight songs.
7. **Your lists stay yours.** A playlist or an album in its own order is never reordered. In a shuffled list, and in the library's big lists (All songs, Liked songs, New arrivals), what is left is put in the mood's order once you queued songs of your own: the same songs, none lost, none added.
8. **A session ends** after 45 minutes without music.
9. The mood is worked out on the device, kept in memory (and across a restart for the length of a session), and never becomes a profile, a label or a setting.

## How the computer does it (December 2026)
`app/upnext.js` is the planning, pure and shared by the window and its worker (`app/mix-worker.js`); `app/app.js` only feeds it and puts its answer in the queue.

**Strengths (25 December 2026).** What you do while a song plays, how early you leave it and what you jump over give each event a strength `w`, three fitting songs skipped in a row end a mood, and a session begins like an earlier one at that hour: [signals.md](signals.md).

**Events.** Each listen ends in one event, newest last, `{ id, how, at }` (plus `probe: true` for a probe):
- *picked*: the song was tapped, started a radio, came from your queue (Play next, Add to queue, an album or list you added, Keep queue) or was chosen on another device for this one;
- *heard*: Still chose it (Freeplay, a radio, autoplay) or your list played on by itself, and you let at least two thirds of it run;
- *skipped*: left before two thirds of it; a song you chose yourself only within its first 30 s (or first half, if shorter). A song you like or know too. After a seek or a long pause, leaving it says nothing. A press of Next within the first half second still counts.

Not an event: a seek in it, a song that failed, one saved while it played, one left after a pause of three minutes or more, and one left because another device took the music or loaded something here. The long term rules (plays, skips, a known song resting, three such skips) are unchanged; "Something new for a while" starts only when both known songs fitted the mood before they were skipped (`fitted`). The events live in memory and under one store key for the length of the session (45 minutes without music, here or on the device that plays), at most 60.

**The queue as places.** After the playing song every place is *mine* (you queued it: by its place, so a song already among Still's picks counts too), *held* (one of Still's songs you moved by hand, or a goosebumps moment's second song: it keeps its place), *list* (your list's song) or *pick*. Three modes:
- *picks* (Freeplay, a radio): your songs first, in order, the held ones where they were, then Still's picks: 3 in Freeplay, 20 in a radio.
- *list* (your list in its order): the list's places stay as they are; after them your songs, then autoplay's picks (twenty more join when fewer than ten songs are left, none with Autoplay off).
- *mood* (rule 7: a shuffled list, or All songs, Liked songs and Recently added (rule 7's New arrivals), once you queued songs of your own while it plays): the list's next 10 places are taken by its own songs in the mood's order, the rest wait in theirs and are lined up as they come near; your songs stay where you put them.

A radio reads the session from its own song on: starting it is a new moment.

**The tree.** After every change (a song starts, you add, move or take out a song, shuffle, repeat, autoplay, the session ends) the worker plans both continuations from the same question. The queue takes the heard one at once (unless the next song is about to blend in: then it stays and the plan comes again with that song), the skipped one waits. `next()` is the one door for every skip (the button, a media key, the lock screen, a swipe, the mouse wheel, another device's command): when the playing song would end as *skipped*, the skipped continuation is put in the queue first and its first song plays. A song that runs out or blends over, and a song left late, take the queue's next. Repeat on: no plan, nothing changes.

**Ready on the spare deck.** The skipped continuation's first song is loaded on the spare deck (only a song on this computer: nothing streams for it) until the last 30 s, when the crossfade takes that deck for the heard one. A skip from there is a 50 ms cut with no loading; otherwise the song loads as before. Cost: one more song opened and buffered by the player per song, its start decoded; no measuring, no full decode (the next song is measured as before). A skip that comes before the worker answered (within about 0.1 s of a change) works out the first place on the window: 7 to 9 ms on 1,900 songs.

**Probes (rule 6).** When allowed (three songs in a row not skipped, the last one Still's and heard, not a probe, no probe skipped among the last eight), one in five of Still's first places is a probe: the song a plain radio walk from the last song you kept would choose among songs just outside the mood's energy (tier 1, never like what you skipped). After a skipped probe the next is the safest pick: a song you know (played or liked) that fits best, with no chance in it. When the session stands like one of your goosebumps moments, two in five of these places go to a song that does what that one did instead (`docs/shuffle-memory.md`, What a moment teaches).

**Small libraries.** What played this session and lately waits, but never more than seven in ten of the songs to pick from (as the old Freeplay did); when nothing else is left, songs from earlier in the session come again rather than nothing.

**Speed** (1,900 songs, Node on a desktop computer): the worker answers both continuations in 29 ms for Freeplay, 90 to 110 ms for a radio or 20 autoplay songs, 53 ms for All songs in the mood's order. The window spends about half a millisecond on each question and 7 ms once to hand over the library (15.5 MB of vectors, sent again only when the songs or their sound change). `radio()` and `moodOf()` were made faster for it without changing a pick (480 of 480 the same on that library): each song's fit is worked out once per mood instead of on every pick, and the likeness of two songs is kept while their vectors live.

## Still Connect: the mood goes along
The session carries one more optional field, `mood`: the session's last events as the device that plays knows them.

```json
"mood": [{ "id": "<song id>", "how": "picked", "w": 1.5 }, { "id": "<song id>", "how": "skipped" }]
```

- An array of at most 20 objects, oldest first, each `{ id, how, w? }`: `id` a song id (a string of at most 200 characters), `how` one of `picked`, `heard`, `skipped`, `w` how strongly (.25 to 1.8, left out for 1; signals.md). No times, no probe mark.
- The player sends it with every full report (the ones that carry the queue). The home keeps it cleaned (the last 20 well formed entries, other fields dropped); a report without it keeps the last one; a device that becomes the player without sending it (an older one) sets it to `null`.
- A device that follows the session or takes the music and finds an array takes it as its own session's events, each stamped with the time it read them, while that session lasts (playing, or paused less than 45 minutes ago by the home's `pausedAt`). Missing or `null`: it keeps its own events. An older home drops the field; an older device ignores it.
- The saved last song of a device (its `here` picture) never brings a mood back at a start; the session's own store does, while it lasts.
