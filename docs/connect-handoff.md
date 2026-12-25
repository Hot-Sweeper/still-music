# Moving music between devices

The two players use [the audible Connect clock](connect-clock.md). A handoff moves the same song, queue and playback rate. It does not change either device's volume setting. Each player applies the overlap gain on top of its own listening level.

## The wire

A player able to take either side of the fade sends `handoffV: 1` on its normal reports. Home keeps that capability with the owner. An older owner or home uses the previous claim on first sound and short fade. A paused move uses `transfer` with value 0 and an immediate paused claim at the held position. It never starts either output.

A playing move has a proposed time and then an accepted time. Only the accepted claim schedules gain. The following object travels as `handoff` beside the command or claim fields.

```json
{"id":"move-2345","from":"studio-01","run":"desk-run","at":1800000000600,"pos":42.48}
```

* `id` identifies this move. Use a UUID for a move initiated at the receiver.
* `from` and `run` identify the source session owner. Use an empty string for a source without a run.
* `at` is T in home Unix milliseconds. `pos` is the song second that both outputs must present at T, rounded to the millisecond. The example starts from 42 seconds and advances for 600 ms at 0.8 speed.
* The ordinary outer `pos` and `posAt` always describe the actual position when sampled. This lets remote screens continue to run even before T.

1. The source sends a full report first. Once that leaves, send the usual `POST /api/command` with `action: "transfer"`, the destination and value 1. Home adds the current owner's projected position 600 ms ahead to the delivered command. A third device can request the same move. The source plays on at full gain.
2. The receiver preloads silently. If it picked itself, or will miss the proposal, send `action: "handoff"` with `to` and `run` set to the source, `from` set to the receiver and a revised `handoff` for the same move. Home checks ownership and computes the correct position at the new time. This notice never changes the session or the gain. No claim within 4.5 seconds leaves the music where it was.
3. Run the new output muted at the source rate. Wait for the output position to advance steadily with enough buffered audio to cover the delay and fade. Measure the error against the source clock. Reposition while muted and recheck until the error is at most 12 ms. Never seek during the audible overlap. Android uses a repeatable seek point on a 100 ms boundary and a fresh renderer sample after the seek settles. Its first 80 ms latency estimate is corrected by the measured error divided by the rate.
4. Choose T once aligned. Android uses the elapsed preparation time plus twice the fastest recent round trip, clamped to 400 through 800 ms in the future. Project the source to T with its actual rate. Send the full `PUT /api/session` with `claim: true`, `playing: true`, `handoffV: 1`, the current measured position and time, rate and final `handoff`. Keep the receiving output muted until confirmation.
5. The home checks the source, run, song, speed, playing state and both projections. Each must agree with the plan within 20 ms. T must be 100 through 1200 ms ahead at arrival and the song must have room for the overlap. A 409 leaves the source playing. Revise and measure again while the move is current. Cancel if the song or owner changes. A successful response and the live `session` event each carry the accepted `handoff` at the top level, beside `session` on the event. Apply it once even if both arrive. Home never saves a fade in the session.
6. Both players compute progress from the shared clock, including when a callback arrives late. Keep the receiver silent and the source at its current level until T. Pause the source only after T plus 1200 ms. Restore its normal volume for the next local play.

```js
const k = Math.max(0, Math.min(1, (homeNowMs - handoff.at) / 1200));
const incomingGain = Math.sin(k * Math.PI / 2);
const outgoingGain = Math.cos(k * Math.PI / 2);
```

## Desktop handover

Done on the desktop in the commit "Desktop half of the timed Connect handover". Line numbers refer to that commit. The desktop sends `handoffV: 1` once its sound chain is built (`snapshot`, `app/app.js` 6732), because both gain paths live there.

* Receiving (`takeHere` 6987, `moveHere` 7059, `moveError` 7041). A transfer passes the home's proposal into `takeHere` (7253). A session that plays with `handoffV: 1` starts a timed move, whatever its speed: the song goes on here at the speed it has there (`holdRate`), leads and the 12 ms count in real time, and the claim names that rate. Any other session keeps the previous start: play, catch up 300 ms, claim once heard. The song starts muted through `chain.play({ hold: true })`. A start picked on the desktop, or one that will miss the proposal, sends the `handoff` advice first. `moveError` takes the median of 11 samples of the heard place against `remotePos` over about 130 ms, and refuses a sample unless the output runs at its speed. Above 12 ms it seeks while muted and learns how long a seek takes. T is 400 to 800 ms ahead (250 ms plus twice the fastest trip). The claim goes through `sendReport` (6771) with the plan. A 409 measures again until `HAND_WAIT` (4.5 s) runs out. The music then stays where it was. The `playing` handler sends no plain claim while a move is under way (7338).
* Applying (`takeHandoff` 7115). The PUT reply and the live `session` event both call it. The first one wins, by plan id. The receiver schedules sin from T. A source named by `from` and `run` schedules cos from T (`takeSession` 6886), then pauses 60 ms after T + 1.2 s. It does not pause if the music is already on its way back. A revision command alone returns at once (7255). A claim without a plan fades the source as before.
* Gain (`app/chain.js`). `hand` is its own GainNode between the Play/Pause fade and the analyser (619, 626). `hand(dir, at, dur)` (1005) holds, then runs a 129-point curve on the audio clock, so a hidden window keeps it. A late start begins at the share already gone. `play({ hold })` (955) mutes a start and leaves the soft Play ramp off it. Any other play brings the gain back to 1, so the next local play after a fade out is at its usual level. `heardAt` (1030) maps `performance.now()` to the context time heard then from `getOutputTimestamp()`. Without one it takes the reported output delay off once. `outDelay` (1037) is the same delay seen from now.
* Source. "Play on" sends a full report before `transfer` (7273).

The desktop measured its seek lead to be about 0 ms. The element's clock waits while it seeks or starts. A start from a paused, loaded song is usually in time at the first measure.

### Desktop measurements

