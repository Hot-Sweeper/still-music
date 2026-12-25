// Songs kept on this computer (desktop/keep-files.js): the default folder, free names next to
// the person's own files, pause and resume from the .part, a restart, a home that goes away
// halfway, and removing only copies this app made.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import http from 'node:http';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const { createKeepFiles } = require('../keep-files.js');
const SONG = Buffer.alloc(400 * 1024, 7);

/** A small home: /api/songs/:id with Range, slow when asked, gone for `gone`. */
async function home(t, { slow = 0, cut = 0 } = {}) {
  let cutOnce = cut;
  const srv = http.createServer(async (req, res) => {
    const id = req.url.split('/').pop();
    if (req.headers.authorization !== 'Bearer tok') { res.writeHead(401); return res.end(); }
    if (id === 'song-gone') { res.writeHead(404); return res.end(); }
    const m = /bytes=(\d+)-/.exec(req.headers.range || '');
    const from = m ? +m[1] : 0;
    res.writeHead(m ? 206 : 200, { 'content-length': SONG.length - from });
    for (let i = from; i < SONG.length; i += 16 * 1024) {
      // Home goes away halfway once: the connection breaks.
      if (cutOnce && i >= cutOnce) { cutOnce = 0; return res.destroy(); }
      if (!res.write(SONG.subarray(i, Math.min(SONG.length, i + 16 * 1024)))) await new Promise((r) => res.once('drain', r));
      if (slow) await new Promise((r) => setTimeout(r, slow));
    }
    res.end();
  });
  await new Promise((r) => srv.listen(0, '127.0.0.1', r));
  t.after(() => new Promise((r) => { srv.closeAllConnections(); srv.close(r); }));
  return `http://127.0.0.1:${srv.address().port}`;
}
async function space(t) {
  const dir = await fs.mkdtemp(path.join(os.tmpdir(), 'keep-'));
  t.after(() => fs.rm(dir, { recursive: true, force: true }));
  const music = path.join(dir, 'Music');
  await fs.mkdir(music);
  return { dir, music, conf: path.join(dir, 'data', 'keep-files.json') };
}
const job = (base, dir, extra = {}) => ({ base, token: 'tok', id: 'song-aaaa1111', dir, artist: 'Band', file: 'Song.mp3', size: SONG.length, ...extra });

test('the default folder is Still Music in the Music folder, and free space is that of its drive before it exists', async (t) => {
  const { music, conf } = await space(t);
  const k = createKeepFiles({ conf, music });
  assert.equal(k.defaultDir(), path.join(music, 'Still Music'));
  assert.equal(await k.free(k.defaultDir()), null, 'a picked folder that is not there says so');
  assert.ok((await k.free(k.defaultDir(), { create: true })) > 0);
});

test('a file of his own with the same name is never overwritten, adopted or deleted', async (t) => {
  const { music, conf } = await space(t);
  const base = await home(t);
  const k = createKeepFiles({ conf, music });
  const dir = k.defaultDir();
  const own = path.join(dir, 'Band', 'Song.mp3');
  await fs.mkdir(path.dirname(own), { recursive: true });
  // The same size too: the old mirror took such a file as the copy.
  await fs.writeFile(own, Buffer.alloc(SONG.length, 1));
  const r = await k.get(job(base, dir));
  assert.equal(r.path, path.join(dir, 'Band', 'Song (2).mp3'));
  assert.deepEqual(await fs.readFile(r.path), SONG);
  assert.deepEqual(await fs.readFile(own), Buffer.alloc(SONG.length, 1));
  assert.equal(await k.drop(dir, own), false);
  assert.ok(await fs.stat(own));
  // Asked again (a restart, a library reloaded): the same copy, not a third.
  assert.equal((await k.get(job(base, dir))).path, r.path);
  assert.equal(await k.drop(dir, r.path), true);
  await assert.rejects(fs.stat(r.path));
  assert.ok(await fs.stat(own), 'his file is still there');
  assert.equal(await k.drop(dir, '/etc/passwd'), false);
});

