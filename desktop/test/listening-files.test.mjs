// The listening files (desktop/listening-files.js) against a small stand-in server: nothing comes
// before a yes, a stopped or cut download goes on where it was, every file is checked, the old
// folder is only read, and Remove takes exactly what the app put there.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs/promises';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { createRequire } from 'node:module';

const { createListening, findFolder, ownFolder, oldFolder, at, whole, FILES } = createRequire(import.meta.url)('../listening-files.js');
const body = (n, seed) => crypto.createHash('shake256', { outputLength: n }).update(seed).digest();
const blobs = { 'a/one/config.json': body(300, '1'), 'b/two/onnx/big.onnx': body(400_000, '2'), 'b/two/onnx/last.onnx': body(5000, '3') };
const files = Object.entries(blobs).map(([k, b]) => {
  const [x, y, ...rest] = k.split('/');
  return { repo: `${x}/${y}`, rev: 'r1', file: rest.join('/'), size: b.length, sha256: crypto.createHash('sha256').update(b).digest('hex') };
});
const total = files.reduce((n, f) => n + f.size, 0);

/** A server that counts what it is asked; `slow` sends 20 kB every 20 ms, `cut` ends a body early once. */
async function stand(t, opt = {}) {
  const asked = [];
  const server = http.createServer(async (req, res) => {
    asked.push(`${req.url} ${req.headers.range || ''}`.trim());
    const key = req.url.slice(1).replace('/resolve/r1', '');
    let b = opt.wrong === key ? Buffer.alloc(blobs[key].length) : blobs[key];
    if (!b) { res.statusCode = 404; return res.end(); }
    const from = +(/bytes=(\d+)-/.exec(req.headers.range || '')?.[1] || 0);
    if (from) { res.statusCode = 206; b = b.subarray(from); }
    res.setHeader('content-length', b.length);
    if (opt.cut && b.length > 100_000) { opt.cut = false; res.write(b.subarray(0, 100_000)); return setTimeout(() => res.destroy(), 30); }
    if (!opt.slow) return res.end(b);
    for (let i = 0; i < b.length && !res.destroyed; i += 20_000) { res.write(b.subarray(i, i + 20_000)); await new Promise((r) => setTimeout(r, 20)); }
    res.end();
  });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  t.after(() => { server.closeAllConnections(); server.close(); });
  return { asked, base: `http://127.0.0.1:${server.address().port}` };
}
async function place(t) {
  const home = await fs.mkdtemp(path.join(os.tmpdir(), 'still-listening-'));
  t.after(() => fs.rm(home, { recursive: true, force: true }));
  return home;
}
const make = (home, source, more = {}) => createListening({ conf: path.join(home, 'profile', 'listening.json'), env: {}, home, platform: 'linux', files, source, spare: 0, retryMs: 40, ...more });
const put = async (dir) => { for (const f of files) { await fs.mkdir(path.dirname(at(dir, f)), { recursive: true }); await fs.writeFile(at(dir, f), blobs[`${f.repo}/${f.file}`]); } };
const until = async (ok) => { for (let i = 0; i < 400; i++) { if (ok()) return; await new Promise((r) => setTimeout(r, 10)); } assert.fail('waited too long'); };

test('the list is what a yes says: 603 MB', () => {
  assert.equal(Math.round(FILES.reduce((n, f) => n + f.size, 0) / 1e6), 603);
  assert.ok(FILES.every((f) => /^[0-9a-f]{64}$/.test(f.sha256) && /^[0-9a-f]{40}$/.test(f.rev)));
});

test('nothing is asked for before a yes, then every file comes and is checked', async (t) => {
  const home = await place(t), s = await stand(t), l = make(home, s.base);
  const v = await l.open();
  assert.deepEqual([v.ready, v.have, v.total, v.busy, v.kind], [false, 0, total, null, 'own']);
  assert.equal(v.dir, path.join(home, '.local', 'share', 'still-music', 'models'));
  await new Promise((r) => setTimeout(r, 80));
  assert.deepEqual(s.asked, []);
  assert.equal(await fs.stat(v.dir).catch(() => null), null, 'not even the folder');
  assert.equal((await l.get()).ready, true);
  assert.ok(await whole(v.dir, files));
  assert.equal(s.asked.length, 3);
  // The next start has them and asks for nothing.
  const again = make(home, s.base);
  assert.equal((await again.open()).ready, true);
  assert.equal(s.asked.length, 3);
});

