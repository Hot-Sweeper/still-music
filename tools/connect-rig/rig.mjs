// Live handover rig (docs/connect-handoff.md): a throwaway home on a free port with its own data in
// /dev/shm, a hidden desktop copy (its own STILL_MUSIC_PROFILE, PULSE_SINK=agent-muted, xvfb), an ideal
// phone (peer.mjs). Never touches the real home or profile; everything is removed at the end.
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { page } from './cdp.mjs';

const REPO = fileURLToPath(new URL('../..', import.meta.url));
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const scratch = fs.mkdtempSync(path.join(process.env.STILL_RIG_ROOT || '/dev/shm', 'still-rig-'));
const procs = [];
function launchRig(name, command, args, env) {
  const logs = ['.log', '.err'].map(ext => fs.openSync(path.join(scratch, name + ext), 'w'));
  try {
    const child = spawn(command, args, { detached: true, env, stdio: ['ignore', ...logs] });
    procs.push(child);
    return child;
  } finally {
    // Open file handles keep the scratch directory alive on NTFS.
    logs.forEach(fd => fs.closeSync(fd));
  }
}
export const log = (...a) => console.log(new Date().toISOString().slice(11, 23), ...a);
export async function cleanup() {
  for (const p of procs) { try { process.kill(-p.pid, 'SIGTERM'); } catch {} }
  await sleep(800);
  for (const p of procs) { try { process.kill(-p.pid, 'SIGKILL'); } catch {} }
  await fs.promises.rm(scratch, { recursive: true, force: true, maxRetries: 3 });
}
export async function startHome() {
  const port = 47000 + Math.floor(Math.random() * 900);
  for (const d of ['library', 'data']) fs.mkdirSync(path.join(scratch, d));
  const p = launchRig('home', process.execPath, [path.join(REPO, 'server/home.mjs')], {
    ...process.env, STILL_MUSIC_MODELS: path.join(scratch, 'models'), STILL_MUSIC_LIBRARY: path.join(scratch, 'library'),
    STILL_MUSIC_DATA: path.join(scratch, 'data'), STILL_MUSIC_PORT: String(port), STILL_MUSIC_NAME: 'Rig',
  });
  const base = `http://127.0.0.1:${port}`;
  for (let i = 0; i < 100; i++) { try { if ((await fetch(base + '/api/hello')).ok) break; } catch {} await sleep(150); }
  if (p.exitCode != null) throw new Error('Test home exited');
  const pair = async (device) => (await (await fetch(base + '/api/pair', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ device }) })).json()).token;
  return { base, pair };
}
export async function upload(base, token, id, file, meta) {
  const r = await fetch(`${base}/api/songs/${id}`, { method: 'PUT', duplex: 'half', headers: { authorization: `Bearer ${token}`, 'x-still-meta': Buffer.from(JSON.stringify(meta)).toString('base64') }, body: fs.readFileSync(file) });
  return r.status;
}
export async function desktop(name, base, token) {
  const prof = path.join(scratch, 'profile-' + name);
  fs.mkdirSync(prof);
  const wayland = process.env.STILL_RIG_WAYLAND === '1';
  if (wayland && !process.env.WAYLAND_DISPLAY) throw new Error('Needs a private Wayland display');
  const electron = process.env.STILL_RIG_ELECTRON || path.join(REPO, 'desktop/node_modules/electron/dist/electron');
  const launch = wayland ? [electron, '--ozone-platform=wayland'] : ['xvfb-run', '-a', '-s', '-screen 0 1600x1000x24', electron, '--ozone-platform=x11'];
  const p = launchRig(name, launch[0], [...launch.slice(1), path.join(REPO, 'desktop'), '--remote-debugging-port=0', '--autoplay-policy=no-user-gesture-required'], {
    ...process.env, HOME: prof, XDG_CONFIG_HOME: prof, XDG_CACHE_HOME: prof,
    STILL_MUSIC_MODELS: path.join(scratch, 'models'), STILL_MUSIC_PROFILE: prof, STILL_MUSIC_HOMES: base,
    PULSE_SINK: 'agent-muted', ELECTRON_ENABLE_LOGGING: '1',
  });
  // Connect only to this instance, even with other desktop tests running.
  const active = path.join(prof, 'DevToolsActivePort');
  for (let i = 0; i < 200 && p.exitCode == null && !fs.existsSync(active); i++) await sleep(100);
  if (!fs.existsSync(active)) throw new Error(fs.readFileSync(path.join(scratch, name + '.err'), 'utf8').slice(-1200));
  const pg = await page(Number(fs.readFileSync(active, 'utf8').split('\n')[0]));
  await sleep(1500);
  await pg.ev(`(() => { const s = (k, v) => localStorage.setItem('still-music-' + k, JSON.stringify(v));
    s('home', { base: ${JSON.stringify(base)}, name: 'Rig', token: ${JSON.stringify(token)}, rev: 0, at: 0 });
    s('debug', true); s('level', false); return true; })()`);
  await pg.send('Page.enable');
  await pg.send('Page.reload', { ignoreCache: true });
  await sleep(4000);
  return { pg, prof, log: path.join(scratch, name + '.log') };
}
export { scratch, sleep };
