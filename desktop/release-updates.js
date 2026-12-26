// Updates of the installed app (the AppImage and the Windows installer): the newest release of the
// public repository, through electron-updater, which checks every download against the sha512 the
// release names. Same shape as updates.js, which a git checkout uses instead, so Settings and main.js
// treat both alike.
//
// - A check asks GitHub for the newest release and sends nothing about you or your library.
// - Update by itself (on by default): looks at most every six hours, downloads in the background and
//   installs when you close the app. Off: nothing is asked until you tap the version in Settings.
// - Going back to an older version is not offered here: install it from the releases page.
'use strict';

const path = require('node:path');
const fs = require('node:fs/promises');

const EVERY_MS = 6 * 3600_000;
const NOTES = 3;

/** What's new as at most three short plain lines, from a release's text (Markdown or GitHub's HTML). */
function linesOf(text) {
  return String(text || '').replace(/<\/?(?:strong|b|em|i|code|a|span)\b[^>]*>/gi, '').replace(/<[^>]+>/g, '\n').split('\n')
    .map((l) => l.replace(/\*\*|`/g, '').replace(/^[\s#>*-]+/, '').trim()).filter(Boolean)
    .slice(0, NOTES)
    .map((l) => (l.length > 120 ? `${l.slice(0, 119).trimEnd()}…` : l));
}

/** `updater` is electron-updater's autoUpdater; tests bring a stand-in. `onChange` gets the view while a download runs. */
function createReleaseUpdates({ version, appDir, userData, updater, onChange = () => {}, now = Date.now }) {
  const file = path.join(userData, 'release-updates.json');
  let state = { auto: true };
  let ready = null; // { version, notes, clean }: clean once the download is whole
  let progress = null;
  let checking = null;
  let answered = false;
  let failed = false;
  let asked = 0;

  updater.autoDownload = false;
  updater.autoInstallOnAppQuit = true;
  updater.on('error', () => { failed = true; }); // said by check() and download() too; unheard it would throw
  updater.on('download-progress', (p) => { progress = Math.min(0.99, (p?.percent || 0) / 100); onChange(view()); });

  async function launch() {
    try { state = { ...state, ...JSON.parse(await fs.readFile(file, 'utf8')) }; } catch {}
    updater.autoInstallOnAppQuit = state.auto !== false;
    return { appDir, source: true, pinned: false };
  }

  async function download() {
    progress = 0;
    onChange(view());
    try {
      await updater.downloadUpdate();
      if (ready) ready.clean = true;
      failed = false;
    } catch { ready = null; failed = true; }
    progress = null;
    onChange(view());
  }

  /** `hold` is a person asking; without it (the timer) it rests while Update by itself is off, and between two looks. */
  function check({ hold = true } = {}) {
    if (checking) return checking;
    if (ready || (!hold && (state.auto === false || now() - asked < EVERY_MS))) return Promise.resolve(view());
    asked = now();
    checking = (async () => {
      try {
        const found = await updater.checkForUpdates();
        // Unpacked by hand or from a package manager: it cannot replace itself, so it knows nothing.
        if (!found) throw new Error('cannot update this copy');
        const info = found.updateInfo;
        failed = false;
        answered = true;
        if (info && found.isUpdateAvailable !== false && info.version !== version) {
          ready = { version: info.version, notes: linesOf(Array.isArray(info.releaseNotes) ? info.releaseNotes[0]?.note : info.releaseNotes), clean: false };
          void download();
        }
      } catch { failed = true; }
      checking = null;
      return view();
    })();
    return checking;
  }

  function view() {
    return {
      build: null, version, auto: state.auto !== false, checking: !!checking,
      unreachable: failed, checked: answered && !failed,
      ready: ready && (ready.clean || progress != null) ? { ...ready } : null,
      ...(progress != null ? { progress } : {}),
      pinned: false, goingBack: null, previous: null,
    };
  }

  async function setAuto(on) {
    state.auto = !!on;
    updater.autoInstallOnAppQuit = state.auto;
    await fs.mkdir(userData, { recursive: true });
    await fs.writeFile(file, JSON.stringify(state));
    return view();
  }

  /** Restart to update: false while nothing is ready. */
  function install() {
    if (!ready?.clean) return false;
    updater.quitAndInstall(true, true);
    return true;
  }

  const never = async () => { throw new Error('nothing to go back to'); };
  return { launch, check, view, versions: async () => null, setAuto, install, goBack: never, toNewest: async () => view(), installsOnQuit: true };
}

module.exports = { createReleaseUpdates, linesOf, EVERY_MS };
