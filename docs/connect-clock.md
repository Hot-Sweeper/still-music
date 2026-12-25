# The clock for Still Connect

A session describes what the listener hears on the device playing the song. The device that draws a remote cover can have a silent audio output and a different clock. It only needs the track, the prepared hit map, the session and the time at home.

## Wire format

| Field | Meaning |
| --- | --- |
| `pos` | Song seconds audible at the sample instant. Send to millisecond precision. |
| `posAt` | Sample instant in home Unix milliseconds on a PUT. Capture it with the position, before serialization or waiting for the network. |
| `at` | The same instant returned in a session, patch or PUT response. |
| `rate` | Media seconds per elapsed second, finite and between 0.25 and 4. A position report without a valid rate implies 1. |
| `playing` | Whether the position advances. Paused sessions hold their position. |
| `now` | Home Unix milliseconds at emission. This dates the message, independently of the position sample. |

Use the same calculation for a remote cover and the start of a transfer.

```js
const elapsed = Math.max(0, homeNowMs - session.at) / 1000;
const rate = session.rate ?? 1;
const pos = session.pos + (session.playing ? elapsed * rate : 0);
const audible = session.dur > 0 ? Math.min(pos, session.dur) : pos;
```

Only the source compensates for its output path. Never add transit time again or subtract the receiving device's audio latency. Send a new sample after a seek, pause, audible start, change of track or speed, then every ten seconds. Android skips the ten second samples while no other device is open (the home's `devices` holds only the phone): nobody runs the place on, and each sample would wake the phone's radio. When another device opens, it measures the clock and sends a sample at once, then every ten seconds again. A sample the home never answered goes again, less often each time, and at once when the live line comes back. Also send one when the place heard leaves the home's projection of the last sample by more than 8 ms (a new output still settling, or an output whose delay grows at once). Keep the existing session sequence and ownership rules.

Home accepts a finite numeric `posAt` with `pos` when its difference from the arrival clock is strictly under 5000 ms, rounding to a millisecond. Otherwise it stamps arrival for compatibility. A change without a position advances the previous sample at the previous rate first. Disconnection and shutdown recovery also settle the position at that rate.

## Align the clocks

Use the paired home's authenticated, uncached `GET /api/clock`. It returns only `{"now": ...}` and never changes the session. An older home returning 404 gets one session fetch instead. A session GET or PUT reply with `now` also provides a sample. Record the local times immediately before and after the network call on the worker, excluding the command queue and UI dispatch.

```js
const rtt = receivedMs - sentMs;
const offset = reply.now - (sentMs + rtt / 2);
const homeNowMs = localNowMs + offset;
```

Android runs three probes on live-line hello and one every 30 seconds while another device is open (three more when one opens). The shortest round trip over the last minute wins. Discard trips longer than five seconds, old replies from a closed line, and negative durations. A live event can establish a provisional lower bound (`event.now - receivedMs`) until a round trip succeeds. A queued event cannot pull a synchronized clock backwards. Commands never set the clock. The local time base uses elapsed realtime anchored once to the wall clock so a local clock adjustment cannot shift a playing song.

The midpoint assumes symmetric travel. A constant difference between outbound and inbound delay introduces half that difference as error. The fastest recent sample limits queueing error. It cannot remove persistent asymmetry or recover a missed frame.

## Android audio and motion

Media3 1.11.1's audio renderer reads the sink position. Its AudioTrack position tracker uses advancing hardware timestamps when available and a playback head estimate with platform latency correction otherwise. Keep this route-specific correction once, including on Bluetooth. A second fixed Bluetooth delay would move correctly timestamped audio out of time. An unreported delay beyond the device's output timestamp still needs hardware measurement.

`PlaybackService.makeDeck` timestamps the renderer sample. `VisualClock` waits for movement after starting or seeking, then advances the sample at the player's actual speed between renderer wakes. `LiveLevels.foreground` supplies the cover and `PlayerHere.state` with the same position as the PCM reader. The logo and bars mix both audible decks from their post-processing rings. The cover follows the foreground song's prepared `impacts.js` map so it can anticipate an attack. A trailing FFT of the mix cannot provide that lookahead and would also follow the outgoing song. The remote cover, row and logo read `Connect.remotePos()` directly. Smoothing remains on the progress display.

### Remote bars and logo on Android

The first visible drawing requests the current song independently of the cover setting. The phone shares one stream, decode and cache entry across all three drawings. It uses the library copy or home stream for a kept song and the preview reader for a plugin result. Preview analysis stays in memory. As with cover bounce, the reader skips songs longer than 20 minutes.

