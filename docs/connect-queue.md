# Editing the playing computer’s queue from Android

Desktop handover for `app/app.js` at `164c6ef`. The phone and home implement this protocol. The executable computer example lives in `android/tools/connect-desktop.mjs`. The desktop has it since December 16, 2026 (`queueEdit`, `entries`, `qInsert` and `qRemove` in app/app.js): a change made without those helpers (a new list, a refill, shuffle) lines the tokens up again on the next look, each song keeping its tokens in order. Checked end to end against a throwaway home with a phone stand-in: the second of two copies moved to the top, a removal, Play next and Add with the edit's token, and a refused move of the playing song.

## Give every occurrence an identity

`S.queue` is the play order. `S.qi` points at the current song. Up next is a view of the suffix, with no separate list to edit. `S.order` is the original list under shuffle. `S.autoFrom` is the first autoplay index, encoded as null for infinity. `S.joined` tracks songs from outside the list and stays local.

Keep `S.entryIds` parallel to the entire queue, including history. Each slot gets a unique token of 4 to 64 ASCII letters, digits, underscores or hyphens. A UUID works. Reuse it across reports, moves, metadata changes and track advances. Two copies of a song always have different tokens. The occurrence counters in `rowKeys` at app/app.js:1548 can change when identical songs cross. Use the slot token as the queue row key in both views.

* Create tokens in `playQueue` at app/app.js:1246. Shuffle pairs of song and token together. In `setShuffle` at app/app.js:1716 save and restore the corresponding token order with `S.order`. Select the current occurrence by token so a second copy survives. A drag changes play order only.
* Splice the same slots for radio replacement (1448), refills (1473, 1480, 1600, 1705), autoplay truncation (1487), insertion (1740, 4158, 5889, 6846, 6863), removal (3619, 6854) and moves (1513, 1517). Converting a preview to a kept song (4942) keeps the token. Clear tokens when clearing the queue (6409).
* Include `entryIds` in every full `snapshot` at app/app.js:5991, including saves at 5999. Restore matching tokens in `adopt` at 6068. When replacing a queue without valid tokens, mint fresh ones once. Preserve them on short patches. Include token order and the autoplay boundary in the full report comparison at 6025. Publish a full snapshot on first ownership after upgrading. A phone cannot safely address a move or removal until it has the player's tokens.

## Apply one command

In `onCommand` at app/app.js:6326, handle `action === 'queue'` before the transport branches. Require `mine()` (5956), `current()` and a command younger than 2500 ms on the home clock. The general freshness check at 6378 allows 4000 ms. Check again if the command waited for a gesture. Never play, pause, seek, claim, replace the list or change shuffle, repeat or volume for a queue edit.

The phone posts `to`, the owner's `run` when present, and `from`. The home checks the owner and delivers one event with `now`, `from` and the edit fields. For example, with `queue = ["a","b","c","b"]`, `entryIds = ["play","bbb1","cccc","bbb2"]` and `qi = 0`, this puts the second copy of b next.

```json
{"action":"queue","op":"move","editId":"edit-1","entry":"bbb2","after":null}
```

Resolve tokens in the current array at execution time. Reject a missing, played or current source, a missing or played anchor, and a self move. The four operations share the mutation code used by the desktop's own controls.

| Operation | Fields and behavior |
| --- | --- |
| `move` | `entry` names the source. `after` names the preceding slot in the dropped order. Explicit null means immediately after the current song. Resolve `from = S.entryIds.indexOf(entry)` and `anchor = after === null ? S.qi : S.entryIds.indexOf(after)`. Require `from > S.qi` and `anchor >= S.qi`. Pass `moveInQueue(from, anchor + 1, false)` at app/app.js:1509. Its `before` refers to the array before removal. It already subtracts one when moving forward. Move the token with the song. At the autoplay boundary a phone drop counts as manual. Preserve the existing `S.autoFrom`, `S.joined` and `noteQueue` logic. |
| `remove` | Resolve `entry` to an index strictly greater than `S.qi`. Call `unqueue(S.queue[index], index)` at 6852. Remove that exact token. Decrement a finite boundary only when removing before it. |
| `playNext` | `id` is a song ID. Register `web` via `adopt({ web })` at 6061 first and reject an unplayable song. Use the insertion in `playNext` at 6842 with `S.qi + 1`. The new slot token is `editId`. |
| `add` | Resolve the song and use `editId` as above. Use `addToQueue` at 6859, just before autoplay or at the end. Clamp to at least `S.qi + 1` when autoplay has already started. Both insertions call `join` (1224) before inserting and increment a finite boundary. Suppress the desktop toast for remote commands. |

Keep `REORDER.move` at app/app.js:1545 wired to the same function, including its own `auto` argument. A redraw calls `REORDER.release` at 1497 and 2375, which ends a held gesture (app/reorder.js:189). Defer incoming edits during a desktop drag until drop or cancel, then resolve the tokens again. Reject expired edits. Preserve local grip and Undo behavior by referring to each inserted token.

## Repaint and acknowledge

Invalidate the next crossfade as at app/app.js:1520 before updating. Call `updateNow()` (2077) once. It tops up and paints Up next (2126), repaints the side queue (2163, 2369) and the next song (2395), and schedules a report. Call `saveHere(true)` (5995) and use `connectReport({ force: true, editId, queueOk: true })` (6011) immediately. This cancels the delayed report and serializes the PUT. In `sendReport` (6017), recheck ownership, force a **full** snapshot for a receipt even if the song IDs are unchanged, and include the receipt fields only on this nonclaiming PUT. Strip them when caching the session at 6038. Report the actual resulting queue after any refill. On rejection while still owner, send the same edit ID with `queueOk: false` and the unchanged queue.

The home forwards the receipt on a single patch. POST success only means delivery. Android overlays pending edits on reports until each receipt, rejects on an HTTP error or a negative receipt, and drops unanswered edits after 2500 ms. A change of owner cancels the preview. It never starts local playback on failure.

## Check the integration

Run `android/tools/connect-check.sh`. The live test checks the stand-in’s queue and next ID after all four operations, including a preview before autoplay. Next advances to the moved song. For the actual desktop, open both queue views in turn, move the second of two identical songs to the top from Android, check the next crossfade and Next (1595, 1700), reorder on desktop, then check Android. Repeat while paused. An old home or unresponsive player should leave the music where it was and show one quiet failure message on the phone.
