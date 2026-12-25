# Still Connect volume on desktop

The Android player and home support the following messages. Desktop integration points refer to `app/app.js` at commit `9d2f00a`.

1. In `onCommand` (line 6227), read `step` alongside `value`. For `action === 'volume'`, return early unless this run still owns the session (`mine()`). Use a finite numeric `value` as the absolute level, including zero. Otherwise add a finite numeric `step` to `audio.volume`. Ignore malformed input and clamp the result to 0 through 1. Apply it even while paused. Never start, seek or claim playback.
2. Use the existing slider path at lines 1949 to 1957. Move the nonzero `lastVol` update into `setVolume(v)` and call that function from the command handler. It already updates both decks, persists the volume and repaints the slider and mute glyph. Leave the system mixer and per-song gain alone.
3. Include `volume: audio.volume` in the common fields of `snapshot(full)` (lines 5933 to 5942), including short and paused reports. Include `body.volume` in the signature at line 5977. Schedule a short, coalesced `connectReport({ force: true })` from `setVolume` for the owner, including mute and slider input. Use the existing serialized reporting path at lines 5962 to 5978. Send the settled value even if clamping left it unchanged. An omitted or null volume means unknown. Do not copy the previous player's volume onto a new owner.

For a quick check, pause the desktop at 40 percent. Press volume up twice on Android. The desktop should stay paused at 52 percent, and the next session report should contain `volume: 0.52`. Mute on desktop, verify zero on Android, unmute, then restart desktop and check persistence. Hold a volume key while switching devices and confirm no pending adjustment reaches the new owner.