test('Cancel keeps the part and rests, also over a restart; going on asks only for the rest', async (t) => {
  const home = await place(t), s = await stand(t, { slow: true }), l = make(home, s.base);
  await l.open();
  const got = l.get();
  await until(() => l.view().have > 60_000);
  const v = await l.stop();
  await got;
  assert.deepEqual([v.ready, v.busy, v.error, v.wanted], [false, null, null, false]);
  assert.ok(v.have > 60_000 && v.have < total);
  const n = s.asked.length;
  const next = make(home, s.base);
  assert.equal((await next.open()).have, v.have);
  await new Promise((r) => setTimeout(r, 100));
  assert.equal(s.asked.length, n, 'a cancelled download never goes on by itself');
  assert.equal((await next.get()).ready, true);
  assert.match(s.asked[n], /big\.onnx bytes=\d+-$/);
});

test('closing the app in the middle keeps the yes: the next start goes on by itself', async (t) => {
  const home = await place(t), s = await stand(t, { slow: true }), l = make(home, s.base);
  await l.open();
  const got = l.get();
  await until(() => l.view().have > 60_000);
  l.close();
  await got;
  const next = make(home, s.base);
  await next.open();
  await until(() => next.view().ready);
  assert.ok(await whole(next.view().dir, files));
});

test('a line cut in the middle goes on; a wrong file never counts', async (t) => {
  const home = await place(t), s = await stand(t, { cut: true }), l = make(home, s.base);
  await l.open();
  assert.equal((await l.get()).ready, true);
  assert.ok(s.asked.some((a) => /big\.onnx bytes=\d+-$/.test(a)));

  const other = await place(t), w = await stand(t, { wrong: 'b/two/onnx/last.onnx' }), m = make(other, w.base);
  await m.open();
  const v = await m.get();
  assert.deepEqual([v.ready, v.error], [false, 'broken']);
  assert.equal(await fs.stat(at(v.dir, files[2])).catch(() => null), null);
  m.close();
});

test('the old folder is used where it is, and never written, moved or deleted', async (t) => {
  const home = await place(t), s = await stand(t), old = oldFolder(home);
  await put(old);
  const l = make(home, s.base);
  const v = await l.open();
  assert.deepEqual([v.ready, v.kind, v.dir, v.removable], [true, 'old', old, false]);
  await l.remove();
  assert.ok(await whole(old, files));
  // Another folder: a copy, the old one stays.
  const to = path.join(home, 'Big drive');
  await fs.mkdir(to);
  const w = await l.use(to);
  assert.deepEqual([w.ready, w.dir, w.kind], [true, to, 'picked']);
  assert.ok(await whole(old, files));
  assert.deepEqual(s.asked, []);
});

test('half an old folder is left alone: the files go to the app\'s own folder', async (t) => {
  const home = await place(t), old = oldFolder(home);
  await put(old);
  await fs.rm(at(old, files[1]));
  const f = await findFolder({ env: {}, home, platform: 'linux', files });
  assert.deepEqual(f, { dir: path.join(home, '.local', 'share', 'still-music', 'models'), kind: 'own' });
  assert.equal((await findFolder({ env: { STILL_MUSIC_MODELS: '/x' }, home, platform: 'linux', picked: '/y', files })).dir, '/x');
  assert.equal(ownFolder({ env: { XDG_DATA_HOME: '/data' }, home, platform: 'linux' }), '/data/still-music/models');
});

test('another folder takes the files along; Remove takes only them', async (t) => {
  const home = await place(t), s = await stand(t), l = make(home, s.base);
  await l.open();
  await l.get();
  const own = l.view().dir, to = path.join(home, 'Music things');
  await fs.mkdir(path.join(to, 'b'), { recursive: true });
  await fs.writeFile(path.join(to, 'notes.txt'), 'mine');
  const v = await l.use(to);
  assert.deepEqual([v.ready, v.dir], [true, path.join(to, 'still-music-models')]);
  assert.equal(await whole(own, files), false);
  await fs.writeFile(path.join(v.dir, 'keep.txt'), 'mine');
  const gone = await l.remove();
  assert.deepEqual([gone.ready, gone.have], [false, 0]);
  assert.deepEqual((await fs.readdir(v.dir)), ['keep.txt']);
  assert.equal(await fs.readFile(path.join(to, 'notes.txt'), 'utf8'), 'mine');
  assert.equal(s.asked.length, 3, 'nothing came down twice');
});

test('a picked folder whose drive is gone is never made anew', async (t) => {
  const home = await place(t), s = await stand(t), l = make(home, s.base);
  await l.open();
  const to = path.join(home, 'drive', 'here');
  await fs.mkdir(to, { recursive: true });
  await l.use(to);
  await fs.rm(path.join(home, 'drive'), { recursive: true });
  const v = await l.get();
  l.close();
  assert.equal(v.error, 'folder');
  assert.equal(await fs.stat(to).catch(() => null), null);
  assert.deepEqual(s.asked, []);
});
