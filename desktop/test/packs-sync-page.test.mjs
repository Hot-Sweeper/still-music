// Sync in Still Music's desktop shell and Packs page (still-ecosystem plans/ROUND2-ADOPT.md, Sync,
// points 12 and 25): every call of the service is let through, and the Packs page names a pack whose
// file never came, with Remove. The page runs in Electron with no window and no display.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const electron = [process.env.STILL_ELECTRON, path.join(here, '..', 'node_modules', 'electron', 'dist', 'electron')].find((f) => f && fs.existsSync(f));

test('the shell lets every call of the sync service through, pack.remove too', () => {
  const main = fs.readFileSync(path.join(here, '..', 'main.js'), 'utf8');
  const list = main.match(/const SYNC_CALLS = new Set\(\[([^\]]*)\]\)/)?.[1];
  assert.ok(list, 'SYNC_CALLS is there');
  const calls = [...list.matchAll(/'([a-z.]+)'/g)].map((m) => m[1]).sort();
  assert.deepEqual(calls, ['connect.ask', 'connect.cancel', 'connect.confirm', 'connect.start', 'disconnect', 'disconnect.flush', 'disconnect.undo', 'held.answer', 'home.set', 'install', 'pack.remove', 'status', 'sync.now']);
});

test('the Packs page names a pack whose file never came, and Remove asks the service', { skip: !electron && 'no Electron near' }, async () => {
  const env = { ...process.env, ELECTRON_DISABLE_SECURITY_WARNINGS: '1' };
  delete env.DISPLAY;
  delete env.WAYLAND_DISPLAY;
  delete env.ELECTRON_RUN_AS_NODE;
  const r = await new Promise((resolve) => {
    const p = spawn(electron, ['--ozone-platform=headless', '--no-sandbox', '--disable-gpu', path.join(here, 'packs-sync-page.cjs')], { env, stdio: ['ignore', 'pipe', 'pipe'] });
    let out = '';
    p.stdout.on('data', (c) => { out += c; });
    p.stderr.on('data', () => {});
    const t = setTimeout(() => p.kill('SIGKILL'), 40000);
    p.on('exit', () => { clearTimeout(t); resolve(out); });
  });
  const line = r.split('\n').find((l) => l.startsWith('RESULT '));
  assert.ok(line, 'the page answered');
  const out = JSON.parse(line.slice(7));
  assert.equal(out.error, undefined, out.error);
  assert.deepEqual(out, { shown: 'Moss', button: 'Remove', removed: true });
});
