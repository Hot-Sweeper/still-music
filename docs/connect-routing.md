# Choosing where music plays

The home keeps one session. It supplies the timing and checks the owner on delivery. Each controller makes its own choice at the tap.

## Play on Android

`PickRouting` reads Android's current audio outputs when you press Play. A manual choice wins for five minutes. Choosing the computer keeps it in control while it owns the session, even if headphones connect. A correction from a toast counts as a manual choice.

* **Resume a paused computer.** Play in the app, on the lock screen, in the notification or on a headset brings the same queue and position to this phone when wired headphones, USB audio, Bluetooth audio (including LE Audio), a hearing aid or car audio is connected. The phone checks that it can load the same song before it claims playback. On speaker, Play still resumes the computer, even after a long pause.
* **Pick a new song.** Keep the [selection rule](connect-load.md). After the manual choice and personal output checks, the computer stays eligible while playing or recently paused. The 15 minute limit applies only to new selections.
* **Connect headphones while the computer plays.** Keep playing there. Show “AirPods connected” with “Continue here” (“AirPods verbunden”, “Hier weiterhören”), using the output name from Android when available. The notification output chip keeps showing the computer in the background. The service treats devices present at startup as already connected.
* **Press the headset button.** For the first minute after a new output appears, a headset hook, Play or Play/Pause media key can accept the offer, even after the toast leaves. Android can send a virtual Bluetooth key without a device name. In that case the phone uses the latest connection and checks that it is still present. An ordinary Pause in the app or notification stays a pause.
* **Move the session.** The offer and headset button use the existing handoff, including the timed overlap when supported. On success “Playing on this phone” offers “Play on Studio” (“Läuft auf diesem Handy”, “Auf Studio abspielen”). The action uses the actual previous player. Disconnecting during preparation cancels the move. During local playback Android's becoming noisy event pauses the phone and leaves the session there.

## Desktop handover

No desktop or home change is needed for phone headphone controls. Continue to report the session's song, position and queue and honor the existing handoff and claim. The following desktop guidance covers new selections only.

## Optional input from a computer

Add `idle` to the owner's `PUT /api/session` in `snapshot` in `app/app.js`. It is a nonnegative integer in seconds since local input. In Electron, expose just the seconds from `powerMonitor.getSystemIdleTime()` through the existing desktop bridge. When a lock or away signal is available, report at least 900 while locked or away. Report the actual value again after unlock or input. Omit the field where unavailable. Do not send input details.

For example, a pause after 42 seconds without input can include this subset of the report.

```json
{"playing":false,"idle":42}
```

Include the value on pause, on a full report and when crossing the 900 second boundary in either direction while paused. Use a forced report on that change, since the current signature can suppress an otherwise identical report. There is no need to send a report each second. Missing fields on short reports preserve the current reading. Explicit null clears it. A different player or run starts with no idle reading.

The home adds `pausedAt` in milliseconds on its clock when the player pauses and clears it on resume. A paused volume or position update leaves it alone. Compare it to `homeNow()`. For an older home, remember the first paused `at` for that owner until it plays or changes. A disconnected player cannot receive a selection, even if a transport control still shows it briefly.

## New selections from desktop

1. Apply this only to a new queue from a row, Home tile, list, search, radio or Freeplay. Leave resume, media keys, skips, transfers and received commands alone. An incoming `load` must never be routed back.
2. Keep a manual choice for five minutes on the controller. An explicit local choice keeps this computer. An explicit remote choice wins while that device is the connected owner. A new choice replaces the old one.
3. Prefer a personal output on this computer when the system can identify it reliably. The default audio device alone says nothing about headphones. Otherwise keep a connected playing owner. A paused owner qualifies for 15 minutes while its reported idle time is below 900 seconds or unknown. With no eligible owner, start locally.
4. Send [the load command](connect-load.md) to that owner and run. Wait for the matching playback receipt. The Android receiver already accepts this command. Preserve the existing queue and volume until the choice is made.
5. On confirmation, show Still’s action toast with the destination. For a remote pick, use “Playing on Studio” and “Play here”. Locally use “Playing on this computer” and “Play on Studio” if available. In German use “Läuft auf Studio”, “Hier abspielen”, “Läuft auf diesem Computer” and “Auf Studio abspielen”. Substitute the actual device name. Correct with the existing Play on transfer at the current position. Ignore stale actions after a newer selection.
