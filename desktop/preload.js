// Sandboxed: only Electron's own parts here, nothing of Node's (no require of a file or of node:url).
const { contextBridge, ipcRenderer, webUtils, webFrame } = require('electron');

/** A file's address (node:url's pathToFileURL is not here): "/m/a #1.mp3", "C:\\m\\a.mp3", "\\\\nas\\m\\a.mp3". */
function fileUrl(p, windows = process.platform === 'win32') {
  const s = (windows ? p.replace(/\\/g, '/') : p).replace(/[%?#\\\n\r\t]/g, (c) => `%${c.charCodeAt(0).toString(16).toUpperCase().padStart(2, '0')}`);
  return new URL(windows ? (s.startsWith('//') ? `file:${s}` : `file:///${s}`) : `file://${s}`).href;
}

// Still's scale: its chrome uses 13px text and a 43px toolbar, the app is drawn
// at 14px. Set from the page, the zoom belongs to this window, not to the
// page's address (see main.js), so it stays the same on every route, after a
// reload and after a resize.
// Ctrl+Plus and Ctrl+Minus scale the whole window from there in a browser's steps,
// Ctrl+0 (or Ctrl+#) goes back to 100 % (main.js sends the keys). The size is
// this computer's own and stays after a restart.
const BASE = 13 / 14, SIZES = [.67, .75, .8, .9, 1, 1.1, 1.25, 1.5, 1.75, 2], SIZE_KEY = 'still-music-ui-size';
let size = 1;
try { const v = +localStorage.getItem(SIZE_KEY); if (SIZES.includes(v)) size = v; } catch {}
webFrame.setZoomFactor(BASE * size);
const sized = new Set();
ipcRenderer.on('win:zoom', (_e, step) => {
  const i = SIZES.indexOf(size);
  size = step === 0 ? 1 : SIZES[Math.max(0, Math.min(SIZES.length - 1, i + step))];
  webFrame.setZoomFactor(BASE * size);
  try { size === 1 ? localStorage.removeItem(SIZE_KEY) : localStorage.setItem(SIZE_KEY, String(size)); } catch {}
  for (const cb of sized) cb(Math.round(size * 100));
});

// Windows opens no file address longer than its old limit of 260 letters: such a song comes through main.js (long-files.js).
const LONG = 240;
// A computer without ffmpeg (Windows brings none): the page measures and hears songs itself, as in a browser.
const FFMPEG = !process.argv.includes('--still-no-ffmpeg');

contextBridge.exposeInMainWorld('stillDesktop', {
  layoutZoom: () => webFrame.getZoomFactor(),
  minimize: () => ipcRenderer.send('win:minimize'),
  maximize: () => ipcRenderer.send('win:maximize'),
  close: () => ipcRenderer.send('win:close'),
  setTheme: (theme) => ipcRenderer.send('win:theme', theme),
  /** Cut, copy, paste or select all in the field that has the focus (StillUI.fieldMenu). */
  edit: (command) => ipcRenderer.send('still:edit', command),
  windowState: () => ipcRenderer.invoke('win:state'),
  idleState: () => ipcRenderer.invoke('sys:idle'),
  onWindowState: (cb) => ipcRenderer.on('win:state', (_e, s) => cb(s)),
  /** { kind: laptop | desktop | tablet, out: { kind, name } | null } (desktop/audio-out.js). */
  deviceInfo: () => ipcRenderer.invoke('device:info'),
  onDeviceOut: (cb) => ipcRenderer.on('device:out', (_e, o) => cb(o)),
  /** The shared Still packs folder (desktop/packs-folder.js): { state, app, files, hash }, a compare and swap write
      ({ state, app, files, expect } gives { ok, hash } or { conflict }), and word of outside changes. */
  packsLoad: () => ipcRenderer.invoke('packs:load'),
  packsSave: (data) => ipcRenderer.invoke('packs:save', data),
  onPacksChanged: (cb) => ipcRenderer.on('packs:changed', () => cb()),
  /** This computer's module approvals (packs/approvals.json): the file, a write of only what changed, word of changes. */
  approvalsRead: () => ipcRenderer.invoke('approvals:read'),
  approvalsWrite: (changes) => ipcRenderer.invoke('approvals:write', changes),
  onApprovalsChanged: (cb) => ipcRenderer.on('approvals:changed', () => cb()),
  /** Devices: a call to the computer's sync service (still-ecosystem ui/sync/service.mjs); rejects with its code. */
  // Its service is a systemd one: no Devices where there is none.
  ...(process.platform === 'linux' ? { sync: (name, args) => ipcRenderer.invoke('sync:call', name, args || {}).then((a) => {
    if (a?.ok) return a.result;
    throw Object.assign(new Error(a?.error || 'failed'), { code: a?.error || 'failed' });
  }) } : {}),
  /** The computer's Do Not Disturb and other apps' media, for a pack's sounds (still-quiet.mjs). */
  quietWatch: (tell) => {
    const hear = (_e, quiet) => tell(quiet);
    ipcRenderer.on('still:quiet', hear);
    ipcRenderer.send('still:quiet', true);
    return () => { ipcRenderer.send('still:quiet', false); ipcRenderer.off('still:quiet', hear); };
  },
  /** Called with the window's size in percent after Ctrl+Plus, Ctrl+Minus or Ctrl+0. */
  onSize: (cb) => { sized.add(cb); },
  pickMusic: (words) => ipcRenderer.invoke('pick:music', words),
  pickExports: (words) => ipcRenderer.invoke('pick:exports', words),
  /** Without a home: what a pasted Spotify or Apple Music text offers, and one playlist or a pile of songs read whole. */
  bringLook: (text) => ipcRenderer.invoke('bring:look', text),
  bringRead: (want) => ipcRenderer.invoke('bring:read', want),
  scanDownloads: () => ipcRenderer.invoke('scan:downloads'),
  /** What the app was opened with, once ([{ path, name, size }]), and word that more came (a second start). */
  openedFiles: () => ipcRenderer.invoke('files:opened'),
  onOpened: (cb) => ipcRenderer.on('files:opened', () => cb()),
  readFile: (p) => ipcRenderer.invoke('file:read', p),
  exists: (p) => ipcRenderer.invoke('file:exists', p),
  showInFolder: (p) => ipcRenderer.send('file:show', p),
  fileUrl: (p) => (p.length > LONG ? `still-file://song/${encodeURIComponent(p)}` : fileUrl(p)),
  /** What is in the folders among these paths: { path: songs }. */
  filesIn: (paths) => ipcRenderer.invoke('files:in', paths),
  /** A file dropped or picked in the page: its path, which the page may read from now on (page-files.js). */
  pathFor: (file) => {
    const p = webUtils.getPathForFile(file);
    if (p) ipcRenderer.send('file:given', p);
    return p;
  },
  /** The listening files (desktop/listening-files.js): their state { ready, have, total, busy, error, dir, kind,
      removable, wanted }, get them (only after a yes), stop, remove, another folder, and word of every change. */
  listening: {
    state: () => ipcRenderer.invoke('listening:state'),
    get: () => ipcRenderer.invoke('listening:get'),
    stop: () => ipcRenderer.invoke('listening:stop'),
    remove: () => ipcRenderer.invoke('listening:remove'),
    pick: (title) => ipcRenderer.invoke('listening:pick', title),
    onState: (cb) => ipcRenderer.on('listening:state', (_e, v) => cb(v)),
  },
  embedAudio: (windows) => ipcRenderer.invoke('embed:audio', windows),
  ...(FFMPEG ? {
    measureSong: (src) => ipcRenderer.invoke('song:measure', src),
    autoSong: (src) => ipcRenderer.invoke('song:auto', src),
    listenSong: (src) => ipcRenderer.invoke('song:listen', src),
    impactsOf: (src) => ipcRenderer.invoke('song:impacts', src),
  } : {}),
  embedClapText: (texts) => ipcRenderer.invoke('embed:clapText', texts),
  embedGemma: (texts, mode) => ipcRenderer.invoke('embed:gemma', texts, mode),
  embedGemmaAudio: (pcm) => ipcRenderer.invoke('embed:gemmaAudio', pcm),
  homeFind: () => ipcRenderer.invoke('home:find'),
  homeHello: (base) => ipcRenderer.invoke('home:hello', base),
  /** This computer as the home (home-host.js): on(true), off(false), or how it stands; its address for a phone. */
  homeHere: (on) => ipcRenderer.invoke('home:here', on),
  homeAddress: () => ipcRenderer.invoke('home:address'),
  onHomeHere: (cb) => ipcRenderer.on('home:here', (_e, v) => cb(v)),
  homeFetch: (base, route, opts) => ipcRenderer.invoke('home:fetch', base, route, opts),
  homeUpload: (base, token, id, file, meta) => ipcRenderer.invoke('home:upload', base, token, id, file, meta),
  deviceName: () => ipcRenderer.invoke('device:name'),
  // The profile this window runs on (Still Connect: a copy of a profile elsewhere is another device).
  profile: (process.argv.find((a) => a.startsWith('--user-data-dir=')) || '').slice('--user-data-dir='.length),
  accountStatus: (o) => ipcRenderer.invoke('account:status', o),
  accountSet: (o) => ipcRenderer.invoke('account:set', o),
  accountSignIn: (o) => ipcRenderer.invoke('account:signin', o),
  accountSignOut: (o) => ipcRenderer.invoke('account:signout', o),
  mirrorPick: (current, words) => ipcRenderer.invoke('mirror:pick', current, words),
  mirrorFree: (dir, opts) => ipcRenderer.invoke('mirror:free', dir, opts),
  mirrorDefault: () => ipcRenderer.invoke('mirror:default'),
  mirrorAbort: () => ipcRenderer.invoke('mirror:abort'),
  mirrorOwn: (dir, list) => ipcRenderer.invoke('mirror:own', dir, list),
  mirrorAsk: (next) => ipcRenderer.invoke('mirror:ask', next),
  mirrorGet: (job) => ipcRenderer.invoke('mirror:get', job),
  mirrorDrop: (dir, p) => ipcRenderer.invoke('mirror:drop', dir, p),
  mirrorMove: (from, to, p) => ipcRenderer.invoke('mirror:move', from, to, p),
  onCommand: (cb) => ipcRenderer.on('cmd', (_e, c, at) => cb(c, at)),
  notify: (n) => ipcRenderer.send('notify', n),
  // Settings, Updates (desktop/updates.js).
  updates: {
    state: () => ipcRenderer.invoke('upd:state'),
    check: () => ipcRenderer.invoke('upd:check'),
    setAuto: (on) => ipcRenderer.invoke('upd:auto', on),
    restart: () => ipcRenderer.invoke('upd:restart'),
    /** The previous build from the next start on, and that taken back before it. */
    goBack: () => ipcRenderer.invoke('upd:back'),
    stay: () => ipcRenderer.invoke('upd:stay'),
    toNewest: () => ipcRenderer.invoke('upd:newest'),
    playing: (on) => ipcRenderer.send('upd:playing', on),
    whatsNew: () => ipcRenderer.invoke('upd:whatsnew'),
    onState: (cb) => ipcRenderer.on('upd:state', (_e, v) => cb(v)),
  },
});
