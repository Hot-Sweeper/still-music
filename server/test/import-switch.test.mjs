// Bringing a library over from Spotify (links.mjs lookAt, imports.mjs start): what a paste offers, songs left
// missing by choice, and copied Liked songs liked here as they arrive. Spotify itself is a stand-in.
// Run: node --test server/test/
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { createImports } from '../imports.mjs';
import { lookAt, parseLink, parseLinks, readSongs } from '../links.mjs';

const ID = (n) => String(n).padStart(22, 'a');
const until = async (ok) => { for (let i = 0; i < 300 && !ok(); i++) await new Promise((r) => setTimeout(r, 5)); assert.ok(ok()); };

/** Spotify as a visitor sees it: `lists` on the profile "ada", every song known but the ones in `gone`. */
function spotify(t, { lists = [], gone = [], slow = 0 } = {}) {
  let busy = slow;
  const json = (o, status = 200) => new Response(JSON.stringify(o), { status });
  t.mock.method(globalThis, 'fetch', async (u) => {
    const url = new URL(u);
    if (url.pathname.startsWith('/embed/')) return new Response(`<script id="__NEXT_DATA__" type="application/json">${JSON.stringify({ props: { pageProps: { state: { data: { entity: { name: 'Hits', trackList: [{ title: 'One', subtitle: 'Band', uri: 'spotify:track:x' }] } }, settings: { session: { accessToken: 'visitor', accessTokenExpirationTimestampMs: Date.now() + 3600e3 } } } } } })}</script>`);
    if (busy-- > 0) return json({}, 429);
    if (url.pathname === '/v1/users/ada/playlists') {
      const at = +url.searchParams.get('offset'), page = lists.slice(at, at + 50);
      return json({ items: page, next: at + 50 < lists.length ? 'more' : null });
    }
    if (url.pathname.startsWith('/metadata/4/track/')) {
      if (gone.includes(BigInt(`0x${url.pathname.split('/').pop()}`))) return json({}, 404);
      return json({ name: `Song ${url.pathname.slice(-4)}`, artist: [{ name: 'Band', gid: '0a' }], album: { name: 'Album', gid: '0b' }, duration: 200000, external_id: [{ type: 'isrc', id: 'XX' }] });
    }
    return json({}, 404);
  });
}
const listOf = (n, owner = 'ada') => ({ id: ID(n), name: `List ${n}`, images: [{ url: `https://i.scdn.co/${n}`, width: 640 }], owner: { id: owner, display_name: owner === 'ada' ? 'Ada' : 'Bo' }, tracks: { total: n } });

test('a profile link, however it was copied', () => {
  for (const x of ['https://open.spotify.com/user/ada?si=1', 'open.spotify.com/intl-de/user/ada', 'spotify:user:ada']) assert.deepEqual([parseLink(x).kind, parseLink(x).id], ['profile', 'ada']);
  assert.equal(parseLink(`https://open.spotify.com/user/ada/playlist/${ID(1)}`).kind, 'playlist');
  assert.equal(parseLinks(`look:\nhttps://open.spotify.com/track/${ID(1)}\nhttps://open.spotify.com/track/${ID(1)} spotify:track:${ID(2)}`).length, 2);
});

test('a profile gives every playlist, the own ones first', async (t) => {
  spotify(t, { lists: [listOf(1, 'bo'), ...Array.from({ length: 60 }, (_, i) => listOf(i + 2))], slow: 1 });
  const got = await lookAt('https://open.spotify.com/user/ada');
  assert.equal(got.name, 'Ada');
  assert.equal(got.lists.length, 61);
  assert.equal(got.lists[0].name, 'List 2');
  assert.equal(got.lists.at(-1).by, 'Bo');
});

test('a profile with nothing on it is no error, a wrong one is', async (t) => {
  spotify(t);
  assert.deepEqual((await lookAt('https://open.spotify.com/user/ada')).lists, []);
  await assert.rejects(lookAt('https://open.spotify.com/user/nobody'), { code: 'no-profile' });
  await assert.rejects(lookAt('hello there'), { code: 'no-link' });
});

test('copied songs keep their order and leave out what is gone', async (t) => {
  spotify(t, { gone: [BigInt(`0x${'0'.repeat(32)}`)] });
  const got = await readSongs([ID(1), '0'.repeat(22), ID(2)]);
  assert.equal(got.items.length, 2);
  assert.equal(got.partial, false);
  assert.equal(got.items[0].more.ids.SPOTIFY_TRACK_ID, ID(1));
});

async function home(t, { save = true } = {}) {
  const data = await fs.mkdtemp(path.join(os.tmpdir(), 'import-switch-'));
  const real = setTimeout;
  t.mock.method(globalThis, 'setTimeout', (f, ms, ...a) => real(f, ms >= 4000 && ms <= 10000 ? 0 : ms, ...a));
  const lib = { rev: 1, tracks: {}, playlists: {}, likes: {} };
  const songs = (names) => ({ items: names.map((title) => ({ title, artist: 'Band', seconds: 100 })) });
  const imports = await createImports({
    lib, save() {}, bump: () => ++lib.rev, data, music: data, findKept: () => null, fetchCover: async () => false,
    sources: { has: () => save, match: async (it) => ({ song: { prefix: 'xx', id: it.title, artist: it.artist, title: it.title } }) },
    keepSong: async (song) => (lib.tracks[song.title] = { id: song.title, title: song.title, artist: song.artist }),
    read: async (url) => ({ source: 'Spotify', kind: 'playlist', id: url.split('/').pop(), url, name: 'Peak', ...songs(['A', 'B']) }),
    readIds: async (ids) => songs(ids),
  });
  t.after(async () => { await imports.flush(); await fs.rm(data, { recursive: true, force: true }); });
  return { lib, imports };
}

test('a playlist brought over without its songs stays that way, also when a source comes', async (t) => {
  const { lib, imports } = await home(t);
  const job = await imports.start(`https://open.spotify.com/playlist/${ID(1)}`, { get: false });
  assert.equal(job.state, 'done');
  imports.sourcesChanged();
  assert.equal(imports.summary(job).wanted, 2);
  assert.equal(Object.keys(lib.tracks).length, 0);
  assert.equal(Object.values(lib.playlists)[0].items.length, 2);
  // Asked for later, with its songs: the same playlist.
  const again = await imports.start(`https://open.spotify.com/playlist/${ID(1)}`);
  await until(() => again.state === 'done');
  assert.equal(Object.keys(lib.playlists).length, 1);
  assert.equal(Object.keys(lib.tracks).length, 2);
});

test('copied Liked songs become a playlist and likes, in their order', async (t) => {
  const { lib, imports } = await home(t);
  lib.tracks.B = { id: 'B', title: 'B', artist: 'Band', duration: 100 };
  lib.likes.B = { on: false, at: 5 }; // taken back here: stays
  const job = await imports.start('', { songs: ['A', 'B', 'C'], name: 'Liked on Spotify', like: true });
  await until(() => job.state === 'done');
  assert.equal(lib.playlists[job.playlistId].name, 'Liked on Spotify');
  assert.equal(lib.likes.B.on, false);
  assert.ok(lib.likes.A.on && lib.likes.C.on && lib.likes.A.at > lib.likes.C.at);
});
