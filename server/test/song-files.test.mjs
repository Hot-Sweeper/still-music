// Which file is which song (server/song-files.mjs and the home's scan): a folder renamed by hand
// keeps its songs, one file is never two songs, and a song is only gone after two scans missed it.
// Run: node --test server/test/
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import path from 'node:path';
import { startHome, pairWith } from './home-fixture.mjs';
import { fileKey, sameSong, joinDoubles } from '../song-files.mjs';

const song = (dir, n, size = 1000 + n) => fs.mkdir(dir, { recursive: true }).then(() => fs.writeFile(path.join(dir, `Band - Song ${n}.mp3`), Buffer.alloc(size, n)));
const there = (file) => fs.access(file).then(() => true, () => false);
const byTitle = (lib) => Object.fromEntries(lib.tracks.map((x) => [x.title, x.id]));

test('on Windows two spellings of one name are one file', () => {
  assert.equal(fileKey('Still Music\\ABBA\\S.mp3', 'win32'), fileKey('Still Music\\Abba\\s.mp3', 'win32'));
  assert.notEqual(fileKey('ABBA/s.mp3', 'linux'), fileKey('Abba/s.mp3', 'linux'));
});

test('a moved song is known by its size with its title and artist, or its file name', () => {
  const t = { title: 'Song', artist: 'Band', size: 10, file: 'A/x.mp3' };
  assert.ok(sameSong(t, { title: 'song', artist: 'Band ', size: 10, file: 'B/y.mp3' }));
  assert.ok(sameSong({ ...t, title: 'Renamed in the app' }, { title: 'Song', artist: 'Band', size: 10, file: 'B/x.mp3' }));
  assert.ok(!sameSong(t, { title: 'Song', artist: 'Band', size: 11, file: 'A/x.mp3' }));
  assert.ok(!sameSong(t, { title: 'Other', artist: 'Band', size: 10, file: 'B/y.mp3' }));
});

test('entries of one file become the one that is known best, with what only the other had', () => {
  let rev = 5;
  const lib = {
    tracks: {
      heard: { id: 'heard', file: 'a.mp3', title: 'A', loud: -9, clap: 'x', added: 1 },
      twin: { id: 'twin', file: 'a.mp3', title: 'A', added: 2, isrc: 'Q' },
      other: { id: 'other', file: 'b.mp3', title: 'B', added: 3 },
    },
    likes: { twin: { on: true, at: 7 } },
    archived: { heard: { on: true, at: 7 } },
    played: { heard: 3, twin: 9 },
    playlists: { p: { updated: 100, items: [{ title: 'A', trackId: 'heard' }, { title: 'B', trackId: 'other' }] } },
  };
  assert.deepEqual(joinDoubles(lib, () => ++rev), ['twin']);
  assert.deepEqual([lib.tracks.heard.isrc, lib.likes.heard.on, lib.archived.heard.on, lib.played.heard], ['Q', true, false, 9]);
  assert.equal(lib.playlists.p.updated, 100, 'its list did not change');
  // The one in the list goes: its place points to the one that stays, just newer for the devices.
  const two = { tracks: { a: { id: 'a', file: 'a.mp3', loud: 1, clap: 1 }, b: { id: 'b', file: 'a.mp3' } }, played: { a: 1 }, likes: { a: { on: true, at: 1 } }, playlists: { p: { updated: 100, items: [{ trackId: 'b' }] } } };
  assert.deepEqual(joinDoubles(two, () => ++rev), ['b']);
  assert.deepEqual([two.playlists.p.items[0].trackId, two.playlists.p.updated], ['a', 101]);
  delete two.tracks.b;
  assert.deepEqual(joinDoubles(two, () => ++rev), []);
});

test('a renamed folder keeps its songs: ids, likes and what was heard', async (t) => {
  const { base, music } = await startHome(t, async (dir) => { for (let i = 1; i <= 12; i++) await song(path.join(dir, i <= 6 ? 'Old name' : 'Rest'), i); });
  const me = await pairWith(base);
  await me.scan();
  const before = byTitle(await me.library());
  assert.equal(Object.keys(before).length, 12);
  await me.ask('/api/changes', { likes: Object.fromEntries(Object.values(before).map((id) => [id, { on: true, at: 5 }])), tracks: Object.values(before).map((id) => ({ id, loud: -9 })) });
  const { rev } = await me.library();
  await fs.rename(path.join(music, 'Old name'), path.join(music, 'New name'));
  // One file gets a better name too, and a second copy of another song is a song of its own.
  await fs.rename(path.join(music, 'Rest', 'Band - Song 7.mp3'), path.join(music, 'Rest', 'Band - Song 7 .mp3'));
  await song(path.join(music, 'Copies'), 8);
  await me.scan();
  await me.scan();
  const lib = await me.library();
  assert.equal(lib.tracks.length, 13);
  const ids = new Set(lib.tracks.map((x) => x.id));
  assert.deepEqual(Object.values(before).filter((id) => !ids.has(id)), []);
  assert.ok(lib.tracks.filter((x) => Object.values(before).includes(x.id)).every((x) => x.loud === -9 && lib.likes[x.id].on));
  assert.deepEqual((await me.ask(`/api/library?since=${rev}`)).removed, []);
  assert.equal((await fetch(`${base}/api/songs/${before['Song 1']}`, { headers: me.headers })).status, 200, 'plays from its new place');
});

