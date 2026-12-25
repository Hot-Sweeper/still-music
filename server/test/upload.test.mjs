// Songs a device sends home (PUT /api/songs/:id): what was heard comes in one header, however long
// the names are, and an upload that is cut off leaves nothing behind.
// Run: node --test server/test/
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import http from 'node:http';
import path from 'node:path';
import { startHome, pairWith } from './home-fixture.mjs';

const vec = (n) => Buffer.alloc(n, 0x5a).toString('base64');
/** What a computer knows about a song it heard, about as long as the real thing (app/home.js, packTrack). */
const heard = (extra) => ({ title: 'Song', artist: 'Band', album: '', format: 'MP3', added: 5, duration: 200, clap: vec(512 * 4), eg: vec(768 * 4), name: vec(768 * 4), ...extra });
const put = (base, me, id, meta, body = Buffer.alloc(2000, 3)) => fetch(`${base}/api/songs/${id}`, {
  method: 'PUT', body,
  // A proxy such as tailscale serve adds a few hundred bytes of its own.
  headers: { ...me.headers, 'x-still-meta': Buffer.from(JSON.stringify(meta)).toString('base64'), 'x-padding': 'x'.repeat(400) },
});

test('a song heard before is taken with a long name, a Japanese one and without a cover', async (t) => {
  const { base, music } = await startHome(t);
  const me = await pairWith(base);
  const peaks = Array.from({ length: 48 }, (_, i) => i / 48);
  const metas = {
    'song-long-1': heard({ title: 'Symphony No. 9 in D minor, Op. 125 "Choral", IV. Finale: Presto, Allegro assai '.repeat(3), peaks }),
    'song-kana-1': heard({ title: '夜に駆ける'.repeat(12), artist: 'ずっと真夜中でいいのに。', album: '潜潜話'.repeat(20), peaks }),
  };
  for (const [id, meta] of Object.entries(metas)) {
    assert.ok(Buffer.from(JSON.stringify(meta)).toString('base64').length > 14000, 'as heavy as the real thing');
    assert.equal((await put(base, me, id, meta)).status, 201);
  }
  const lib = await me.library();
  for (const [id, meta] of Object.entries(metas)) {
    const got = lib.tracks.find((x) => x.id === id);
    assert.equal(got.title, meta.title);
    assert.equal(got.clap, meta.clap);
  }
  assert.equal((await fs.readdir(path.join(music, 'Still Music'))).length, 2);
});

test('an upload that is cut off leaves nothing, and the next one takes its name', async (t) => {
  const { base, music, child } = await startHome(t);
  const me = await pairWith(base);
  const meta = { title: 'Cut', artist: 'Band', file: 'Cut.mp3' };
  const dir = path.join(music, 'Still Music', 'Band');
  await new Promise((ok) => {
    const req = http.request(`${base}/api/songs/song-cut-1`, { method: 'PUT', headers: { ...me.headers, 'content-length': 100000, 'x-still-meta': Buffer.from(JSON.stringify(meta)).toString('base64') } });
    req.on('error', ok);
    req.write(Buffer.alloc(30000, 1), () => setTimeout(() => req.destroy(new Error('gone')), 100));
  });
  for (let i = 0; i < 40 && (await fs.readdir(dir)).length; i++) await new Promise((r) => setTimeout(r, 50));
  assert.deepEqual(await fs.readdir(dir), []);
  if (process.platform === 'linux') {
    const open = await Promise.all((await fs.readdir(`/proc/${child.pid}/fd`)).map((fd) => fs.readlink(`/proc/${child.pid}/fd/${fd}`).catch(() => '')));
    assert.deepEqual(open.filter((x) => x.includes('Cut.mp3')), []);
  }
  assert.equal((await put(base, me, 'song-cut-1', meta)).status, 201);
  await me.scan();
  assert.deepEqual((await me.library()).tracks.map((x) => [x.id, x.file]), [['song-cut-1', 'Cut.mp3']]);
});

test('two songs of one name sent at the same moment both arrive', async (t) => {
  const { base, music } = await startHome(t);
  const me = await pairWith(base);
  const meta = { title: 'Intro', artist: 'Band', file: 'Intro.mp3' };
  const sent = await Promise.all([1, 2, 3].map((n) => put(base, me, `song-intro-${n}`, meta, Buffer.alloc(400000 + n, n))));
  assert.deepEqual(sent.map((r) => r.status), [201, 201, 201]);
  assert.deepEqual((await fs.readdir(path.join(music, 'Still Music', 'Band'))).sort(), ['Intro (2).mp3', 'Intro (3).mp3', 'Intro.mp3']);
  const lib = await me.library();
  for (const n of [1, 2, 3]) {
    const got = Buffer.from(await (await fetch(`${base}/api/songs/song-intro-${n}`, { headers: me.headers })).arrayBuffer());
    assert.deepEqual([got.length, got[0], got.at(-1)], [400000 + n, n, n]);
    assert.equal(lib.tracks.find((x) => x.id === `song-intro-${n}`).size, 400000 + n);
  }
});