`tools/connect-rig/both-ways.mjs` and `other-paths.mjs` start a throwaway home on a free port, with its data in `/dev/shm`. They also start a hidden desktop copy with its own profile, `PULSE_SINK=agent-muted` and xvfb, plus an ideal scripted phone on the same machine. The test song is a 48 kHz WAV with seeded white noise on the left and a 1 kHz pilot on the right. An AudioWorklet records the desktop's output after the handover gain by exact context frame. `getOutputTimestamp()` dates each frame. Cross-correlating the noise against the source finds the desktop's place. The pilot gives its level. Both are compared every 4 ms with the phone's ideal curve and place on the home clock.

| Run (final code) | Tap or click to accepted claim | Level | Desktop place minus phone |
| --- | ---: | ---: | ---: |
| Phone to desktop, sound chain already running (3 moves) | 294 ms | -0.007 to +0.031 dB | -1.0 to +6.2 ms |
| Phone to desktop, first play since start (4 moves, level on 3) | 275 to 640 ms | -0.077 to 0 dB | -11.8 to -3.7 ms |
| This computer picked on the desktop (first play) | about 470 ms | -0.063 to 0 dB | -6.4 to -3.1 ms |
| Desktop to phone, from its menu (7 moves) | about 320 ms | -0.066 to +0.046 dB | -7.6 to +6.5 ms |

Desktop to phone shows how far the desktop's reported place is from its real output. The phone's place there is the desktop's own report projected by the home. Before the fade in, the receiving desktop stayed at 0. After T + 1.2 s the source was paused. A revision command alone left the desktop playing. An older phone's plain claim still faded the desktop within 950 ms. A move from an older phone still claimed without a plan.

These are the limits of the rig. The muted test sink's output timestamp jumps 10 to 15 ms every few seconds and drifts by about 40 ms over a new context's first 4 s. The cold rows carry most of that. The home and both players share one clock, so the skew was 0. The probes ran but no skew was simulated. The rig measures the Web Audio output up to the reported output timestamp. It does not measure speakers, Bluetooth, or a real phone. Those still need a device check.

## Measuring the overlap

Run `node --test server/test/connect*.mjs` and from `android/` run `./gradlew :app:testDebugUnitTest --tests '*ConnectFadeTest' --tests '*ConnectHandoffTest'`. The live tests use a throwaway home via `android/tools/connect-check.sh`.

`ConnectFadeTest` plays a 48 kHz stereo WAV through PlaybackService, Media3, the phone's processors and a simulated AudioTrack. The left sample encodes its original millisecond. The output holds 600 ms and starts 180 ms late. The scripted desktop in `android/tools/connect-desktop.mjs --handoff` has 127 ms of output delay and receives the plan after 113 ms. The clocks differ by 7340 ms. A round trip moves the same song to the phone and back. The test compares the actual presented time codes every 8 ms during the overlap and checks total power before, during and after it.

The level metric is `10 * log10(phoneGain² + desktopGain²)` relative to one normalized output. The limits are ±1.5 dB and ±20 ms. This measures the equal-power mix across separate outputs. Physical loudness also depends on the volume settings, speaker placement and phase at the listener. Bluetooth latency hidden from the output timestamp and a real desktop build need a device check.

The final round trip sampled 150 points per direction. Receiving on the phone ranged from -0.046 to 0.000 dB, sending from 0.000 to +0.045 dB. The largest position difference was 0 ms in that run and 4 ms across the passing runs. A separate slow-start test delayed the decoder by 1100 ms and output by 240 ms. The revision left the source in place until the new plan was accepted. A stalled output never claimed.

## Findings 2026-12-16

The first **This phone** tap soon after the desktop starts playing can put the phone about 45 to 50 ms ahead. The power stays steady, but the two outputs can play different parts of a beat. This exceeded the 20 ms limit with both clock offsets. The later timed phone taps and the timed transfers sent from the desktop stayed within 14 ms.

### Desktop follow-up

Reproduced with the desktop at `0a731d6` and Android at `471a2cb` (the merged device picker and faster starts). The desktop files are identical in both commits. Start on the phone, send to a cold desktop, then pick **This phone** about 2.5 seconds after the fade starts.

* With the phone clock 7340 ms ahead, the desktop played 31.75 to 39.68 ms behind the accepted position. The phone played 4 to 5 ms ahead of it. The largest separation was 44.68 ms. With the phone clock 4200 ms behind, those numbers were 31.20 to 38.78 ms behind, 10 to 11 ms ahead and 49.78 ms apart. Android's residual clock error was 0 and +2 ms respectively.
* The phone projected the desktop's last position report, sampled 3138 and 2930 ms before those taps. The new plans agreed with that projection within 1 ms. During desktop startup the muted sink's mapping from context time to output time shifted by about 40 ms. See `app/chain.js:1030` and `:1037` for the output timestamp, and `app/app.js:6716` and `:6732` for the reported position. The early claim in `moveHere` at `app/app.js:7094` predates most of this drift.
* At `app/app.js:7255` the desktop returns on `handoff` advice. The regular report timer at `app/app.js:7347` runs every 10 seconds. There was no intervening position update on either early return. The desktop menu at `app/app.js:7273` forces a fresh report. Two separate cold starts with that menu as the first return corrected the projected position by 34 and 35 ms. The largest separations fell to 8.74 and 13.09 ms.
* A desktop fix to test is to refresh the audible position on valid advice while still playing as the named owner. Keep gain unchanged until the accepted claim. Also check the first seconds of a new output context. One cold desktop start in the controls reached 20.04 ms, at the limit of measurement precision. The rig cannot distinguish physical output drift from drift in the sink's timestamp.

### Paired runs

Each row is one move, in order within a run. D means desktop and P means phone. Times are milliseconds. **First** starts at the device selection and ends at the first nonzero sample on the destination. **Overlap** runs from that sample until the source goes silent. **Level** is the range of summed power through the overlap in dB. **D minus P** is the range of simultaneous song positions in ms. A negative value means the desktop is behind. **Outside** gives the early start and late end in ms beyond the planned interval, in that order. Zero means neither. These are small edge gains. Outside the planned interval the quieter output stayed below 5% gain. No additional overlap followed the fallback.

**Android at `471a2cb`.** A and B are full runs. C and D start fresh and use the desktop menu for the first return. The phone picker opens before the tap. The first phone returns used 324 and 326 ms of lead in A and B, as calculated by `Connect.kt:1105`. The desktop used 400 ms.

