// The shared Still packs folder (desktop/packs-folder.js): where it lives per platform, writes
// through an fsynced temp file and a rename under the folder's lock with compare and swap, files by
// fingerprint, and word of another app's changes only.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const { packsDir, createFolder, listsHash, lock, LOCK_STALE_MS, fingerprints } = require('../packs-folder.js');
const FP = 'a'.repeat(64);

test('the folder every Still app shares, per platform; tests and test profiles get their own', () => {
  const home = '/home/tim';
  assert.equal(packsDir({ env: {}, platform: 'linux', home }), '/home/tim/.local/share/still/packs');
  assert.equal(packsDir({ env: { XDG_DATA_HOME: '/x' }, platform: 'linux', home }), '/x/still/packs');
  assert.equal(packsDir({ env: { APPDATA: 'C:\\Users\\tim\\AppData\\Roaming' }, platform: 'win32', home }), path.join('C:\\Users\\tim\\AppData\\Roaming', 'Still', 'packs'));
  assert.equal(packsDir({ env: {}, platform: 'darwin', home }), '/home/tim/Library/Application Support/Still/packs');
  assert.equal(packsDir({ env: { STILL_MUSIC_PROFILE: '/p' }, platform: 'linux', home }), '/p/still-packs');
  assert.equal(packsDir({ env: { STILL_PACKS_DIR: '/q', STILL_MUSIC_PROFILE: '/p' }, platform: 'linux', home }), '/q');
});

test('save writes the pack by fingerprint, then both lists; load gives them back with their hash', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'packs-'));
  try {
    const f = createFolder({ dir, app: 'still-music' });
    const state = JSON.stringify({ v: 1, shared: { order: ['x'], packs: { x: { on: true } } }, installed: { x: { fingerprint: FP, source: 'file', added: 1 } }, removed: [] });
    const own = JSON.stringify({ v: 1, list: { follow: true }, user: { settings: {} } });
    const first = await f.load();
    assert.equal(first.state, null);
    assert.equal(first.hash, listsHash(null, null));
    const r = await f.save({ state, app: own, files: { [FP]: new Uint8Array([1, 2, 3]), nope: new Uint8Array([9]) }, expect: first.hash });
    assert.ok(r.ok);
    assert.deepEqual(fs.readdirSync(path.join(dir, 'files')), [`${FP}.stillpack`]);
    assert.ok(!fs.readdirSync(dir).some((n) => n.endsWith('.tmp') || n === '.lock'), 'no temp file or lock is left');
    // A file already there is never overwritten.
    await f.save({ files: { [FP]: new Uint8Array([7]) } });
    const got = await f.load();
    assert.equal(got.state, state);
    assert.equal(got.app, own);
    assert.equal(got.hash, r.hash);
    assert.equal(got.hash, listsHash(Buffer.from(state), Buffer.from(own)));
    assert.deepEqual([...got.files[FP]], [1, 2, 3]);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});