The offline analyser takes a trailing 1024-sample Blackman window at 22050 Hz every 1/60 s. It uses the local analyser’s bin smoothing and decibel scale. The top band ends at 11025 Hz. The cache stores eight byte means per frame (`levels60`, Base64), or 480 bytes per second before encoding. The Android worker runs `LevelFollower` once from the beginning and retains the eight heights per frame in memory. The UI interpolates at the current song position, including playback rate. Seeking requires no replay of earlier frames. A pause lets the row and mark settle, then frame requests stop.

These levels describe the source recording. The other player’s EQ, crossfade mix and output gain are outside this measurement. No level packets or desktop changes are required.

The old curve for a hard kick peaks 30 ms after the hit. The spring introduces additional lag. Measure the combined response when loading each map. Isolate its strongest kernel at time zero. From rest, integrate the spring at 4 ms steps from -300 to +300 ms with full gain and record the time of its maximum as `peakLead`. For each frame, integrate in song seconds while playing. Sample the curve separately at the end of each substep, ending at `audible + peakLead`. This is a visual adjustment only. It never enters the session, PCM reader or seek position.

## Timing check

Run `node android/tools/impacts-fixtures.mjs` to regenerate the click map with the production detector. From `android/`, run `./gradlew :app:testDebugUnitTest --tests '*AudibleClockTest' --tests '*ConnectPlaceTest' --tests '*CoverBounceTest'`. From the repository root, `node --test server/test/connect*.mjs` checks the wire rules.

`AudibleClockTest` sends a 48 kHz stereo WAV through PlaybackService, the real Media3 renderers, the PCM processors and a Robolectric AudioTrack. The output holds 600 ms of PCM and starts presenting after another 180 ms. The test checks the actual PCM writes, advances a hardware timestamp and measures cover scale every 8 ms. The network test uses 7340 ms of clock skew, a 90 ms event delay followed by a 185 ms delay, and asymmetric slow probes around a symmetric 40 ms round trip.

These are signed errors in one paired run against `4bd9847`. Positive peak error means the cover arrived late.

| Measurement | Before | With the shared clock |
| --- | ---: | ---: |
| Visual time before the head moved | +184 ms | 0 ms |
| Local peak minus click | +50 to +58 ms | -6 to +2 ms |
| Player position used in reports | -329 to -8 ms | -1 to +1 ms |
| Position in sent PUTs | -120 to 0 ms | -1 to +3 ms |
| Remote peak minus click | +144 to +240 ms | -8 to +16 ms |

The test also replays the phone's PUT bodies through the reference spring after 90 ms in transit. Peaks were within 6 ms. The regression limits are 15 ms locally and 20 ms remotely. This measures the calculated scale at frame time. It does not measure panel scanout, the physical speaker or headphones, or a running desktop build.

## Desktop handover

Done in the commit "Desktop half of the timed Connect handover". Line numbers refer to `app/app.js` there. The full and side views share the frame loop.

1. `impactsOf` (about 2982) keeps the hit map and stores `lead` from `peakLead` (2991). That is a port of the reference in `android/tools/impacts-fixtures.mjs`. A song without hits keeps `1 / W`.
2. `heardPos` (6716) is the one local audible place: `audio.currentTime` less `chain.outDelay()` times the playback rate, clamped at 0. When paused it is the playhead as it is. `outDelay` comes from `getOutputTimestamp()`, else from `outputLatency || baseLatency`. The drawing and the report both read it. The rig in `tools/connect-rig` checked the element's clock against the sound it renders. They agree within about 1 ms, through seeks and pauses, for WAV, M4A and Opus. MP3 adds its 23 ms encoder delay. No further pipeline delay was added.
3. `snapshot` (6732) sends `pos` to the millisecond with `posAt` in home ms from one sample, plus `rate` and `handoffV`. `sendReport` keeps `posAt` and `handoff` out of the mirrored session. `saveHere` still stores the same snapshot. `keepPlace` compares `heardPos` with `remotePos` of the last report every 50 ms while this computer plays as the owner, and sends the place again when they are more than 8 ms apart ([Moving music between devices](connect-handoff.md#desktop-fix-the-reported-place-follows-the-sound)).
4. `skewFrom` (6660) keeps every trip of the last minute. The fastest wins. Trips under 0 ms or over 5 s are dropped. `probeClock` and `startClock` (6676, 6687) send three `GET /api/clock` probes when the live line opens, then one every 30 s. A probe from a closed line is ignored. An older home's 404 asks for one session instead. Session GET and PUT replies count as trips. A live event only raises a lower bound until a trip has measured the clock, and never moves it after.
5. `remotePos` (6707) includes the session rate. `beatFrame` (3058) reads `remotePos()` or `heardPos()`. It samples ahead by the measured lead, runs the spring in song time (`dt * rate`, 4 ms steps, each step at its own moment) and uses wall time for the envelope. The entrance is 2.2 per second, as on Android.

Older desktop builds still use their previous spring timing and raw outbound position.
