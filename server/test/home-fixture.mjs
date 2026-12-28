import fsp from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import net from 'node:net';
import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const freePort = () => new Promise((ok) => { const s = net.createServer().listen(0, '127.0.0.1', () => { const { port } = s.address(); s.close(() => ok(port)); }); });

/** A home in a throwaway folder. `again`: the folder of one stopped before, started a second time. `env`: more for its environment. */
export async function startHome(t, seed, { again, env } = {}) {
  const dir = again || await fsp.mkdtemp(path.join(os.tmpdir(), 'still-home-'));
  const music = path.join(dir, 'music'), data = path.join(dir, 'data');
  await fsp.mkdir(music, { recursive: true });
  await seed?.(music, data);
  const port = await freePort();
  const child = spawn(process.execPath, [path.join(HERE, '..', 'home.mjs')], {
    env: { ...process.env, STILL_MUSIC_DATA: data, STILL_MUSIC_LIBRARY: music, STILL_MUSIC_PORT: String(port), STILL_MUSIC_NAME: 'Test home', STILL_MUSIC_OWNER: 'owner@example.com', STILL_MUSIC_MODELS: path.join(dir, 'models'), ...env },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let out = '';
  child.stdout.on('data', (b) => { out += b; });
  child.stderr.on('data', (b) => { out += b; });
  const gone = new Promise((r) => child.once('exit', r));
  const stop = () => { child.kill('SIGTERM'); return gone; };
  t.after(async () => { await stop(); await fsp.rm(dir, { recursive: true, force: true }); });
  const base = `http://127.0.0.1:${port}`;
  for (let i = 0; i < 100 && child.exitCode == null; i++) {
    if (await fetch(`${base}/api/hello`).then((r) => r.ok, () => false)) return { base, log: () => out, dir, music, data, child, stop };
    await sleep(100);
  }
  throw new Error(`the home did not start: ${out}`);
}

/** What a paired device does: `ask(route, body)` posts JSON (or gets), `scan()` looks through the folder, `library()` is all of it. */
export async function pairWith(base, device = 'Studio') {
  const { token } = await (await fetch(`${base}/api/pair`, { method: 'POST', body: JSON.stringify({ device }) })).json();
  const headers = { authorization: `Bearer ${token}` };
  const ask = async (route, body) => (await fetch(base + route, body === undefined ? { headers } : { method: 'POST', headers, body: JSON.stringify(body) })).json();
  return { token, headers, ask, library: () => ask('/api/library'), scan: () => ask('/api/scan', {}) };
}