test('the lists go through an fsynced temp file and a rename, never a direct write', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'packs-'));
  const fsp = fs.promises;
  const seen = [];
  const orig = { open: fsp.open, rename: fsp.rename, writeFile: fsp.writeFile };
  fsp.open = async (p, flags, ...rest) => { seen.push(['open', path.basename(String(p)), flags]); const fh = await orig.open.call(fsp, p, flags, ...rest); const sync = fh.sync.bind(fh); fh.sync = async () => { seen.push(['sync', path.basename(String(p))]); return sync(); }; return fh; };
  fsp.rename = async (a, b) => { seen.push(['rename', path.basename(String(a)), path.basename(String(b))]); return orig.rename.call(fsp, a, b); };
  fsp.writeFile = async (p, ...rest) => { seen.push(['writeFile', path.basename(String(p))]); return orig.writeFile.call(fsp, p, ...rest); };
  try {
    const f = createFolder({ dir, app: 'still-music' });
    await f.save({ state: '{"v":1}', app: '{"v":1}', expect: (await f.load()).hash });
    for (const list of ['state.json', 'still-music.json']) {
      assert.ok(!seen.some(([op, name, flags]) => (op === 'open' && name === list && flags !== 'r') || (op === 'writeFile' && name === list)), `${list} is never written in place`);
      const rename = seen.find(([op, , to]) => op === 'rename' && to === list);
      assert.ok(rename && rename[1].endsWith('.tmp'), `${list} arrives by rename from a temp file`);
      assert.ok(seen.some(([op, name]) => op === 'sync' && name === rename[1]), `the temp file of ${list} is fsynced`);
    }
    // The renames happen under the folder's lock.
    const locked = seen.findIndex(([op, name, flags]) => op === 'open' && name === '.lock' && flags === 'wx');
    assert.ok(locked >= 0 && locked < seen.findIndex(([op]) => op === 'rename'));
  } finally {
    Object.assign(fsp, orig);
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test('compare and swap: a list changed since the read is a conflict and stays as the other app left it', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'packs-'));
  try {
    const f = createFolder({ dir, app: 'still-music' });
    await f.save({ state: '{"v":1,"by":"music"}' });
    const read = await f.load();
    fs.writeFileSync(path.join(dir, 'state.json'), '{"v":1,"by":"player"}');
    const r = await f.save({ state: '{"v":1,"by":"music again"}', expect: read.hash });
    assert.deepEqual(r, { conflict: true });
    assert.equal(fs.readFileSync(path.join(dir, 'state.json'), 'utf8'), '{"v":1,"by":"player"}');
    assert.ok(!fs.readdirSync(dir).some((n) => n.endsWith('.tmp') || n === '.lock'), 'the temp file and the lock go');
    const again = await f.save({ state: '{"v":1,"by":"music again"}', expect: (await f.load()).hash });
    assert.ok(again.ok);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});

test('the lock: a held one waits, a left over one (10 s) is taken away', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'packs-'));
  try {
    const p = path.join(dir, '.lock');
    fs.writeFileSync(p, '99999');
    await assert.rejects(lock(dir, { waitMs: 50 }), /locked/);
    const old = (Date.now() - LOCK_STALE_MS - 1000) / 1000;
    fs.utimesSync(p, old, old);
    const unlock = await lock(dir, { waitMs: 50 });
    assert.equal(fs.readFileSync(p, 'utf8'), String(process.pid));
    await unlock();
    assert.ok(!fs.existsSync(p));
    // Two savers at once: one after the other, both written.
    const f = createFolder({ dir, app: 'still-music' });
    const g = createFolder({ dir, app: 'still-player' });
    const [a, b] = await Promise.all([f.save({ app: '{"a":1}' }), g.save({ app: '{"b":1}' })]);
    assert.ok(a.ok && b.ok);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});

test('load names the files of both shapes of state.json', () => {
  const fp2 = 'b'.repeat(64);
  assert.deepEqual([...fingerprints({ installed: { x: { fingerprint: FP } }, removed: [{ installed: { fingerprint: fp2 } }] })].sort(), [FP, fp2]);
  assert.deepEqual([...fingerprints({ removed: [{ fingerprint: fp2 }] })], [fp2]);
});

test('watch tells of another app change, not of this app own writes', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'packs-'));
  try {
    const f = createFolder({ dir, app: 'still-music' });
    let told = 0;
    const stop = f.watch(() => { told++; });
    await new Promise((r) => setTimeout(r, 200));
    await f.save({ state: JSON.stringify({ v: 1, shared: { order: [] } }) });
    await new Promise((r) => setTimeout(r, 700));
    assert.equal(told, 0, 'its own write is not news');
    fs.writeFileSync(path.join(dir, 'state.json.other'), '{}');
    fs.renameSync(path.join(dir, 'state.json.other'), path.join(dir, 'state.json'));
    await new Promise((r) => setTimeout(r, 700));
    assert.equal(told, 1);
    stop();
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});
