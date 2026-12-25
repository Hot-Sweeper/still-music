// Songs kept on this computer whose drive is away (app/app.js): they play from home, and nothing is
// forgotten or copied into the empty folder until they are back.
import test from 'node:test';
import assert from 'node:assert/strict';
import * as SP from '../../app/song-places.js';
import { run } from './app-source.mjs';

const copy = (id, dir = `/drive/Still Music/${id}`) => ({ id, title: id, home: true, mirrored: true, path: `${dir}/${id}.mp3` });
/** The page around it: `disk` is every path that is there. */
function page(names, { songs = [], disk = new Set(), free = () => 1e12, ...more } = {}) {
  const env = {
    SP, songs, disk, looked: 0, put: [], S: { every: songs, byId: new Map(songs.map((t) => [t.id, t])), queue: songs.map((t) => t.id), qi: 0 },
    MR: { look: '' }, pickedDir: () => true, console,
    home: { connected: true, songUrl: (id) => `home:${id}` },
    DESK: { exists: async (p) => { env.looked++; return disk.has(p); }, mirrorFree: async () => free(), fileUrl: (p) => `file:${p}` },
    putAll: async (_s, list) => { env.put.push(...list.map((t) => t.id)); },
    ...more,
  };
  return Object.assign(env, run(names, env));
}
const PLACE = ['COPY_AWAY', 'asPlayed', 'homeInstead', 'songSrc', 'fromHome'];
const PASS = [...PLACE, 'anyThere', 'copiesThere'];

test('a copy that is not there plays from home for this session, and its path stays', async () => {
  const [a, b] = [copy('a'), copy('b')];
  const own = { id: 'own', path: '/mine/x.mp3', home: true };
  const p = page(PLACE, { songs: [a, b, own], disk: new Set([b.path]) });
  assert.equal(await p.homeInstead(b), false, 'its file is there: something else is wrong with it');
  assert.equal(await p.homeInstead(own), false, 'an own file is no copy');
  assert.equal(p.fromHome(a), false);
  assert.equal(await p.homeInstead(a), true);
  assert.equal(p.fromHome(a), true);
  assert.deepEqual(p.songSrc(a), { url: 'home:a' });
  assert.deepEqual(p.songSrc(b), { path: b.path });
  assert.equal(a.path, '/drive/Still Music/a/a.mp3');
  p.home.connected = false;
  assert.deepEqual(p.songSrc(a), { path: a.path }, 'without the home the copy is asked again');
});

test('one copy deleted by hand is forgotten, so it comes again', async () => {
  const songs = ['a', 'b', 'c'].map((id) => copy(id));
  const p = page(PASS, { songs, disk: new Set([songs[0].path, songs[2].path]) });
  assert.equal(await p.copiesThere('/drive/Still Music'), true);
  assert.deepEqual(p.put, ['b']);
  assert.equal(songs[1].path, undefined);
  const looked = p.looked;
  assert.equal(await p.copiesThere('/drive/Still Music'), true);
  assert.equal(p.looked, looked + 1, 'one look from then on');
});

test('the only copy deleted by hand, its artist folder still there: it comes again', async () => {
  const a = copy('a');
  const p = page(PASS, { songs: [a], disk: new Set(['/drive/Still Music/a']) });
  assert.equal(await p.copiesThere('/drive/Still Music'), true);
  assert.deepEqual(p.put, ['a']);
});

for (const [name, free] of [['its folder cannot be reached', () => null], ['an empty folder stands in its place', () => 5e11]]) {
  test(`the drive away (${name}): nothing is forgotten, and it all goes on once it is back`, async () => {
    const songs = Array.from({ length: 40 }, (_, i) => copy(`s${i}`));
    const disk = new Set();
    const p = page(PASS, { songs, disk, free });
    assert.equal(await p.copiesThere('/drive/Still Music'), false);
    assert.equal(p.MR.look, 'away');
    assert.deepEqual(p.put, []);
    assert.ok(songs.every((t) => t.path && p.fromHome(t)));
    p.looked = 0;
    assert.equal(await p.copiesThere('/drive/Still Music'), false);
    assert.ok(p.looked <= 4, 'a few looks while it stays away');
    for (const t of songs) disk.add(t.path);
    assert.equal(await p.copiesThere('/drive/Still Music'), true);
    assert.equal(p.COPY_AWAY.size, 0);
  });
}

test('the drive going away while the app runs is seen at the next pass, before anything is copied', async () => {
  const songs = Array.from({ length: 8 }, (_, i) => copy(`s${i}`));
  const disk = new Set(songs.map((t) => t.path));
  const p = page(PASS, { songs, disk });
  assert.equal(await p.copiesThere('/drive/Still Music'), true);
  disk.clear();
  assert.equal(await p.copiesThere('/drive/Still Music'), false);
  assert.deepEqual(p.put, []);
});

test('with every song kept the pass still looks for them, says the folder is not there and copies nothing', async () => {
  const songs = Array.from({ length: 6 }, (_, i) => copy(`s${i}`));
  const more = { id: 'new', home: true, title: 'New' };
  let got = 0;
  const p = page([...PASS, 'mirrorPass', 'keepNote'], {
    songs, MR: { look: '', ready: null, owned: true }, KEEP: { missing: 'missing', state: () => 'all here', going: () => 'going' }, keepAll: () => true,
    mirrorDir: () => '/drive/Still Music', keepPaused: () => false, keepNow: () => ({ left: songs.includes(more) ? [more] : [], done: 6, all: 6 }), paintKeep() {}, toast() {}, deadSongs: {}, lineFree: () => null,
  });
  p.DESK.mirrorGet = async () => { got++; return { path: '/drive/x' }; };
  await p.mirrorPass();
  assert.equal(p.MR.problem, 'missing');
  assert.equal(p.keepNote(), 'missing');
  songs.push(more);
  await p.mirrorPass();
  assert.equal(got, 0, 'not into the empty folder');
  assert.equal(p.MR.busy, false);
});
