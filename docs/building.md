# Building

## Desktop

Node.js 24, git, ffmpeg.

```bash
npm --prefix desktop ci
npm --prefix desktop start       # run it
npm --prefix desktop run check   # every check and test
npm --prefix desktop run pack    # AppImage on Linux, installer on Windows, in dist-desktop/out/
```

Try things without touching your real library: `STILL_MUSIC_PROFILE=/some/folder npm --prefix desktop start`.

`run check` needs a POSIX shell. On Windows run the tests alone: `node --test server/test/*.test.mjs desktop/test/*.test.mjs`.

The app started from a git checkout updates from that checkout (new commits show as Update ready). Packed apps update from the GitHub releases.

## Android

JDK 21 or newer and the Android SDK, or just open `android/` in Android Studio. Node.js should be on `PATH`: the build checks that the words are up to date.

```bash
cd android
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/
./gradlew :app:testDebugUnitTest    # screens and logic, on the computer, no phone needed
```

The debug build is its own app (`app.still.music.test`), so it installs beside the real one.

A release build takes these, all optional:

| Property | What |
| --- | --- |
| `-PstillMusicKeystore`, `-PstillMusicKeystorePassword` | Your signing key, alias `still-music`. Without them it is signed with the debug key |
| `-PstillMusicRelease` | Address of the `still-music.json` it updates from |
| `-PstillMusicHome` | A home that a fresh install tries first |

Android only updates an app with a build signed by the same key. If you publish your own version, change `applicationId`, so it does not collide with this one.

## Words

Words live in `strings/en.json` and `strings/de.json`, for both apps. After a change:

```bash
node scripts/still/build-ui.mjs
```

It writes `app/strings.js` and Android's `strings.xml`. Do not edit those by hand.

## Shared code

`app/vendor/still/`, `android/still-kit/` and `scripts/still/` are copies of a kit that all Still apps share. The check fails when a file there was changed. If something in it needs a fix, open an issue, and it is fixed in the kit.

## Releases

A tag `v1.2.3` (the version in `still-app.json`) makes GitHub build the desktop apps into a draft release. It builds the Android app too; the maintainer, who has the signing key, signs and adds it and publishes the draft. A release always has both, because the apps look for updates in the newest one.