test('pause aborts the download, the .part stays, and it goes on from there after a restart', async (t) => {
  const { music, conf } = await space(t);
  const base = await home(t, { slow: 15 });
  const k = createKeepFiles({ conf, music });
  const dir = k.defaultDir();
  const going = k.get(job(base, dir));
  await new Promise((r) => setTimeout(r, 120));
  assert.equal(k.abort(), 1);
  await assert.rejects(going, (err) => err.name === 'AbortError');
  const part = path.join(dir, 'Band', 'Song.mp3.part');
  const half = (await fs.stat(part)).size;
  assert.ok(half > 0 && half < SONG.length, `part ${half}`);
  // A restart: a new instance reads what it wrote down and resumes the same file.
  const again = createKeepFiles({ conf, music });
  const r = await again.get(job(base, dir));
  assert.equal(r.path, path.join(dir, 'Band', 'Song.mp3'));
  assert.deepEqual(await fs.readFile(r.path), SONG);
  await assert.rejects(fs.stat(part));
  assert.equal(await again.ours(r.path), true);
});

test('home gone halfway: it fails, and the next try resumes and finishes', async (t) => {
  const { music, conf } = await space(t);
  const base = await home(t, { cut: 200 * 1024 });
  const k = createKeepFiles({ conf, music });
  const dir = k.defaultDir();
  await assert.rejects(k.get(job(base, dir)));
  const r = await k.get(job(base, dir));
  assert.deepEqual(await fs.readFile(r.path), SONG);
});

test('a song home no longer has leaves nothing behind', async (t) => {
  const { music, conf } = await space(t);
  const base = await home(t);
  const k = createKeepFiles({ conf, music });
  assert.deepEqual(await k.get(job(base, k.defaultDir(), { id: 'song-gone' })), { gone: true });
  const left = JSON.parse(await fs.readFile(conf, 'utf8'));
  assert.deepEqual(left.files, {});
});

test('copies made before keep-files.json are taken as ours; moving takes free names at the new place', async (t) => {
  const { dir: root, music, conf } = await space(t);
  const base = await home(t);
  const old = path.join(root, 'Picked');
  const copy = path.join(old, 'Band', 'Old.mp3');
  await fs.mkdir(path.dirname(copy), { recursive: true });
  await fs.writeFile(copy, SONG);
  const k = createKeepFiles({ conf, music });
  assert.equal(await k.own(old, [{ id: 'song-old11111', path: copy }, { id: 'x', path: '/elsewhere/a.mp3' }]), true);
  assert.equal(await k.ours(copy), true);
  assert.equal(await k.ours('/elsewhere/a.mp3'), false);
  // The new folder has a file of his under that name already.
  const to = k.defaultDir();
  await fs.mkdir(path.join(to, 'Band'), { recursive: true });
  await fs.writeFile(path.join(to, 'Band', 'Old.mp3'), 'his');
  const moved = await k.move(old, to, copy);
  assert.equal(moved, path.join(to, 'Band', 'Old (2).mp3'));
  assert.equal(await fs.readFile(path.join(to, 'Band', 'Old.mp3'), 'utf8'), 'his');
  assert.equal(await k.move(old, to, path.join(to, 'Band', 'Old.mp3')), null, 'his own file is not moved');
  // A file already there and done is used as it is.
  assert.equal((await k.get({ ...job(base, to), id: 'song-old11111', file: 'Old.mp3' })).path, moved);
});

test('what was asked to keep is written at once and read again after a restart', async (t) => {
  const { music, conf } = await space(t);
  const k = createKeepFiles({ conf, music });
  assert.equal(await k.ask(), null);
  await k.ask({ 'keep-all': true, 'keep-paused': true, 'keep-ids': ['song-aaaa1111'] });
  const again = createKeepFiles({ conf, music });
  const got = await again.ask();
  assert.equal(got['keep-all'], true);
  assert.equal(got['keep-paused'], true);
  assert.deepEqual(got['keep-ids'], ['song-aaaa1111']);
  assert.ok(got.at > 0);
});