| Run | Phone clock | Move | Picked on | First | Overlap | Level | D minus P | Gap | Outside |
| --- | ---: | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| A1 | +7340 | P to D | P | 1157 | 1202 | -0.06 to +0.06 | -17.89 to -3.54 | 0 | 0.0 / 5.0 |
| A2 | +7340 | D to P | P | 598 | 1181 | -0.13 to 0 | -44.68 to -35.75 | 0 | 0 |
| A3 | +7340 | P to D | D | 696 | 1210 | 0 to +0.13 | +0.47 to +6.10 | 0 | 8.2 / 2.0 |
| A4 | +7340 | D to P | D | 1272 | 1185 | -0.08 to 0 | -4.02 to -1.70 | 0 | 0.0 / 1.5 |
| A5 | +7340 | P to D | P | 931 | 1203 | 0 to +0.09 | -0.73 to +1.84 | 0 | 0.0 / 3.0 |
| A6 | +7340 | D to P | P | 894 | 1193 | -0.13 to 0 | +8.75 to +10.00 | 0 | 0 |
| A7 | +7340 | P to D | P | 867 | 1199 | -0.01 to +0.07 | -4.87 to -3.38 | 0 | 0.0 / 2.0 |
| A8 | +7340 | D to P (fallback) | D | 540 | 585 | -0.07 to +2.48 | +60.74 to +61.78 | 0 | no plan |
| B1 | -4200 | P to D | P | 1160 | 1199 | -0.07 to +0.04 | -19.60 to -5.91 | 0 | 0.0 / 2.0 |
| B2 | -4200 | D to P | P | 595 | 1184 | -0.11 to +0.01 | -49.78 to -41.20 | 0 | 0.0 / 0.5 |
| B3 | -4200 | P to D | D | 701 | 1207 | 0 to +0.11 | -0.06 to +5.13 | 0 | 8.5 / 0.0 |
| B4 | -4200 | D to P | D | 1186 | 1203 | -0.07 to +0.02 | +3.97 to +6.12 | 0 | 1.0 / 2.3 |
| B5 | -4200 | P to D | P | 1014 | 1202 | -0.01 to +0.08 | -4.19 to -1.87 | 0 | 0.5 / 2.0 |
| B6 | -4200 | D to P | P | 905 | 1181 | -0.12 to 0 | +0.88 to +2.05 | 0 | 0 |
| B7 | -4200 | P to D | P | 906 | 1197 | -0.03 to +0.06 | -6.34 to -4.97 | 0 | 0 |
| B8 | -4200 | D to P (fallback) | D | 519 | 541 | -0.72 to +1.98 | +51.21 to +51.24 | 0 | no plan |
| C1 | +7340 | P to D | P | 1096 | 1200 | -0.06 to +0.06 | -20.04 to -6.29 | 0 | 0.0 / 3.0 |
| C2 | +7340 | D to P | D | 1077 | 1183 | -0.13 to 0 | -0.12 to +8.74 | 0 | 0 |
| D1 | -4200 | P to D | P | 1267 | 1200 | -0.07 to +0.04 | -19.82 to -4.36 | 0 | 0.0 / 3.0 |
| D2 | -4200 | D to P | D | 1241 | 1175 | -0.07 to +0.03 | -3.91 to +13.09 | 0 | 0 |

**Fallback.** For A8 and B8 the relay set the desktop's outgoing `handoffV` to 0 before its menu sent the transfer. Omitting that key on a patch would leave version 1 on the session. Home sent no plan and the phone made an ordinary playing claim. The phone began its 350 ms fade on output movement. The desktop began its own 350 ms fade on receipt of the claim (`app/app.js:6888`, `:6984`). Both outputs were audible for 585 and 541 ms, peaking at +2.48 and +1.98 dB. The phone trailed by up to 62 and 51 ms. The compatibility path at `Connect.kt:1384` only repeats a seek for lag above 300 ms. It keeps playing through a move but cannot synchronize the two ramps.

**Earlier baseline at `0a731d6` on both sides.** E and F used the same live pair before the new phone picker arrived, calling `Connect.playOn` directly. The initial probes used 180, 30 and 110 ms of delay. The desktop's second set after reload used 200, 70 and 75 ms. The notable fallback issue in F6 was an accepted claim 63 ms before first output. First gain was about 0.61 on both older starts, versus 0.067 on A8 and B8 after the Android changes. The newer implementation waits for output movement at `PlaybackService.kt:1223`.

| Run | Phone clock | Move | Picked on | First | Overlap | Level | D minus P | Gap | Outside |
| --- | ---: | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| E1 | +7340 | P to D | P | 1093 | 1199 | -0.07 to +0.05 | -21.24 to -6.73 | 0 | 0.0 / 3.0 |
| E2 | +7340 | D to P | P | 1301 | 1203 | -0.09 to +0.01 | -52.13 to -42.92 | 0 | 0.0 / 5.0 |
| E3 | +7340 | P to D | D | 686 | 1211 | 0 to +0.12 | -0.52 to +5.28 | 0 | 7.8 / 3.0 |
| E4 | +7340 | D to P | D | 1591 | 1202 | -0.08 to 0 | -8.94 to -6.75 | 0 | 0.0 / 2.7 |
| E5 | +7340 | P to D | P | 990 | 1201 | 0 to +0.09 | -1.57 to +0.97 | 0 | 0.0 / 2.0 |
| E6 | +7340 | D to P (fallback) | D | 468 | 511 | 0 to +2.76 | +111.86 to +113.06 | 0 | no plan |
| F1 | -4200 | P to D | P | 1256 | 1199 | -0.07 to +0.05 | -6.17 to +10.78 | 0 | 0.0 / 2.0 |
| F2 | -4200 | D to P | P | 1848 | 1193 | -0.14 to +0.04 | -28.25 to -9.75 | unknown* | 0 |
| F3 | -4200 | P to D | D | 693 | 1202 | -0.01 to +0.15 | -3.30 to +11.57 | 0 | 0.0 / 3.0 |
| F4 | -4200 | D to P | D | 2129 | 1178 | -0.13 to 0 | -5.82 to +2.21 | 0 | 0 |
| F5 | -4200 | P to D | P | 805 | 1203 | -0.01 to +0.08 | -3.36 to +0.85 | 0 | 0.6 / 2.0 |
| F6 | -4200 | D to P (fallback) | D | 443 | 419 | -0.80 to +2.06 | +70.43 to +71.44 | 0 | no plan |

