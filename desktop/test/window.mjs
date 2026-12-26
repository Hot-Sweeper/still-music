// The real window for tests: this desktop app in Electron with no display, no sound and nothing of the
// person's (its own profile, home folder, packs folder; no session bus, so no media keys and no messages),
// driven over the DevTools protocol. null where no Electron is near.
import fs from 'node:fs';
import fsp from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const DESKTOP = path.join(HERE, '..');
export const electron = [process.env.STILL_ELECTRON, path.join(DESKTOP, 'node_modules', 'electron', 'dist', process.platform === 'win32' ? 'electron.exe' : 'electron')].find((f) => f && fs.existsSync(f)) || null;
export const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** Asks `ask` until it says something true. */
export async function until(what, ask, ms = 30000) {
  const end = Date.now() + ms;
  for (;;) {
    const v = await ask();
    if (v) return v;
    if (Date.now() > end) throw new Error(`never came: ${what}`);
    await sleep(100);
  }
}

/** A throwaway place for one window: starts of it share the profile, as on a computer. */
export async function place(t) {
  const dir = await fsp.mkdtemp(path.join(os.tmpdir(), 'still-window-'));
  t.after(() => fsp.rm(dir, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 }));
  for (const d of ['home', 'run', 'tmp']) await fsp.mkdir(path.join(dir, d), { recursive: true, mode: 0o700 });
  return dir;
}

/** Starts the app there. `args`: files to open; `homes`: the test home's address; `page`: this address in a plain
    window instead, as in a browser. */
export function start(dir, { args = [], homes = 'http://127.0.0.1:9', page, env: more = {} } = {}) {
  let what = DESKTOP;
  if (page) {
    what = path.join(dir, 'browser');
    fs.mkdirSync(what, { recursive: true });
    fs.writeFileSync(path.join(what, 'package.json'), '{"name":"browser","main":"main.js"}');
    fs.writeFileSync(path.join(what, 'main.js'), `const { app, BrowserWindow } = require('electron');
app.setPath('userData', ${JSON.stringify(path.join(dir, 'browser-profile'))});
let win; // held on to, else it is collected and the app ends. A frame crashes Electron 43 on the headless platform.
app.whenReady().then(() => { win = new BrowserWindow({ show: false, frame: false, width: 1280, height: 800, webPreferences: { sandbox: true, backgroundThrottling: false } }); win.loadURL(${JSON.stringify(page)}); });
`);
  }
  const env = {
    PATH: process.env.PATH, LANG: 'en_US.UTF-8', HOME: path.join(dir, 'home'), TMPDIR: path.join(dir, 'tmp'),
    XDG_CONFIG_HOME: path.join(dir, 'config'), XDG_DATA_HOME: path.join(dir, 'data'), XDG_CACHE_HOME: path.join(dir, 'cache'),
    XDG_STATE_HOME: path.join(dir, 'state'), XDG_RUNTIME_DIR: path.join(dir, 'run'),
    DBUS_SESSION_BUS_ADDRESS: 'unix:path=/nonexistent', PULSE_SERVER: 'unix:/nonexistent', PIPEWIRE_REMOTE: '/nonexistent',
    STILL_MUSIC_PROFILE: path.join(dir, 'profile'), STILL_PACKS_DIR: path.join(dir, 'packs'), STILL_NO_SYNC: '1', STILL_MUSIC_HOMES: homes,
    GIT_OPTIONAL_LOCKS: '0', ...more,
  };
  const p = spawn(electron, ['--ozone-platform=headless', '--disable-gpu', '--disable-audio-output', '--remote-debugging-port=0', '--lang=en-US', what, ...args], { env, cwd: dir, stdio: ['ignore', 'pipe', 'pipe'] });
  const app = { p, out: '', blocked: [], errors: [] };
  p.stdout.on('data', (b) => { app.out += b; });
  p.stderr.on('data', (b) => { app.out += b; });
  app.gone = new Promise((r) => p.once('exit', r));
  app.stop = async () => { p.kill('SIGTERM'); await Promise.race([app.gone, sleep(8000).then(() => p.kill('SIGKILL'))]); await app.gone; };
  return app;
}

/** Holds on to the app's page: `app.run(fn, ...args)` runs a function in it; what the content policy stopped is in app.blocked. */
export async function hold(app) {
  const ended = () => { if (app.p.exitCode != null || app.p.signalCode) throw new Error(`it ended (${app.p.signalCode || app.p.exitCode}): ${app.out.slice(-800)}`); };
  const base = await until('the DevTools address', () => app.out.match(/DevTools listening on ws:\/\/([^/\s]+)/)?.[1] || ended(), 60000);
  const pages = () => fetch(`http://${base}/json/list`).then((r) => r.json()).catch(() => ended() || []);
  const page = await until('the page', async () => (await pages()).find((x) => x.type === 'page' && /\/index\.html/.test(x.url)), 60000);
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((ok, no) => { ws.onopen = ok; ws.onerror = no; });
  let n = 0;
  const waiting = new Map();
  ws.onclose = () => { for (const w of waiting.values()) w.no(new Error('the window closed')); };
  // Electron's own hiccup on a busy machine: a frame that is gone before its preload ran. Nothing of the app's.
  const electrons = (text) => /sandboxed_renderer\.bundle\.js script failed|'preloadScripts' of 'binding\.startupData'/.test(text);
  ws.onmessage = (e) => {
    const m = JSON.parse(e.data);
    if (m.id) { const w = waiting.get(m.id); waiting.delete(m.id); return m.error ? w.no(new Error(m.error.message)) : w.ok(m.result); }
    if (m.method === 'Log.entryAdded') { const { level, text, source } = m.params.entry; if (/Content Security Policy/.test(text)) app.blocked.push(text); else if (level === 'error') app.errors.push(`${source}: ${text}`); }
    if (m.method === 'Runtime.exceptionThrown') app.errors.push(m.params.exceptionDetails.exception?.description || m.params.exceptionDetails.text);
    if (m.method === 'Runtime.consoleAPICalled' && ['error', 'warning'].includes(m.params.type)) { const text = m.params.args.map((a) => a.value ?? a.description).join(' '); if (!electrons(text)) app.errors.push(text); }
  };
  app.send = (method, params = {}) => new Promise((ok, no) => { if (ws.readyState !== 1) return no(new Error('the window is closed')); const id = ++n; waiting.set(id, { ok, no }); ws.send(JSON.stringify({ id, method, params })); });
  app.run = async (fn, ...args) => {
    const r = await app.send('Runtime.evaluate', { expression: `(${fn})(...${JSON.stringify(args)})`, awaitPromise: true, returnByValue: true, userGesture: true });
    if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description || r.exceptionDetails.text);
    return r.result.value;
  };
  /** Asks the page until it says something true; what it shows and complains about comes with the failure. */
  app.until = (what, fn, ...args) => until(what, () => app.run(fn, ...args).catch(() => null)).catch(async (err) => {
    const shown = await app.run(() => `${document.title}\n${document.body.innerText.slice(0, 600)}`).catch(String);
    throw new Error([err.message, shown, ...app.errors.slice(-5), ...app.blocked.slice(-5)].join('\n'));
  });
  await app.send('Runtime.enable');
  await app.send('Log.enable');
  // A screen nobody sees is small: the page gets a computer's window, not the phone layout.
  await app.send('Emulation.setDeviceMetricsOverride', { width: 1280, height: 800, deviceScaleFactor: 1, mobile: false });
  // The address is known before its page is there.
  await app.until('its page', () => /\/index\.html/.test(location.href) && document.readyState !== 'loading');
  return app;
}