test('a song leaves only after two scans in a row missed its file', async (t) => {
  const { base, music, dir } = await startHome(t, async (at) => { for (let i = 1; i <= 4; i++) await song(at, i); });
  const me = await pairWith(base);
  await me.scan();
  const before = byTitle(await me.library());
  const file = path.join(music, 'Band - Song 1.mp3'), away = path.join(dir, 'away.mp3');
  // Away during one scan (a move caught halfway), back in another folder at the next.
  await fs.rename(file, away);
  await me.scan();
  assert.equal((await me.library()).tracks.length, 4);
  await fs.mkdir(path.join(music, 'Later'));
  await fs.rename(away, path.join(music, 'Later', 'Band - Song 1.mp3'));
  await me.scan();
  assert.deepEqual(byTitle(await me.library()), before);
  // Really gone.
  await fs.rm(path.join(music, 'Later', 'Band - Song 1.mp3'));
  await me.scan();
  await me.scan();
  const lib = await me.library();
  assert.equal(lib.tracks.length, 3);
  assert.deepEqual(lib.removed, [before['Song 1']]);
});

test('a song sent home during the first scan is there once', async (t) => {
  const { base, music } = await startHome(t, async (dir) => {
    await fs.mkdir(path.join(dir, 'A'));
    await fs.mkdir(path.join(dir, 'Still Music')); // looked through last, after the song came in
    for (let i = 0; i < 4000; i++) await fs.writeFile(path.join(dir, 'A', `Band - Song ${i}.mp3`), 'x');
  });
  const me = await pairWith(base);
  const put = await fetch(`${base}/api/songs/song-sent-1`, { method: 'PUT', headers: { ...me.headers, 'x-still-meta': Buffer.from(JSON.stringify({ title: 'Mine', artist: 'Me', file: 'Mine.mp3' })).toString('base64') }, body: Buffer.alloc(5000, 1) });
  assert.equal(put.status, 201);
  assert.ok((await (await fetch(`${base}/api/hello`)).json()).songs < 4001, 'the scan was still running');
  await me.scan();
  const lib = await me.library();
  assert.equal(lib.tracks.length, 4001);
  assert.deepEqual(lib.tracks.filter((x) => x.file === 'Mine.mp3').map((x) => x.id), ['song-sent-1']);
  assert.ok(await there(path.join(music, 'Still Music', 'Me', 'Mine.mp3')));
});

test('songs listed twice from before are one again, and deleting never takes a file another entry needs', async (t) => {
  const track = (id, file, extra) => ({ id, file, title: 'Song 1', artist: 'Band', size: 1001, explicit: false, added: 5, rev: 1, ...extra });
  const { base, music } = await startHome(t, async (dir, data) => {
    await song(dir, 1);
    await fs.mkdir(data);
    await fs.writeFile(path.join(data, 'library.json'), JSON.stringify({
      rev: 3, tracks: { 'song-scan-1': track('song-scan-1', 'Band - Song 1.mp3', { added: 9 }), 'song-mine-1': track('song-mine-1', 'Band - Song 1.mp3', { loud: -9, duration: 200 }) },
      likes: { 'song-scan-1': { on: true, at: 4 } }, playlists: {},
    }));
  });
  const me = await pairWith(base);
  await me.scan();
  await me.scan();
  const lib = await me.library();
  assert.equal(lib.tracks.length, 1);
  assert.deepEqual([lib.tracks[0].loud, lib.tracks[0].duration, lib.likes[lib.tracks[0].id].on], [-9, 200, true]);
  assert.equal(lib.removed.length, 1);
  assert.ok(await there(path.join(music, 'Band - Song 1.mp3')));
  await fetch(`${base}/api/songs/${lib.tracks[0].id}`, { method: 'DELETE', headers: me.headers });
  assert.equal((await me.library()).tracks.length, 0);
  assert.equal(await there(path.join(music, 'Band - Song 1.mp3')), false, 'the last entry takes its file to the trash');
});