\* F2 had a missing 128-frame block (2.67 ms) 1075 ms before the overlap, while the desktop was still the only audible device. The recording cannot establish silence or continuous playback for that block. No other move showed a gap in the captured interval.

### How to repeat

Use a fresh private directory in RAM for `STILL_CONNECT_PAIR`, shared by the two processes below. Keep the rig isolated from any existing home and profile. Run the Node process in the hidden KWin workspace with `STILL_RIG_WAYLAND=1`, `PULSE_SINK=agent-muted`, a private `STILL_RIG_ROOT` on the AI Drive and a short socket-capable `TMPDIR` in RAM. Set `STILL_RIG_ELECTRON` to an installed Electron executable if the worktree has no desktop dependencies. The measurements used Electron 45.2.0. The optional embedding worker had no model package in this checkout.

1. From the repository root run `node tools/connect-rig/pair.mjs` with `STILL_PAIR_SHIFT=7340` or `-4200`. Set `STILL_PAIR_CONTROL=1` for the two-move control. The rig starts an isolated loopback home and waits for the phone.
2. With the Android test environment and a private build directory, hold the Android Gradle lock and run `./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx3500m :app:testDebugUnitTest --tests '*ConnectPairTest' --rerun` in `android/`. The test skips without the shared directory. The Node process prints the measurements and exits nonzero on a failed timed move. Remove the private directories when both processes finish.

Both clients use real HTTP requests and live lines. The relays add 30 to 200 ms round trips, including asymmetric slower trips, and 15 to 100 ms event delays in order. The fastest programmed probe is symmetric. Android's Connect clock is shifted for all requests, events and gain scheduling. Measurement timestamps stay on the unshifted host clock. The setup waits for discovery and a clock estimate within 10 ms before starting the song.

Both players use the same local 48 kHz WAV. The desktop plays it from the test home. Android reads a local copy through PlaybackService and Media3, with a 600 ms simulated AudioTrack buffer and 180 ms startup delay. One left sample per millisecond carries the time code. The other samples retain the noise for desktop cross-correlation. The right channel carries the 1 kHz pilot. The worklet dates desktop frames with the local median output timestamp. The phone logs the presented code and player volume about every 2 ms.

The rig checks silence in 1 ms blocks and compares normalized power every 4 ms with a 10 ms desktop RMS window. Position requires at least 5% gain on both sides. On the fallback the initial 24 ms of scaled PCM markers are excluded from position only. The observation continues through 500 ms after the scheduled fade. These are software output estimates. Physical speakers, Bluetooth and a real handset remain unmeasured.

### Recheck against ff8b4f0 (2026-12-16)

**This phone, early** exceeded the 20 ms limit once in three tries. At +7340 ms the worst mismatch was 224.37 ms (G2), then 18.16 ms on repeat (K2). K2 still failed because first sound came 65 ms after the planned start, beyond the 30 ms tolerance. At -4200 ms the mismatch was 15.41 ms (H2). The desktop-menu controls reached 6.14 ms (I2) and 8.75 ms (J2).

