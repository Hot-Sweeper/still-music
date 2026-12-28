// Still Music on the computer: a frameless Electron window around ../app.
// The library on this machine is a list of file paths. Songs that live only
// at home are copied into the keep folder (Music/Still Music, or the one picked in Settings).
const { app, BrowserWindow, ipcMain, dialog, shell, Notification, nativeImage, powerMonitor, protocol, utilityProcess } = require('electron');
const { existsSync } = require('node:fs');
const path = require('node:path');
const fs = require('node:fs/promises');
const os = require('node:os');
const { pathToFileURL } = require('node:url');

// Pack modules (still-ecosystem plans/PACK-FORMAT.md, Modules): the host guard for every session
// and window, before any opens. Slot frames load the kit's slot-frame.html once and never navigate,
// get no permission and reach only the hosts their module declared; it declares itself to the page
// (StillUI.slotGuard), and only then do modules run. The app has no request filter of its own.
const { guardApp } = require('../app/vendor/still/slot-guard.cjs');
guardApp(app, { requests: true });
// The window as in every Still app: its keys (no reload key throws away what is open), its size, its first colour, the menu in text fields.
const Shell = require('../app/vendor/still/still-shell.cjs');

app.setName('Still Music');
app.setDesktopName('still-music.desktop');
// Tests run with their own profile so they never touch the real library.
if (process.env.STILL_MUSIC_PROFILE) app.setPath('userData', process.env.STILL_MUSIC_PROFILE);
// The page cache lives on the system drive: kept small (songs stream from home in
// milliseconds, covers come sized), so it never grows into gigabytes there.
app.commandLine.appendSwitch('disk-cache-size', String(256 * 1024 * 1024));

const AUDIO = /\.(mp3|flac|wav|m4a|aac|alac|ogg|oga|opus|aiff?)$/i;

// The window's canvas before the page paints, so a light theme never flashes black. The page reports
// its choice (win:theme) and it is kept here for the next launch; localStorage cannot be read this early.
const THEMES = ['system', 'light', 'dark', 'oled'];
const themeFile = () => path.join(app.getPath('userData'), 'window-theme');
function savedTheme() {
  try { const t = require('node:fs').readFileSync(themeFile(), 'utf8').trim(); return THEMES.includes(t) ? t : 'oled'; } catch { return 'oled'; }
}

// Updates (updates.js): the build is the checkout this app runs from; Go back
// puts the previous build's app/ in front until you go to the newest again.
const { createUpdates, mayApply } = require('./updates.js');
const { musicDialog, exportsDialog, folderDialog } = require('./file-dialogs.js');
const { openedPaths, againArgs } = require('./opened-files.js');
const pageFiles = require('./page-files.js').createPageFiles();
const longFiles = require('./long-files.js');
longFiles.register(protocol);
app.whenReady().then(() => longFiles.serve(protocol, pageFiles.isSong));
// Looked for once: installed later, it is used from the next start.
const hasProgram = (name) => (process.env.PATH || '').split(path.delimiter).some((dir) => dir && existsSync(path.join(dir, process.platform === 'win32' ? `${name}.exe` : name)));
const FFMPEG = hasProgram('ffmpeg');
let updates = null;
let appDir = path.join(__dirname, '..', 'app');
// Started again by Update by itself while the window was put away: it comes back put away.
const quietStart = process.argv.includes('--quiet-start');
// Without ready-to-show (no graphics card, some X11 setups) the window still shows this long after its page loaded.
const REVEAL_AFTER_LOAD_MS = 400;

