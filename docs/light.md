# Staying light

Still Music plays music all day next to everything else on a computer. It should cost nothing while it rests and very little while it plays. These are the rules the desktop app keeps, and the reasons (December 2026: on a full 32 GB computer the app was felt as lag).

## At rest nothing runs

- Control alignment ignores playback clocks, seek fills, bars, beats and unchanged hover or press geometry. Changes collect only their own controls; full passes skip repeated data row subtrees and run only for page or layout size, scale and font changes (`centre-cost.test.mjs`).
- Repeated row covers and badges emit their trimmed labels with the markup; their CSS grid centres them without inspecting each row.
- No frame loop runs while nothing moves. The beat light, the visualiser and the seek line ask for a frame only while music plays and their part shows; the beat light lets its last swing settle and then stops (`beatFrame`, `beatWake` in `app/app.js`).
- The seek line asks for frames only as often as it visibly moves: a long song on a short line moves less than a pixel a frame, so it is drawn a few times a second (`seekGap`).
- Timers that follow playback (`crossTick`, `keepPlace`) run only while a deck plays (`whilePlaying`).
- A minimised or hidden window draws nothing. The page is never throttled by Chromium (it keeps playing), so the app follows the window itself (`BARS.win`, `barsResting`).
- Motion leaves nothing behind: no running animation and no standing layer once it has played. The beat gives a cover its own layer (`will-change`) only in the frames it moves it; hidden hover parts (a play button or gem waiting at opacity 0) are not drawn at all.
- A minute after a pause, the sound chain rests (`chain.rest` in `app/chain.js`): a running audio context renders its whole graph all the time, silence included. Not while an output is kept warm for a handover, a fade or a reverb tail is still sounding; play wakes it before anything is scheduled.

`desktop/test/light.test.mjs` checks this on a real window: paused on Home and minimised the page asks for no frames, and only a few timers.

## Work in the background waits

- Measuring songs and making clips runs one job at a time, at the lowest priority the system has (`SCHED_IDLE` on Linux, low priority on Windows), with one decoding thread (`desktop/decode-worker.mjs`).
- Finding similar sounds uses at most two threads (`desktop/embed-worker.mjs`).
- Before each song is listened to, the app checks how busy the computer is (`desktop/busy.js`): with little memory left or under load it waits, and with little memory and nothing to do the model is let go.

## Helpers end with the app

The app starts small helper programs (on Linux `pactl subscribe`, which tells when the sound output changes). A program started by the app inherits its open files, and a helper that held them kept Chromium's own helper processes alive for days after the app was ended hard. So:

- Helpers are started tied to the app (`desktop/tied.js`): a tiny shell reads a pipe only the app writes, and when the app is gone, the pipe closes and the helper is ended.
- A start cleans up what an earlier start of the same profile left behind: only processes whose command line names this very profile folder and whose app is no longer running (`leftovers` in `desktop/tied.js`).

The test kills the app hard and checks that every process of its profile is gone within seconds.

## Long lists

- A page drawn again keeps the rows that did not change: each row of a long list is compared by its markup, and only rows that changed are read and patched (`ROWKEEP` in `app/app.js`). Unliking one song on a page of 2,000 costs about 20 ms instead of 150 to 180 ms.
- Whether a song is liked, and the date a list shows, are worked out once per draw, not once per row.
- A CSS `:has()` in the middle of a selector makes every change of the page restyle all of it. Keep `:has()` on the element it styles.
- Rows show songs' own pictures from small copies (`app/thumbs.js`), made once while the page has time and kept in a database of their own. A picture of 1,000 px shown 42 px wide kept 4 MB decoded for every row scrolled past. The copies are kept as bytes and become pictures only when a row shows them: every picture (Blob) held open costs the main process a handle.
