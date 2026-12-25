# Playing a new selection from Android

Home shelves, song rows, album and playlist Play or Shuffle, radio, Freeplay and search all call `Playback.start` through `play`, `playAll` or `freeplay`. For the app’s transport button, the notification and headset controls, see [Play on Android](connect-routing.md#play-on-android).

## Which device plays

`Connect.select` calls `PickRouting.target` once for a new queue. The list of open devices must include the owner. During a cold start the session can arrive just before that list, so Android briefly waits for it.

1. For five minutes after a manual choice, keep this phone if chosen, or keep the chosen computer while it is still the connected owner.
2. With wired or USB headphones, Bluetooth audio, hearing aids or car audio connected to Android, play here. Read the output devices at the tap so unplugging takes effect immediately.
3. Otherwise keep the connected player while it plays. If paused, keep it for up to 15 minutes unless it reports at least 900 seconds idle. The home supplies `pausedAt` on its clock. A volume change or seek cannot extend the window. An older home only supplies `at`, so the phone remembers the first paused sample it sees.
4. Otherwise play here. A device that left the live list is ineligible even during the short grace period for transport controls.

The result uses Still’s toast. “Playing on Studio” offers “Play here”. “Playing on this phone” offers “Play on Studio” when available. The action moves the queue at its current position and counts as a manual choice. The [desktop handover](connect-routing.md) covers idle reporting and the matching rule.

## A preview from Home

The desktop handler introduced in `c300d04` stops a pick without a playback event after roughly 2350 ms. A cold stream can take several seconds. Android first makes an authenticated `HEAD /api/web/stream/:id` for just the selected preview. Home asks the music source for the stream and sends no audio to the phone. This runs outside the ordered command sender. After half a second a quiet preparation message offers “Play here”. A newer pick or a change of owner cancels the pending delivery.

Android allows up to 12 seconds for preparation. If HEAD returns an error, the desktop still gets a chance to play the song. The ordinary 2500 ms receipt timer starts when Android submits the load. Library picks skip preparation. An unresponsive desktop, a rejected command or a failed start plays the selection on the phone once. “Play here” during the wait also starts that selection immediately.

## Command and receipt

`POST /api/command` names the owning device and its run. A successful response means delivery only.

```json
{
  "action": "load", "loadId": "selection-1", "from": "phone-1",
  "to": "desk-1234", "run": "main",
  "queue": ["library-id", "bc:123"], "qi": 1,
  "ctx": {"name": "Radio"}, "shuffle": false, "play": true,
  "web": {"bc:123": {"bc": "123", "title": "Preview", "artist": "Artist", "album": "", "duration": 180, "art": null}}
}
```

The home validates the run, queue and index, strips local paths and supplies the source ID as `sid` in the command. The receiver registers previews, keeps its volume, selects the requested song, applies shuffle once and turns repeat off for `ctx.key === 'freeplay'`. A list starting with the current song is still a new queue.

Confirm only on actual playback of the selected song. Send the full queue and matching `track`, `playing: true` and `loadId` in a nonclaiming session PUT. A failed start reports the same ID with `playing: false`. Stop retries when the selection or owner changes. A late start must never reclaim playback. The home relays the receipt in one patch and leaves it out of saved state.

## Checks

A local reproduction used the desktop handler from `6abfd2d` with a test source that delayed the first stream by three seconds. The desktop reported failure at 2356 ms, before the HTTP request finished at 3023 ms. Preparing a fresh stream with HEAD took 3017 ms, then the desktop request took 2 ms. This measures stream availability with a simulated player. It cannot identify an earlier tap from saved session data, which omits receipts.

Run `android/tools/connect-check.sh` for the throwaway home and desktop stand-in. Set `STILL_CONNECT_REAL_PAUSE=1` for a full two minute pause over the live line. By default the test advances the phone clock. The suite also checks a preview, a refusal and a desktop ignoring the command. `PickEntryTest` exercises the screens, `PickRoutingTest` varies the clock and Android outputs, and `MediaControlsTest` checks Media3 fallback including an older home returning HTTP 400.
