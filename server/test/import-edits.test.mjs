// A person's edit to a playlist whose songs are still arriving (server/imports.mjs, link): the
// edit wins, an old one made offline too, and the songs that arrived are still linked.
// Run: node --test server/test/
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { createImports } from '../imports.mjs';
import { songKey } from '../links.mjs';

const title = (n) => `Song ${n}`;
const until = async (ok) => { for (let i = 0; i < 200 && !ok(); i++) await new Promise((r) => setTimeout(r, 5)); assert.ok(ok()); };

/** A list of five songs being imported; `arrive()` lets the next one of the list land (two come at once, in any order). */
async function importing(t) {
  const data = await fs.mkdtemp(path.join(os.tmpdir(), 'import-edits-'));
  const items = [1, 2, 3, 4, 5].map((n) => ({ title: title(n), artist: 'Band' }));
  const began = Date.now() - 60e3;
  const pl = { id: 'pl-peak-1', name: 'Peak', items: items.map((x) => ({ ...x })), created: began, updated: began, rev: 1, imports: [{ ref: 'x' }] };
  const job = { id: 'job-1', name: 'Peak', state: 'getting', playlistId: pl.id, created: began, items: items.map((x) => ({ ...x, key: songKey(x.title, x.artist), state: 'waiting' })) };
  await fs.writeFile(path.join(data, 'imports.json'), JSON.stringify({ jobs: [job] }));
  const lib = { rev: 1, tracks: {}, playlists: { [pl.id]: pl } };
  const doors = new Map();
  let landed = 0;
  // A song rests a few seconds after it was saved (REST); not in this test.
  const real = setTimeout;
  t.mock.method(globalThis, 'setTimeout', (f, ms, ...a) => real(f, ms >= 4000 && ms <= 10000 ? 0 : ms, ...a));
  const imports = await createImports({
    lib, save() {}, bump: () => ++lib.rev, data, music: data, findKept: () => null, fetchCover: async () => false,
    sources: { has: () => true, match: async (it) => ({ song: { prefix: 'xx', id: it.title, artist: it.artist, title: it.title } }) },
    keepSong: (song) => new Promise((r) => doors.set(song.title, () => { const id = `track-${song.title}`; r(lib.tracks[id] = { id, title: song.title, artist: song.artist }); })),
  });
  t.after(async () => { await imports.flush(); await fs.rm(data, { recursive: true, force: true }); });
  const arrive = async () => { const n = Object.keys(lib.tracks).length; const next = title(++landed); await until(() => doors.has(next)); doors.get(next)(); await until(() => Object.keys(lib.tracks).length > n); await new Promise((r) => real(r, 20)); };
  // What /api/changes does with a device's playlist (home.mjs).
  const send = (edit) => { const have = lib.playlists[edit.id]; if (have && (have.updated || 0) >= (edit.updated || 0)) return false; lib.playlists[edit.id] = { ...edit, rev: ++lib.rev }; return true; };
  return { lib, arrive, send, list: () => lib.playlists[pl.id] };
}

test('a playlist renamed and shortened while its songs arrive stays that way', async (t) => {
  const { arrive, send, list } = await importing(t);
  await arrive();
  assert.equal(list().items[0].trackId, 'track-Song 1');
  // Edited on a device; before it is sent, another song lands.
  const edit = structuredClone(list());
  Object.assign(edit, { name: 'Peak, mine', updated: Date.now(), items: edit.items.filter((x) => x.title !== title(5)) });
  await arrive();
  assert.equal(send(edit), true, 'the edit is taken');
  await arrive();
  assert.equal(list().name, 'Peak, mine');
  assert.deepEqual(list().items.map((x) => x.title), [1, 2, 3, 4].map(title));
  // The link the edit did not know yet is back, and devices see that there is news.
  assert.equal(list().items[1].trackId, 'track-Song 2');
  assert.ok(list().updated > edit.updated);
});

test('deleting a playlist while its songs arrive deletes it', async (t) => {
  const { arrive, send, list } = await importing(t);
  await arrive();
  const gone = { ...structuredClone(list()), deleted: true, updated: Date.now() };
  await arrive();
  assert.equal(send(gone), true);
  await arrive();
  assert.equal(list().deleted, true);
});