Both clients ran at `ff8b4f0` with Electron 45.2.0 and the simulated Android output described above. G and H are full runs. I and J use the desktop menu for the first return. K repeats G with `STILL_PAIR_TRACE=1`. The table uses the [paired run definitions](#paired-runs).

| Run | Phone clock | Move | Picked on | First | Overlap | Level | D minus P | Gap | Outside |
| --- | ---: | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| G1 | +7340 | P to D | P | 1413 | 1200 | -0.07 to +0.05 | -20.23 to -5.98 | 0 | 0.0 / 4.0 |
| G2 | +7340 | D to P | P | 1131 | 1202 | -0.04 to +0.06 | -224.37 to -206.32 | 0 | 0.0 / 20.5 |
| G3 | +7340 | P to D | D | 696 | 1199 | -0.05 to +0.09 | -16.61 to -2.58 | 0 | 0.0 / 2.0 |
| G4 | +7340 | D to P | D | 1117 | 1191 | -0.15 to 0 | +7.06 to +12.72 | 0 | 0 |
| G5 | +7340 | P to D | P | 824 | 1202 | 0 to +0.12 | +3.03 to +5.84 | 0 | 1.0 / 1.0 |
| G6 | +7340 | D to P | P | 999 | 1183 | -0.10 to 0 | +5.47 to +7.01 | 0 | 0 |
| G7 | +7340 | P to D | P | 942 | 1193 | -0.14 to +0.01 | -40.08 to -14.66 | 0 | 0.0 / 1.0 |
| G8 | +7340 | D to P (fallback) | D | 543 | 497 | -1.87 to +1.30 | +98.46 to +101.61 | 0 | no plan |
| H1 | -4200 | P to D | P | 1315 | 1200 | -0.06 to +0.05 | -18.71 to -5.31 | 0 | 0.0 / 3.0 |
| H2 | -4200 | D to P | P | 1141 | 1175 | -0.06 to +0.03 | -0.61 to +15.41 | 0 | 0 |
| H3 | -4200 | P to D | D | 703 | 1200 | -0.05 to +0.05 | -15.72 to -5.48 | 0 | 0.0 / 3.0 |
| H4 | -4200 | D to P | D | 1087 | 1189 | -0.16 to 0 | -7.48 to +8.02 | 0 | 0 |
| H5 | -4200 | P to D | P | 848 | 1201 | 0 to +0.15 | -3.61 to +8.74 | 0 | 0.0 / 2.0 |
| H6 | -4200 | D to P | P | 1175 | 1194 | -0.08 to 0 | -4.05 to +2.28 | 0 | 0 |
| H7 | -4200 | P to D | P | 973 | 1201 | -0.01 to +0.08 | -5.06 to -1.51 | 0 | 0.0 / 1.0 |
| H8 | -4200 | D to P (fallback) | D | 524 | 449 | -3.46 to +0.78 | +18.50 to +18.54 | 0 | no plan |
| I1 | +7340 | P to D | P | 1149 | 1200 | -0.06 to +0.06 | -17.18 to -3.67 | 0 | 0.0 / 3.0 |
| I2 | +7340 | D to P | D | 1166 | 1207 | -0.07 to +0.03 | -3.21 to +6.14 | 0 | 0.0 / 9.2 |
| J1 | -4200 | P to D | P | 1310 | 1199 | -0.07 to +0.05 | -20.49 to -5.88 | 0 | 0.0 / 2.0 |
| J2 | -4200 | D to P | D | 1334 | 1189 | -0.16 to +0.01 | -8.75 to +8.08 | 0 | 0 |
| K1 | +7340 | P to D | P | 1488 | 1200 | -0.08 to +0.04 | -21.23 to -6.46 | 0 | 0.0 / 5.0 |
| K2 | +7340 | D to P | P | 1185 | 1154 | -0.04 to +0.06 | -0.89 to +18.16 | 0 | 0.0 / 19.5 |
| K3 | +7340 | P to D | D | 707 | 1203 | -0.02 to +0.10 | -7.29 to +1.39 | 0 | 0.0 / 4.0 |
| K4 | +7340 | D to P | D | 1231 | 1189 | -0.07 to +0.02 | +4.07 to +9.80 | 0 | 0.0 / 5.9 |
| K5 | +7340 | P to D | P | 848 | 1201 | -0.02 to +0.07 | +7.84 to +11.16 | 0 | 0.0 / 2.0 |
| K6 | +7340 | D to P | P | 595 | 1181 | -0.09 to +0.01 | +3.46 to +10.94 | 0 | 0 |
| K7 | +7340 | P to D | P | 954 | 1202 | -0.02 to +0.11 | -4.37 to +0.65 | 0 | 0.7 / 1.0 |
| K8 | +7340 | D to P (fallback) | D | 548 | 446 | -3.59 to +0.66 | +14.03 to +15.04 | 0 | no plan |

In G2 and H2 the home accepted fresh desktop positions sampled 61 and 146 ms after the tap. They moved the projected position back by 35 and 36 ms. Both phone claims were within 3 ms of the updated projection. In G2 the desktop's next report, sampled 786 ms after the refresh, was already 180 ms behind that projection. The home rejected it after the phone claimed playback (HTTP 409). During the overlap the desktop measured 200.65 to 218.37 ms behind the plan and the phone 5 to 6 ms ahead. The phone's residual clock error was zero. The recording cannot establish why the desktop fell behind.

On the repeat (K2), the refresh moved the projection back by 33 ms and the phone claimed within 1 ms of it. The next desktop report was 17 ms ahead of that projection. The trace showed no missing desktop blocks on this return.

**Other moves.** Three cold desktop starts crossed 20 ms (G1, J1 and K1), as did one later phone-to-desktop move (G7, 40.08 ms). The warm **This phone** returns stayed within 10.94 ms. Overall, 19 of 25 timed moves passed every rig check. Peak level deviation was 0.16 dB on timed moves and 3.59 dB on the three untimed fallbacks. The rig found no gaps or unknown intervals in any of the 28 moves.

#### Desktop fix: the reported place follows the sound

**Cause.** The home projects the desktop's place from its last report, and the phone lines up with that projection. The desktop sent a new report only after an event (seek, pause, new song, advice) or every 10 s. Its sound can leave the projection with no event at all, in two ways.

* A new output settles over its first seconds. In the rig, `ctx.currentTime` keeps time with the wall clock (slope 1.000), but the output timestamp's presented time runs at 0.989 to 0.999 while `outputLatency` climbs from 44 to 84 ms. Over the 2.9 s from the desktop's claim to an early tap, the claim's projection ended 32 to 36 ms ahead of the sound. `heardPos` itself stayed within about 1 ms of the recorded sound at every instant, and the element fed the graph in step with its `currentTime` (0 to 1 ms apart). So the place was right when sampled and went stale afterwards. This is what the fresh answer to advice corrected in ac12b40. It also explains the later first sound: Android picked its seek target from the stale projection, the fresh report moved it about 35 ms, past the 12 ms check in `primeAt` (`Connect.kt`), and the phone lined up a second time.
* The output's delay grows at once and stays longer. In G2 the desktop's next report was 180 ms behind and the overlap 200 to 218 ms behind, with no silent frames in the context. That report went out only because Android repeats its advice 100 ms before the advised time while it is still lining up. Holding the audio thread for 200, 600 or 1500 ms (a busy AudioWorklet) left no lasting shift, because Chrome catches up. Making the output timestamp 200 ms older for good, 150 ms after the tap, reproduces G2's signature: the advice answer is right, nothing else goes out, and the overlap is 203 to 207 ms behind (2 of 2 runs). The muted sink's real cause in G2 is unknown. A sink that renegotiates its buffer or quantum would look the same.

**Fix.** `keepPlace` (`app/app.js`) runs every 50 ms while this computer plays as the owner. When the heard place is more than 8 ms from the home's projection of the last report, it sends the place fresh: at most every 100 ms, never two at a time, never a seek, a gain change or a claim. Replayed over a new output's first 30 s in the rig, it sends 10 reports, the last one 10 s in.

**Measured.** `tools/connect-rig/early.mjs` reproduces the early case without Android: the ideal phone sends the music to a freshly reloaded desktop, then 2.5 s after the fade it sends advice, takes 350 ms to line up, and claims from the session it holds. `JUMP=200` adds the lasting delay jump.

| Early **This phone**, desktop only | Before | After |
| --- | ---: | ---: |
| Projection moved by the advice answer (3 runs each) | -32 to -36 ms | -5 to 0 ms |
| Overlap, desktop minus plan | -6.6 to -3.6 ms | -5.6 to -2.7 ms |
| Overlap with a 200 ms jump at tap + 150 ms | -207.1 to -203.0 ms | -6.2 to -2.2 ms |
| Overlap with a 200 ms jump at tap + 250 ms | | -3.5 to +1.1 ms |

With the jump the fresh report goes out 10 to 30 ms after it, and the scripted phone claims from the corrected place. A jump after the home has accepted a claim cannot be corrected: the plan is fixed and the overlap is audible.

Paired runs on `88f2f3f` plus this fix (the Android code is as in `ff8b4f0`), A and C at +7340 and B at -4200, eight moves each:

| Move | A | B | C | Recheck (G, H, K) |
| --- | ---: | ---: | ---: | ---: |
| Early **This phone**, D minus P | +3.85 to +12.62 | +1.46 to +10.39 | +0.71 to +8.53 | -224.37, +15.41, +18.16 at most |
| First sound | 863 | 862 | 870 | 1131, 1141, 1185 |
| Projection moved by the advice answer | -6 | -5 | -3 | -35, -36, -33 |
| Cold P to D, D minus P | -19.69 to -5.92 | -19.14 to -5.81 | -19.24 to -6.39 | -20.23, -18.71, -21.23 at worst |
| Warm P to D (G7 slot) | -3.76 to +1.07 | -4.32 to -0.46 | -6.62 to -1.66 | -40.08, -5.06, -4.37 at worst |

All 21 timed moves passed every rig check, against 19 of 25 in the recheck. Peak level deviation was 0.13 dB. `both-ways.mjs` (3 rounds) gave phone to desktop -7.9 to +4.1 ms and desktop to phone -6.3 to +5.3 ms, level within 0.08 dB. `other-paths.mjs` behaved as on `88f2f3f` on every path.

**Still open.** A cold desktop receiving from the phone still ends about 19 ms behind. Its own output timestamp keeps slipping 10 to 30 ms a second during that first overlap, and a report cannot move sound already heard. The rig cannot tell whether the slip is physical or only the muted sink's timestamp. G7's 40 ms did not recur in three runs and left no trace, so its cause is unknown. A delay jump during an overlap would look like it.

### Recheck against 277a46f (2026-12-16)

**This phone, early** passed all three times with the median of five checks. The worst mismatches were 5.41 ms (L2), 9.57 ms (M2) and 11.60 ms (N2). First sound came 908 to 930 ms after the tap, 17 to 18 ms after the planned start. The desktop menu return (O2) stayed within 5.37 ms.

Both clients ran at `277a46f` with Electron 45.2.0 and the simulated Android output described above. L, M and N are full runs. O is the two-move control. N and O used `STILL_PAIR_TRACE=1`. Times follow the [paired run definitions](#paired-runs). **Offset** is first sound minus the planned start in ms. Positive means late.

| Run | Phone clock | Move | Picked on | First | Offset | D minus P | Result |
| --- | ---: | --- | --- | ---: | ---: | ---: | --- |
| L1 | +7340 | P to D | P | 1211.43 | +3.43 | -20.12 to -5.44 | **Fail** |
| L2 | +7340 | D to P | P | 930 | +18.00 | -5.41 to +3.39 | Pass |
| L3 | +7340 | P to D | D | 679.91 | -9.09 | +0.70 to +6.55 | Pass |
| L4 | +7340 | D to P | D | 764 | +16.00 | -4.51 to -2.96 | Pass |
| L5 | +7340 | P to D | P | 968.05 | +0.05 | -1.63 to -0.10 | Pass |
| L6 | +7340 | D to P | P | 908 | +17.00 | +4.63 to +10.95 | Pass |
| L7 | +7340 | P to D | P | 936.44 | -0.56 | -5.21 to -0.27 | Pass |
| L8 | +7340 | D to P (fallback) | D | 379 | no plan | +75.34 to +76.35 | Untimed |
| M1 | -4200 | P to D | P | 1247.55 | +3.55 | -19.15 to -4.95 | Pass |
| M2 | -4200 | D to P | P | 908 | +17.00 | -9.57 to -0.15 | Pass |
| M3 | -4200 | P to D | D | 690.28 | +1.28 | +4.61 to +8.88 | Pass |
| M4 | -4200 | D to P | D | 761 | +17.00 | +0.78 to +2.93 | Pass |
| M5 | -4200 | P to D | P | 966.16 | +0.16 | -3.35 to -2.02 | Pass |
| M6 | -4200 | D to P | P | 909 | +16.00 | +5.17 to +10.31 | Pass |
| M7 | -4200 | P to D | P | 1025.55 | +0.55 | -5.23 to -1.27 | Pass |
| M8 | -4200 | D to P (fallback) | D | 355 | no plan | +44.34 to +45.36 | Untimed |
| N1 | +7340 | P to D | P | 1122.18 | +3.18 | -21.48 to -7.46 | **Fail** |
| N2 | +7340 | D to P | P | 923 | +17.00 | +3.47 to +11.60 | Pass |
| N3 | +7340 | P to D | D | 692.37 | +0.37 | +3.30 to +8.67 | Pass |
| N4 | +7340 | D to P | D | 1172 | +2.00 | -9.20 to -6.97 | Pass |
| N5 | +7340 | P to D | P | 1009.52 | +0.52 | -0.51 to +1.04 | Pass |
| N6 | +7340 | D to P | P | 892 | +2.00 | +3.94 to +10.19 | Pass |
| N7 | +7340 | P to D | P | 903.67 | +3.67 | -4.24 to -3.14 | Pass |
| N8 | +7340 | D to P (fallback) | D | 529 | no plan | +101.32 to +102.34 | Untimed |
| O1 | +7340 | P to D | P | 1255.94 | +3.94 | -20.09 to -5.20 | **Fail** |
| O2 | +7340 | D to P | D | 1125 | +16.00 | -4.00 to +5.37 | Pass |

**Cold desktop starts** accounted for all three failures. The worst lag ranged from 19.15 to 21.48 ms across the four starts. All three starts at +7340 ms exceeded the 20 ms limit. At the last sample with both gains at least 5%, the desktop was 18.48 ms behind plan in N1 and 18.09 ms behind in O1. The phone was 3 and 2 ms ahead, putting the outputs 21.48 and 20.09 ms apart.

Overall, 20 of 23 timed moves passed every check. Peak level deviation on timed moves was 0.13 dB. The rig found no gaps or unknown intervals in any of the 26 moves.

### The cold desktop (2026-12-16)

**Cause.** A new output on the desktop is not steady for its first 15 to 20 s. In the rig its delay climbs from about 44 to 84 ms at about 10 ms a second, drops back in steps of 10 to 15 ms, and settles near 51 ms. A silent output does the same: the climb starts when the output opens, not when sound starts. Chromium also closes an output after 30 s of silence (the rig's stream leaves `pactl list sink-inputs` and its timestamp freezes), and the next sound opens a new one, which starts the climb again. 20 s of silence did not close it. A cold receive opens its output with the move. It lines up muted within about 1 ms (`moveError`), but from the claim to the end of the fade the output's mapping moved 17.5 to 21.7 ms later, and the sound with it. A report cannot move sound already heard. `latencyHint` changes only the size of the climb (`interactive` about 17 ms at 4 ms a second, `playback` about 40 ms), not its shape.

**Fix.** `warmOutput` (`app/app.js`) checks every second. While another device with `handoffV: 1` plays, and for 2 minutes after, `chain.warm` (`app/chain.js`) opens the output and adds a constant of 1e-9 (-180 dBFS, below the last bit of a 24-bit output) straight to the destination. Chromium does not count that as silence, so the output stays open and settled until a handover lands. The handover gain, the analyser and the drawing never see it. A browser tab warms only after its first click. Gain and playback are unchanged until the accepted claim.

Aiming ahead by the measured slope was tested offline on recorded mappings and rejected. It halves the error 1 to 3 s into a new output, but sends the sound up to 28 ms early when the delay drops back at about 4 s, and a step in a settled output reads as a slope.

**Cost.** In the rig, with the CPU per process from `/proc` over 20 s: no output 0.1 to 0.3% of one core, a warm output 1.05% (0.75 to 0.8% renderer, 0.25 to 0.3% audio service), a chain built after a play and silent for 35 s 0.75 to 0.9%. One stream stays open on the sound server while warm, so the sink does not suspend. It closes about 30 s after the 2 minutes run out.

**Measured.** `tools/connect-rig/cold.mjs` reloads the desktop for every move, lets the ideal phone play for `PLAY` ms and sends the music to the desktop through a link with 70 ms each way. `NOWARM=1` turns the warm up off. `analyse.mjs` now searches wide again after a jump in the output's timestamp. It used to lose the place there and measure only the first 350 ms of a cold overlap, so the earlier desktop only cold and early rows read too small.

| Desktop only, desktop minus phone (ms) | Before (`NOWARM`) | After |
| --- | ---: | ---: |
| Phone plays 2 s first (3 moves each) | -20.04 to -5.42 | -21.00 to -7.67 |
| Phone plays 20 s first (3 moves) | | -4.65 to +0.44 |
| Phone plays 45 s first (2 and 4 moves) | -20.60 to -5.06 | -1.13 to -0.19 |
| Output mapping moved, claim to end of fade | 17.5 to 21.7 | -0.6 to +4.2 (20 s), +0.1 to +0.2 (45 s) |

Paired with Android's `ConnectPairTest` at `c9ab34c` and Electron 43.4.0 under xvfb. `STILL_PAIR_PLAY` sets how long the phone plays before the first move (default 3000 ms). The two move control kept the 45 s test song in range with 17 s of play. **Desktop** is the desktop's place minus the plan.

| Run | Phone clock | Phone plays | Move | Desktop | D minus P | Result |
| --- | ---: | ---: | --- | ---: | ---: | --- |
| P1 | +7340 | 17 s | P to D | -3.35 to -2.58 | -19.35 to -17.59 | Pass |
| P1 | +7340 | 17 s | D to P | -1.91 to +1.92 | -5.91 to -1.09 | Pass |
| P2 | -4200 | 17 s | P to D | +0.34 to +5.69 | -2.66 to +3.66 | Pass |
| P2 | -4200 | 17 s | D to P | +6.14 to +6.29 | +9.14 to +10.28 | Pass |
| P5 | +7340 | 17 s | P to D | -0.32 to +5.15 | -3.32 to +3.14 | Pass |
| P5 | +7340 | 17 s | D to P | -1.84 to +2.06 | -1.84 to +2.06 | Pass |
| P3 | +7340 | 3 s | P to D | -15.05 to -7.21 | -839.05 to -831.21 | **Fail** (phone) |
| P4 | -4200 | 3 s | P to D | -5.03 to +2.87 | -8.03 to +0.87 | Pass |

At `277a46f` the same cold move ended 18.09 and 18.48 ms behind the plan (N1, O1) and failed three times in four. In P1 the phone itself played 15 to 16 ms ahead of its own report, which had gone out at the tap; it did not recur in P5. In P3 the phone's report at the tap went out 823 ms late and 820 ms behind its own output, a stall in the test JVM. The other six timed moves of P3 and all seven of P4 passed, the early **This phone** slot within 10.52 ms. Level stayed within 0.12 dB on every timed move.

`both-ways.mjs` (3 rounds) gave -17.69 to -4.29 ms for its first move (phone 2 s), then -2.73 to +7.77 ms, and desktop to phone -2.52 to +6.73 ms. `other-paths.mjs` behaved as before. `early.mjs` with `PLAY=20000` gave -3.94 to +3.44 ms (3 rounds).

**Still open.** An output younger than about 15 s still drifts. A move onto a desktop whose output opened only seconds earlier (the phone started playing just before) ends about 20 ms behind as before, and with the fixed analysis an early **This phone** in `early.mjs` (phone 2 s) reached +18.8 to +23.7 ms in 3 of 4 rounds both with and without the warm up. In daily use the phone has played for longer, the desktop app runs from login, and the output is settled when the move comes. The rig measures the muted sink's timestamp. Real speakers, Bluetooth and other sinks are unmeasured; their first seconds may settle differently.

**Only while somebody is at the computer.** The warm output closes at once when the system says nobody is at this computer: no input for 10 minutes or locked (`powerMonitor.getSystemIdleState(600)` through `sys:idle`, asked every 5 s). So music playing on the phone elsewhere for hours does not keep a stream open, or Bluetooth headphones on this computer busy. Back at the computer, it warms again within 5 s. Where the system cannot tell (on KDE Wayland Electron 43 reports idle time 0, `active`), it counts as in use, as before (whether a lock is reported there is not tested).

### Recheck against e5be3e7 (2026-12-16)

**Cold phone to desktop** passed all three times after 17 s of phone playback. The worst mismatches were 3.98 ms (Q1), 6.32 ms (R1) and 3.77 ms (S1). With the default 3 s, the desktop fell 25.80 ms behind (T1). **This phone, early** passed twice in four tries. S2 failed on the simulated phone and T2 reached 22.94 ms.

Both clients ran at `e5be3e7` with Electron 43.4.0 on hidden KWin and the simulated Android output described above. All four runs used `STILL_PAIR_TRACE=1`. Q, R and S set `STILL_PAIR_PLAY=17000`. T left it unset. Times follow the [paired run definitions](#paired-runs). **Offset** is first sound minus the planned start in ms. Positive means late.

| Run | Phone clock | Move | Picked on | First | Offset | D minus P | Result |
| --- | ---: | --- | --- | ---: | ---: | ---: | --- |
| Q1 | +7340 | P to D | P | 1101.87 | -0.13 | -1.31 to +3.98 | Pass |
| Q2 | +7340 | D to P | P | 888 | +2.00 | +2.89 to +6.91 | Pass |
| Q3 | +7340 | P to D | D | 689.80 | -0.20 | +0.19 to +1.27 | Pass |
| Q4 | +7340 | D to P | D | 955 | +15.00 | +12.60 to +13.67 | Pass |
| Q5 | +7340 | P to D | P | 950.09 | +0.09 | -5.20 to -0.78 | Pass |
| Q6 | +7340 | D to P | P | 978 | +1.00 | -9.95 to -4.77 | Pass |
| Q7 | +7340 | P to D | P | 839.85 | -0.15 | -1.26 to +0.07 | Pass |
| Q8 | +7340 | D to P (fallback) | D | 349 | no plan | +29.61 to +29.62 | Untimed |
| R1 | -4200 | P to D | P | 1019.75 | -0.25 | -6.32 to -1.02 | Pass |
| R2 | -4200 | D to P | P | 904 | +17.00 | +4.08 to +8.82 | Pass |
| R3 | -4200 | P to D | D | 689.69 | -0.31 | +8.75 to +9.93 | Pass |
| R4 | -4200 | D to P | D | 963 | +16.00 | +7.55 to +13.13 | Pass |
| R5 | -4200 | P to D | P | 1010.74 | +3.74 | -6.39 to -5.10 | Pass |
| R6 | -4200 | D to P | P | 578 | 0.00 | -5.11 to -3.96 | Pass |
| R7 | -4200 | P to D | P | 843.62 | -0.38 | +2.20 to +3.34 | Pass |
| R8 | -4200 | D to P (fallback) | D | 389 | no plan | +10.05 to +10.11 | Untimed |
| S1 | +7340 | P to D | P | 1092.23 | +0.23 | -1.55 to +3.77 | Pass |
| S2 | +7340 | D to P | P | 592 | +17.00 | -12008.02 to -12004.26 | **Fail** |
| S3 | +7340 | P to D | D | 691.81 | -0.19 | -12001.41 to -12000.20 | **Fail** |
| S4 | +7340 | D to P | D | 1168 | +17.00 | -1.65 to +3.97 | Pass |
| S5 | +7340 | P to D | P | 804.27 | +0.27 | -3.77 to +0.45 | Pass |
| S6 | +7340 | D to P | P | 993 | +2.00 | -0.50 to +3.53 | Pass |
| S7 | +7340 | P to D | P | 947.74 | -0.26 | -0.96 to +0.45 | Pass |
| S8 | +7340 | D to P (fallback) | D | 329 | no plan | +38.06 to +38.07 | Untimed |
| T1 | +7340 | P to D | P | 860.95 | +0.95 | -25.80 to -11.50 | **Fail** |
| T2 | +7340 | D to P | P | 910 | +17.00 | +15.86 to +22.94 | **Fail** |
| T3 | +7340 | P to D | D | 693.22 | +0.22 | +11.04 to +17.54 | Pass |
| T4 | +7340 | D to P | D | 782 | +18.00 | +3.54 to +11.76 | Pass |
| T5 | +7340 | P to D | P | 928.68 | -0.32 | -2.53 to +1.54 | Pass |
| T6 | +7340 | D to P | P | 900 | +15.00 | +1.88 to +2.88 | Pass |
| T7 | +7340 | P to D | P | 985.03 | -0.97 | +0.29 to +6.06 | Pass |
| T8 | +7340 | D to P (fallback) | D | 406 | no plan | +104.98 to +105.99 | Untimed |

**Simulated phone (S2 and S3).** The phone claimed 21,555 ms in S2. One millisecond later its PCM marker read 33,556 ms. The markers ran 12,008 to 12,009 ms ahead of plan in S2 and 12,000 to 12,001 ms ahead in S3. The desktop stayed within 4.74 ms of plan. Clock error was zero and phone samples were at most 4 ms apart. The discrepancy matches the 12 s marker buffer in `PlaybackMarkTest.Speaker`. The trace cannot prove whether the buffer wrapped over unread samples. Both moves count as failures.

**Default start (T1 and T2).** In T1 the desktop fell up to 23.80 ms behind plan while the phone ran 1 to 2 ms ahead. In T2 the desktop output timestamp shifted about 16 ms earlier between the phone claim and the fade. The desktop ran 9.86 to 16.12 ms ahead of plan and the phone 6 to 7 ms behind.

Overall, 24 of 28 timed moves passed every check. Peak level deviation was 0.81 dB on timed moves. The rig found no gap or unknown interval across all 32 moves, including the four untimed fallbacks. A 2.67 ms block was missing from the desktop recording in T2 while the phone was audible.

**Simulated phone recheck (U).** A regression test reproduced S2's 33,556 ms reading instead of 21,556 ms when a fresh track inherited the previous head and accepted 13 s of PCM before playback, overwriting the first second of the ring. A separate test confirmed that resuming a paused track reset its head while retaining the queued audio. Each simulated track now keeps its own clock across pauses, resets on flush and returns `-1` for overwritten markers. With Electron 43.4.0, 17 s of phone playback and a +7340 ms clock shift, all seven timed moves passed without a 12 s jump or a gap, and the largest desktop to phone difference was 14.92 ms on U2.