function createWindow() {
  const kept = Shell.keepWindow({ width: 1320, height: 860, minWidth: 380, minHeight: 560 });
  const win = new BrowserWindow({
    ...kept.options,
    frame: false,
    backgroundColor: Shell.canvas(savedTheme()),
    title: 'Still Music',
    icon: path.join(__dirname, 'icon.png'),
    show: false,
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      sandbox: true,
      additionalArguments: FFMPEG ? [] : ['--still-no-ffmpeg'],
      // A music player keeps its timing when hidden or minimized: crossfades
      // are timed to the beat, and throttled timers would fire a second late.
      backgroundThrottling: false,
    },
  });
  kept.follow(win);
  Shell.firstLook(win); // the page keeps its own choice, only the attribute comes before the first frame
  win.loadFile(path.join(appDir, 'index.html'));
  // Still's scale is set by the page itself (preload.js), as the window's own
  // zoom. A zoom set from here is remembered by Chromium per address, and for
  // a file:// page the address includes the #/route: routes without a
  // remembered zoom were drawn at 100 % after any resize, so the whole window
  // changed size between playlists. Ctrl+wheel only emits zoom-changed (the
  // app ignores it: a touchpad pinch is a Ctrl+wheel too, and the cover viewer
  // pinches). The zoom keys never reach Chromium's own zoom: they go to the page,
  // which scales itself (preload.js; December 2026). Ctrl+0 resets, as in
  // browsers, and so does Ctrl+# where a German keyboard has it.
  const ZOOM_KEYS = { '+': 1, '=': 1, '-': -1, '_': -1, '0': 0, '#': 0 };
  win.webContents.on('before-input-event', (e, input) => {
    if (input.type !== 'keyDown' || !(input.control || input.meta) || input.alt || !(input.key in ZOOM_KEYS)) return;
    e.preventDefault();
    win.webContents.send('win:zoom', ZOOM_KEYS[input.key]);
  });
  win.webContents.setVisualZoomLevelLimits(1, 1).catch(() => {});
  // Shown once: on ready-to-show, or shortly after the page loaded. Without a graphics card
  // (or on some X11 setups) ready-to-show never comes and the window stayed hidden for good.
  // The window's background is the saved theme's canvas, so it never flashes white.
  let revealed = false;
  const reveal = () => {
    if (revealed || win.isDestroyed()) return;
    revealed = true;
    if (!quietStart) return kept.show(win);
    win.showInactive();
    win.minimize();
    win.once('focus', () => kept.show(win)); // maximized comes back when somebody looks at it
  };
  win.once('ready-to-show', reveal);
  win.webContents.once('did-finish-load', () => setTimeout(reveal, REVEAL_AFTER_LOAD_MS));
  // hidden: minimized or hidden. The page never learns it by itself (no
  // throttling, see above), and its moving bars rest meanwhile.
  // Wayland never tells a minimized window it is back ('restore' does not fire and
  // isMinimized() stays true), so a focused window counts as in sight: the bars
  // stood frozen while music played (December 2026).
  const sendState = () => win.webContents.send('win:state', { maximized: win.isMaximized(), fullscreen: win.isFullScreen(), hidden: !win.isFocused() && (win.isMinimized() || !win.isVisible()) });
  for (const e of ['maximize', 'unmaximize', 'enter-full-screen', 'leave-full-screen', 'minimize', 'restore', 'hide', 'show', 'focus']) win.on(e, sendState);
  // Update by itself watches when the window is put away (minimized or hidden).
  const away = () => { upd.awaySince = win.isMinimized() || !win.isVisible() ? (upd.awaySince || Date.now()) : 0; };
  for (const e of ['minimize', 'restore', 'hide', 'show', 'focus']) win.on(e, away);
  if (quietStart) upd.awaySince = Date.now();

  // Store links open in the user's browser, never inside the app.
  win.webContents.setWindowOpenHandler(({ url }) => {
    if (/^https?:/.test(url)) shell.openExternal(url);
    return { action: 'deny' };
  });
  // This page only: another file of this computer would come with the page's reach into it.
  const bare = (url) => url.split(/[?#]/)[0];
  win.webContents.on('will-navigate', (e, url) => {
    if (bare(url) === bare(win.webContents.getURL())) return;
    e.preventDefault();
    if (/^https?:/.test(url)) shell.openExternal(url);
  });
  if (process.argv.includes('--devtools')) win.webContents.openDevTools({ mode: 'detach' });
}

const fromEvent = (e) => BrowserWindow.fromWebContents(e.sender);
ipcMain.on('win:minimize', (e) => fromEvent(e)?.minimize());
ipcMain.on('win:maximize', (e) => { const w = fromEvent(e); if (w) w.isMaximized() ? w.unmaximize() : w.maximize(); });
ipcMain.on('win:close', (e) => fromEvent(e)?.close());
ipcMain.on('win:theme', (e, theme) => {
  if (!THEMES.includes(theme)) return;
  fromEvent(e)?.setBackgroundColor(Shell.canvas(theme));
  fs.writeFile(themeFile(), theme).catch(() => {});
});
ipcMain.handle('win:state', (e) => { const w = fromEvent(e); return { maximized: !!w?.isMaximized(), fullscreen: !!w?.isFullScreen() }; });
// Is anybody at this computer: 'active', 'idle' (10 minutes without input), 'locked' or 'unknown'.
ipcMain.handle('sys:idle', () => powerMonitor.getSystemIdleState(600));

async function describe(p) {
  const st = await fs.stat(p);
  return { path: p, name: path.basename(p), size: st.size };
}

// The file windows take the page's words, so they speak the app's language (file-dialogs.js).
ipcMain.handle('pick:music', async (e, words) => {
  const r = await dialog.showOpenDialog(fromEvent(e), musicDialog(words));
  if (r.canceled) return [];
  const out = [];
  for (const p of r.filePaths) out.push(...(await walk(p)));
  return out;
});

ipcMain.handle('pick:exports', async (e, words) => {
  const r = await dialog.showOpenDialog(fromEvent(e), exportsDialog(words));
  if (r.canceled) return [];
  pageFiles.give(...r.filePaths);
  return Promise.all(r.filePaths.map(describe));
});

// Folders are walked for audio files, in the order of their names; the limit ends a link that leads back into itself.
const byName = new Intl.Collator(undefined, { numeric: true }).compare;
async function walk(p, depth = 0) {
  const st = await fs.stat(p);
  if (st.isFile()) return AUDIO.test(p) ? [await describe(p)] : [];
  if (!st.isDirectory() || depth > 8) return [];
  const out = [];
  for (const name of (await fs.readdir(p)).sort(byName)) {
    if (name.startsWith('.')) continue;
    try { out.push(...(await walk(path.join(p, name), depth + 1))); } catch {}
  }
  return out;
}

// What the app was opened with (opened-files.js) waits here until the page can take it: at a first
// start its library is not open yet. A folder without a song goes along as itself, so the page says so.
const opened = openedPaths(process.argv, process.cwd(), app.getAppPath());
ipcMain.handle('files:opened', async () => {
  const out = [];
  for (const p of opened.splice(0)) {
    try {
      const songs = (await fs.stat(p)).isDirectory() ? await walk(p) : [];
      out.push(...(songs.length ? songs : [await describe(p)]));
    } catch {} // gone, or never a file
  }
  pageFiles.give(...out.map((f) => f.path));
  return out;
});

ipcMain.handle('scan:downloads', async () => {
  const dir = path.join(os.homedir(), 'Downloads');
  try {
    const names = (await fs.readdir(dir)).filter((n) => AUDIO.test(n));
    return Promise.all(names.map((n) => describe(path.join(dir, n))));
  } catch { return []; }
});

/** Folders dropped on the window: the songs in each, by its path. What is no folder is left out. */
ipcMain.handle('files:in', async (_e, paths) => {
  const out = {};
  for (const p of (Array.isArray(paths) ? paths : []).filter((p) => pageFiles.mayRead(p))) {
    try { if ((await fs.stat(p)).isDirectory()) out[p] = await walk(p); } catch {} // gone meanwhile
  }
  return out;
});
ipcMain.on('file:given', (_e, p) => pageFiles.give(p));
ipcMain.handle('file:read', async (_e, p) => {
  if (!pageFiles.mayRead(p)) throw new Error('not a song, nor a file you gave');
  const buf = await fs.readFile(p);
  return new Uint8Array(buf.buffer, buf.byteOffset, buf.byteLength);
});
/* Bringing playlists over without a home: the home's own reader (server/links.mjs), run here. Only names, lengths and covers. */
const links = () => import(pathToFileURL(path.join(__dirname, '..', 'server', 'links.mjs')).href);
const COVERS = /^https:\/\/([\w-]+\.)*(scdn\.co|spotifycdn\.com|mzstatic\.com)\//;
const said = (job) => job.catch((err) => { console.warn('bring over', err.message); return { error: err.message, code: err.code || 'away' }; });
ipcMain.handle('bring:look', (_e, text) => said(links().then((l) => l.lookAt(String(text || '').slice(0, 4e6)))));
ipcMain.handle('bring:read', (_e, { url, songs, name } = {}) => said(links().then(async (l) => {
  if (Array.isArray(songs)) return { name: String(name || ''), ...(await l.readSongs(songs.map(String))) };
  const got = await l.readLink(String(url || ''));
  let cover = null;
  if (COVERS.test(got.cover || '')) {
    try { const r = await fetch(got.cover, { signal: AbortSignal.timeout(15000) }); if (r.ok) cover = { type: 'image/jpeg', bytes: new Uint8Array(await r.arrayBuffer()) }; } catch { /* drawn from its songs then */ }
  }
  return { name: got.name, items: got.items, partial: !!got.partial, cover };
})));
ipcMain.handle('file:exists', async (_e, p) => fs.access(p).then(() => true, () => false));
ipcMain.handle('file:url', (_e, p) => pathToFileURL(p).href);
ipcMain.on('file:show', (_e, p) => shell.showItemInFolder(p));

// ------------------------------------------------------------------ home
// Talking to Still Music home on the tailnet happens here, not in the page:
// Node sends no Origin, so the home can tell its own app from a website.
const { execFile } = require('node:child_process');
const { createReadStream } = require('node:fs');
const HOME_PORT = 4747;
const tsStatus = () => new Promise((res) => execFile(process.platform === 'win32' ? 'C:\\Program Files\\Tailscale\\tailscale.exe' : 'tailscale', ['status', '--json'], { timeout: 6000, windowsHide: true }, (err, out) => {
  try { res(err ? null : JSON.parse(out)); } catch { res(null); }
}));
async function hello(base) {
  try {
    const r = await fetch(`${base}/api/hello`, { signal: AbortSignal.timeout(3500) });
    const j = r.ok ? await r.json() : null;
    return j?.app === 'still-music-home' ? { base, name: j.name, songs: j.songs } : null;
  } catch { return null; }
}
/** Your own online devices on the tailnet that run a Still Music home. */
ipcMain.handle('home:find', async () => {
  // Tests name their own home, so they never find (and pair with) the real one.
  if (process.env.STILL_MUSIC_HOMES) {
    const found = (await Promise.all(process.env.STILL_MUSIC_HOMES.split(',').map((b) => hello(b.trim())))).filter(Boolean);
    return { tailscale: true, homes: found };
  }
  const st = await tsStatus();
  const bases = new Set([`http://127.0.0.1:${HOME_PORT}`]);
  if (st) {
    const mine = st.Self?.UserID;
    for (const n of [st.Self, ...Object.values(st.Peer || {})]) {
      if (!n || n.UserID !== mine || (n !== st.Self && !n.Online) || !n.DNSName) continue;
      bases.add(`https://${n.DNSName.replace(/\.$/, '')}:${HOME_PORT}`);
    }
  }
  const found = (await Promise.all([...bases].map(hello))).filter(Boolean);
  // The same home seen twice (here and through its tailnet name): keep the tailnet one.
  const byName = new Map();
  for (const h of found) if (!byName.has(h.name) || h.base.startsWith('https')) byName.set(h.name, h);
  return { tailscale: !!st, homes: [...byName.values()] };
});
ipcMain.handle('home:hello', (_e, base) => hello(base));
/* This computer as the home (home-host.js). */
const homeHost = require('./home-host.js').createHomeHost({
  server: path.join(__dirname, '..', 'server'), profile: app.getPath('userData'), name: os.hostname(),
  musicDir: process.env.STILL_MUSIC_PROFILE ? path.join(process.env.STILL_MUSIC_PROFILE, 'Music') : app.getPath('music'),
  port: +process.env.STILL_MUSIC_PORT || HOME_PORT,
  say: (v) => { for (const w of BrowserWindow.getAllWindows()) w.webContents.send('home:here', v); },
});
app.on('will-quit', () => homeHost.close());
ipcMain.handle('home:here', (_e, on) => (on === true ? homeHost.on() : on === false ? homeHost.off() : homeHost.state()));
ipcMain.handle('home:address', () => homeHost.address());
ipcMain.handle('home:fetch', async (_e, base, route, { method = 'GET', token, body, timeout } = {}) => {
  if (base === homeHost.base) await homeHost.ready();
  const r = await fetch(`${base}${route}`, {
    method,
    headers: { ...(token ? { authorization: `Bearer ${token}` } : {}), ...(body ? { 'content-type': 'application/json' } : {}) },
    body: body ? JSON.stringify(body) : undefined,
    signal: AbortSignal.timeout(timeout > 0 ? Math.min(timeout, 120000) : 120000),
  });
  const text = await r.text();
  let json = null;
  try { json = JSON.parse(text); } catch {}
  return { status: r.status, json, text: json ? '' : text.slice(0, 300) };
});
/** Streams a song file from disk to the home. */
ipcMain.handle('home:upload', async (_e, base, token, id, file, meta) => {
  if (!pageFiles.isSong(file)) throw new Error('not a song');
  const st = await fs.stat(file);
  const r = await fetch(`${base}/api/songs/${id}`, {
    method: 'PUT',
    headers: { authorization: `Bearer ${token}`, 'content-length': String(st.size), ...(base === homeHost.base ? { 'x-still-file': Buffer.from(file).toString('base64') } : {}), 'x-still-meta': Buffer.from(JSON.stringify(meta)).toString('base64'), 'x-still-twin': '1' },
    body: createReadStream(file),
    duplex: 'half',
    signal: AbortSignal.timeout(30 * 60000),
  });
  // The home may know this song already, under an id of its own (home.js).
  return { status: r.status, id: r.ok ? (await r.json().catch(() => null))?.id : null };
});
ipcMain.handle('device:name', () => os.hostname());
// What this computer is (laptop, desktop) and what it plays through now (desktop/audio-out.js),
// for Still Connect's Play on menu; every window hears when the output changes.
const audioOut = require('./audio-out.js');
const OUT = { now: null, watching: false };
ipcMain.handle('device:info', async () => {
  if (!OUT.watching) {
    OUT.watching = true;
    const stop = audioOut.watchOut((o) => { OUT.now = o; for (const w of BrowserWindow.getAllWindows()) w.webContents.send('device:out', o); });
    app.on('will-quit', stop);
    OUT.now = await audioOut.readOut();
  }
  return { kind: await (OUT.kind ||= audioOut.machineKind()), out: OUT.now };
});

// Still packs (desktop/packs-folder.js): the folder every Still app on this computer shares.
// The page asks for it before its first paint and writes through here; when another app changes
// it, every window hears and takes the new list at once. Saves are compare and swap: the page's
// kit merges with what another app wrote and tries again on a conflict.
const packsFolder = require('./packs-folder.js').createFolder({ app: 'still-music' });
const PACKS = { watching: false };
ipcMain.handle('packs:load', async () => {
  if (!PACKS.watching) {
    PACKS.watching = true;
    const send = (what) => () => { for (const w of BrowserWindow.getAllWindows()) w.webContents.send(what); };
    const stop = packsFolder.watch(send('packs:changed'), send('approvals:changed'));
    app.on('will-quit', stop);
  }
  return packsFolder.load();
});
ipcMain.handle('packs:save', (_e, data) => packsFolder.save(data));
// This computer's module approvals (packs/approvals.json, never synced): only what the page changed.
ipcMain.handle('approvals:read', () => packsFolder.readApprovals());
ipcMain.handle('approvals:write', (_e, changes) => packsFolder.writeApprovals(changes));

// Devices (still-ecosystem plans/HOME-SYNC.md): the computer's one sync service, shared by
// every Still app on it, asked over its unix socket. The first Connect installs it as a
// systemd user unit, run by node, or by this app's own binary when node is missing.
// At start a unit whose node is gone is written again (quietly); on quit, Disconnects still
// in their Undo window are done at once (the service keeps them on disk either way).
const SYNC = { host: null, flushed: false };
const SYNC_CALLS = new Set(['status', 'install', 'connect.start', 'connect.ask', 'connect.confirm', 'connect.cancel', 'disconnect', 'disconnect.undo', 'disconnect.flush', 'held.answer', 'home.set', 'sync.now', 'pack.remove']);
async function syncHostNow() {
  if (!SYNC.host) {
    const kit = path.join(appDir, 'vendor', 'still');
    const { syncHost } = await import(pathToFileURL(path.join(kit, 'sync', 'client.mjs')).href);
    SYNC.host ||= syncHost({ kit, electron: true });
  }
  return SYNC.host;
}
ipcMain.handle('sync:call', async (_e, name, args) => {
  if (!SYNC_CALLS.has(name)) return { ok: false, error: 'no-call' };
  try {
    const host = await syncHostNow();
    return { ok: true, result: await host.call(name, args && typeof args === 'object' ? args : {}) };
  } catch (e) {
    return { ok: false, error: /^[a-z-]+$/.test(e.code || '') ? e.code : 'failed' };
  }
});
// Do Not Disturb and other apps' media, for a pack's sounds (still-ecosystem PACK-FORMAT.md,
// Sounds): the kit's still-quiet.mjs answers 'still:quiet', only while a page asks.
const quietReady = import(pathToFileURL(path.join(__dirname, '..', 'app', 'vendor', 'still', 'still-quiet.mjs')).href)
  .then(({ serveQuiet }) => { const quiet = serveQuiet(ipcMain); app.on('will-quit', () => quiet.stop()); })
  .catch((e) => console.warn('still-quiet', e.message));
app.on('before-quit', (e) => {
  if (SYNC.flushed || !SYNC.host) return;
  SYNC.flushed = true;
  e.preventDefault();
  SYNC.host.flush({ timeout: 1500 }).catch(() => {}).finally(() => app.quit());
});

// --------------------------------------------------------------- account
// The account a source plugin plays with, when this copy has an account service (account.js).
require('./account.js')({ fromEvent });

// ---------------------------------------------------------------- mirror
// Songs kept on this computer (desktop/keep-files.js): copies of songs at home in one folder,
// Music/Still Music unless another was picked in Settings, so they play from disk (and
// without the tailnet). Downloads resume from a .part; only copies this app made are removed.
const keepFiles = require('./keep-files.js').createKeepFiles({
  conf: path.join(app.getPath('userData'), 'keep-files.json'),
  music: (() => { try { return app.getPath('music'); } catch { return path.join(app.getPath('home'), 'Music'); } })(),
});
ipcMain.handle('mirror:pick', async (e, current, words) => {
  const r = await dialog.showOpenDialog(fromEvent(e), folderDialog(words, { current, fallback: 'Keep every song in this folder' }));
  return r.canceled ? null : r.filePaths[0];
});
ipcMain.handle('mirror:default', () => keepFiles.defaultDir());
/** Free bytes on the folder's drive, or null when the folder is not there (drive not mounted). */
ipcMain.handle('mirror:free', (_e, dir, opts) => keepFiles.free(dir, opts));
ipcMain.handle('mirror:get', (_e, job) => keepFiles.get(job));
ipcMain.handle('mirror:abort', () => keepFiles.abort());
ipcMain.handle('mirror:own', (_e, dir, list) => keepFiles.own(dir, list));
ipcMain.handle('mirror:ask', (_e, next) => keepFiles.ask(next));
/** Deletes a copy, never anything this app did not copy there. */
ipcMain.handle('mirror:drop', (_e, dir, p) => keepFiles.drop(dir, p));
/** A new mirror folder: copies move along instead of downloading again. */
ipcMain.handle('mirror:move', (_e, from, to, p) => keepFiles.move(from, to, p));

// ------------------------------------------------------- listening files
// The two models that hear songs (desktop/listening-files.js, about 603 MB). They come only
// after the person said yes in the window; music plays without them.
const listening = require('./listening-files.js').createListening({
  conf: path.join(app.getPath('userData'), 'listening.json'),
  tell: (v) => { for (const w of BrowserWindow.getAllWindows()) w.webContents.send('listening:state', v); },
});
const listeningOpen = app.whenReady().then(() => listening.open()).catch((err) => { console.warn('listening files', err); return listening.view(); });
ipcMain.handle('listening:state', async () => { await listeningOpen; return listening.view(); });
ipcMain.handle('listening:get', async () => { await listeningOpen; void listening.get(); return listening.view(); });
ipcMain.handle('listening:stop', () => listening.stop());
ipcMain.handle('listening:remove', () => { stopEmbed(); return listening.remove(); });
ipcMain.handle('listening:pick', async (e, title) => {
  const r = await dialog.showOpenDialog(fromEvent(e), folderDialog(title));
  if (r.canceled) return listening.view();
  stopEmbed();
  return listening.use(r.filePaths[0]);
});

// ------------------------------------------------------------ embeddings
// The models run in a process of their own. As a thread they kept the app from closing: a thread
// cannot be stopped while a model hears a song, so the closed app waited for it and then crashed.
const { Worker } = require('node:worker_threads');
let embedder = null;
let jobId = 0;
const jobs = new Map();
function embedProcess() {
  if (embedder) return embedder;
  const p = utilityProcess.fork(path.join(__dirname, 'embed-worker.mjs'), [], { serviceName: 'Still Music listening', env: { ...process.env, STILL_MUSIC_MODELS: listening.view().dir } });
  embedder = p;
  // Idle CPU time only (Linux, with chrt): a game or an export never waits for a song being heard.
  if (process.platform === 'linux') p.once('spawn', () => { if (p.pid) execFile('chrt', ['--idle', '-a', '-p', '0', String(p.pid)], { timeout: 5000 }, () => {}); });
  p.on('message', (m) => {
    const j = jobs.get(m.id);
    jobs.delete(m.id);
    if (j) m.error ? j.reject(new Error(m.error)) : j.resolve(m.result);
  });
  p.on('exit', () => {
    if (embedder !== p) return;
    embedder = null;
    for (const j of jobs.values()) j.reject(new Error('listening stopped'));
    jobs.clear();
  });
  return p;
}
function stopEmbed({ quit = false } = {}) {
  clearTimeout(idle);
  const p = embedder;
  embedder = null;
  p?.kill();
  if (quit) return; // nobody is left to answer
  for (const j of jobs.values()) j.reject(new Error('listening stopped'));
  jobs.clear();
}
app.on('will-quit', () => { listening.close(); stopEmbed({ quit: true }); });
// The models take about 1.6 GB of memory, so their process ends a minute after its last job.
let idle = 0;
async function embed(msg) {
  await listeningOpen;
  if (!listening.view().ready) throw new Error('no listening files');
  clearTimeout(idle);
  return new Promise((resolve, reject) => {
    const id = ++jobId;
    jobs.set(id, { resolve, reject });
    embedProcess().postMessage({ ...msg, id });
  }).finally(() => {
    if (jobs.size) return;
    clearTimeout(idle);
    idle = setTimeout(() => { if (!jobs.size) stopEmbed(); }, 60000);
  });
}
ipcMain.handle('embed:audio', (_e, windows) => embed({ type: 'audio', windows }));
ipcMain.handle('embed:clapText', (_e, texts) => embed({ type: 'clapText', texts }));
ipcMain.handle('embed:gemma', (_e, texts, mode) => embed({ type: 'gemma', texts, mode }));
ipcMain.handle('embed:gemmaAudio', (_e, pcm) => embed({ type: 'gemmaAudio', pcm }));
// Songs are decoded by ffmpeg on another worker thread (decode-worker.mjs): the
// window gets a song's measure, or its listening vectors, never its samples.
let decoder = null, decodeId = 0, decodeIdle = 0;
const decodes = new Map();
function decodeJob(msg) {
  clearTimeout(decodeIdle);
  if (!decoder) {
    decoder = new Worker(path.join(__dirname, 'decode-worker.mjs'));
    decoder.on('message', (m) => { const j = decodes.get(m.id); decodes.delete(m.id); if (j) m.error ? j.reject(new Error(m.error)) : j.resolve(m.result); });
    decoder.on('error', (err) => { for (const j of decodes.values()) j.reject(err); decodes.clear(); decoder = null; });
  }
  return new Promise((resolve, reject) => {
    const id = ++decodeId;
    decodes.set(id, { resolve, reject });
    decoder.postMessage({ ...msg, id });
  }).finally(() => {
    if (decodes.size) return;
    decodeIdle = setTimeout(() => { if (!decodes.size && decoder) { decoder.terminate(); decoder = null; } }, 60000);
  });
}
/** A song on disk or at home, nothing else. */
const songSrc = (src) => (typeof src?.path === 'string' && path.isAbsolute(src.path) ? { path: src.path }
  : typeof src?.url === 'string' && /^https?:\/\//.test(src.url) ? { url: src.url } : null);
ipcMain.handle('song:measure', (_e, src) => {
  const s = songSrc(src);
  return s ? decodeJob({ type: 'measure', src: s }) : Promise.reject(new Error('not a song'));
});
ipcMain.handle('song:auto', (_e, src) => {
  const s = songSrc(src);
  return s ? decodeJob({ type: 'auto', src: s }) : Promise.reject(new Error('not a song'));
});
ipcMain.handle('song:impacts', (_e, src) => {
  const s = songSrc(src);
  return s ? decodeJob({ type: 'impacts', src: s }) : Promise.reject(new Error('not a song'));
});
/** Whether a song's file answers at all: a drive not mounted or a home away for a moment. */
async function answers(s) {
  if (s.path) return fs.access(s.path).then(() => true, () => false);
  try {
    const r = await fetch(s.url, { headers: { range: 'bytes=0-0' }, signal: AbortSignal.timeout(15000) });
    r.body?.cancel().catch(() => {});
    return r.ok;
  } catch { return false; }
}
// The window tells three things apart by the start of the message: "away:" (try
// again later), "unreadable:" (this file cannot be heard) and anything else (the models).
/** Listening waits while the computer is busy (busy.js); short of memory, the models leave meanwhile. */
const { busy } = require('./busy.js');
async function calm() {
  for (let why; (why = busy({ running: !!embedder }));) {
    if (why === 'memory' && embedder && !jobs.size) stopEmbed();
    await new Promise((r) => setTimeout(r, 20000));
  }
}
ipcMain.handle('song:listen', async (_e, src) => {
  const s = songSrc(src);
  if (!s) throw new Error('unreadable: not a song');
  await listeningOpen;
  if (!listening.view().ready) throw new Error('no listening files');
  await calm();
  let clips;
  try { clips = await decodeJob({ type: 'clips', src: s }); } catch (err) {
    throw new Error(`${(await answers(s)) ? 'unreadable' : 'away'}: ${err.message}`);
  }
  const { clap, eg, measure } = clips;
  return { clap: await embed({ type: 'audio', windows: clap }), eg: await embed({ type: 'gemmaAudio', pcm: eg }), measure };
});
// One window. Starting the app again brings it forward. Keys bound in KDE start
// it again with a command: --like (Calculator), --play-pause, --next, --previous
// (the media keys, through ~/.local/bin/still-media-key), or with files to play (opened-files.js).
if (!app.requestSingleInstanceLock()) app.quit();
else {
  // This profile's only start now: what an earlier one left running when it ended hard goes (tied.js).
  require('./tied.js').clearLeftovers({ userData: app.getPath('userData') });
  Shell.windowMenu();
  Shell.serveEdit();
  app.whenReady().then(() => quietReady).then(startUpdates).then(createWindow);
  app.whenReady().then(() => homeHost.resume());
  // Tests and screenshots never touch the computer's service: STILL_NO_SYNC.
  if (!process.env.STILL_NO_SYNC) app.whenReady().then(() => new Promise((r) => setTimeout(r, 3000))).then(syncHostNow).then((h) => h.repair()).catch(() => {});
}

/* ---------------------------------------------------------------- updates
   Settings, Updates (app/updates-ui.js) talks to updates.js through these. Update
   by itself restarts only by mayApply: the window put away for a quiet while,
   nothing playing, the new build whole. */
const upd = { awaySince: 0, playing: false, timer: null };
async function startUpdates() {
  try {
    // Installed (AppImage, Windows): the newest public release. From a git checkout: what lands in it.
    updates = app.isPackaged
      ? require('./release-updates.js').createReleaseUpdates({
        version: app.getVersion(), appDir, userData: app.getPath('userData'),
        updater: require('electron-updater').autoUpdater, onChange: (v) => pushUpdates(v),
      })
      : createUpdates({ repo: path.join(__dirname, '..'), userData: app.getPath('userData') });
    appDir = (await updates.launch({ newest: process.argv.includes('--newest') })).appDir;
  } catch (err) {
    console.warn('updates: start failed', err);
  }
  noteUpdates();
  // Every few minutes, cheap (local git only): is a newer build here, and is nobody using the app?
  upd.timer = setInterval(quietly, 3 * 60_000);
  upd.timer.unref?.();
}
async function quietly() {
  // The installed app downloads quietly and installs when it is closed: no restart of its own.
  if (updates?.installsOnQuit) { await updates.check({ hold: false }); return; }
  if (!updates || !upd.awaySince || upd.playing) return;
  const v = await updates.check({ hold: false }).catch(() => null);
  if (v) pushUpdates(v); // Settings may say up to date from now on
  noteUpdates();
  // Gone back to the previous build: it stays until you choose the newest. Going back waits for a start of yours.
  if (v && !v.pinned && !v.goingBack && mayApply({ auto: v.auto, ready: !!v.ready, clean: !!v.ready?.clean, hidden: !!upd.awaySince, playing: upd.playing, quietMs: Date.now() - upd.awaySince })) restart(true);
}
function restart(quiet = false) {
  if (updates?.install?.()) return;
  const args = againArgs(process.argv, process.cwd(), app.getAppPath()).filter((a) => a !== '--quiet-start');
  app.relaunch({ args: quiet ? [...args, '--quiet-start'] : args });
  app.quit();
}
const pushUpdates = (v) => { for (const w of BrowserWindow.getAllWindows()) w.webContents.send('upd:state', v); return v; };
ipcMain.handle('upd:state', () => updates?.view() || null);
ipcMain.handle('upd:check', async () => {
  if (!updates) return null;
  const v = pushUpdates(await updates.check());
  noteUpdates();
  return v;
});
// Update ready: $XDG_STATE_HOME/still/updates/still-music.json, through the kit's
// updates/state.mjs, for Still Manager. At start and after every check.
async function noteUpdates() {
  try {
    const v = await updates?.versions();
    if (!v?.version) return;
    const kit = path.join(__dirname, '..', 'app', 'vendor', 'still');
    const { noteRunning, noteCheck } = await import(pathToFileURL(path.join(kit, 'updates', 'state.mjs')).href);
    if (v.ready === undefined) noteRunning('still-music', v.version);
    else noteCheck('still-music', v.version, v.ready);
  } catch (e) {
    console.warn('updates: the Update ready file was not written', e.message);
  }
}
ipcMain.handle('upd:auto', async (_e, on) => (updates ? pushUpdates(await updates.setAuto(on)) : null));
ipcMain.handle('upd:restart', () => restart());
ipcMain.handle('upd:back', async () => pushUpdates(await updates.goBack()));
ipcMain.handle('upd:stay', async () => pushUpdates(await updates.toNewest()));
ipcMain.handle('upd:newest', async () => { await updates.toNewest(); restart(); });
ipcMain.on('upd:playing', (_e, on) => { upd.playing = !!on; });
// What's new for the build in the checkout (release/whatsnew.json, the same notes the phone gets),
// pictures as file addresses. None or broken: null, and no sheet.
ipcMain.handle('upd:whatsnew', async () => {
  const dir = path.join(__dirname, '..', 'release');
  try {
    const notes = JSON.parse(await fs.readFile(path.join(dir, 'whatsnew.json'), 'utf8'));
    if (!notes || typeof notes !== 'object' || !notes.version) return null;
    for (const item of [...(notes.new || []), ...(notes.changed || [])]) {
      const src = item?.media?.src;
      if (typeof src !== 'string') continue;
      const file = path.resolve(dir, src);
      if (file.startsWith(dir + path.sep)) item.media.src = pathToFileURL(file).href;
      else delete item.media;
    }
    return notes;
  } catch { return null; }
});
app.on('second-instance', (_e, argv, cwd) => {
  const files = openedPaths(argv, cwd, app.getAppPath());
  opened.push(...files);
  const w = BrowserWindow.getAllWindows()[0];
  if (!w) return;
  if (files.length) w.webContents.send('files:opened');
  const cmd = ['--like', '--play-pause', '--next', '--previous'].find((c) => argv.includes(c));
  if (cmd) return w.webContents.send('cmd', cmd.slice(2), Date.now());
  Shell.showWindow(w);
});
// A small system notification: the cover, what happened, the song.
ipcMain.on('notify', (_e, { title, body, image }) => {
  if (!Notification.isSupported()) return;
  const icon = image ? nativeImage.createFromDataURL(image) : nativeImage.createFromPath(path.join(__dirname, 'icon.png'));
  new Notification({ title, body, icon, silent: true, urgency: 'low', timeoutType: 'default' }).show();
});
app.on('window-all-closed', () => app.quit());
