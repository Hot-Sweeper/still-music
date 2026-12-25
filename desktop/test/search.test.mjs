// Search on the computer finds what the phone finds: accents and the order of the words never matter, and
// artists, albums and playlists stand in one row over the songs.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { searchable, lookThrough, titleWords } from '../../app/match.js';
import { run, source } from './app-source.mjs';

const song = (id, title, artist, album = '') => ({ id, title, artist, album });
const SONGS = [
  song('halo', 'Halo', 'Beyoncé', 'I Am... Sasha Fierce'),
  song('crazy', 'Crazy in Love', 'Beyoncé & Jay-Z', 'Dangerously in Love'),
  song('love', 'Love Story', 'Taylor Swift', 'Fearless'),
  song('odd', 'Straße', '', undefined),
];
const found = (q, list = SONGS) => lookThrough(searchable(list, (t) => [t.title, t.artist, t.album]), q).map((t) => t.id);

test('accents and capitals never matter, typed or not', () => {
  assert.deepEqual(found('beyonce'), ['halo', 'crazy']);
  assert.deepEqual(found('BÉYONCÉ'), ['halo', 'crazy']);
});

test('letters no accent comes off are found as people type them, and the other way round', () => {
  for (const q of ['strasse', 'STRASSE', 'straße', 'Straße']) assert.deepEqual(found(q), ['odd'], q);
  const list = [song('o', 'Øde', 'Mø'), song('l', 'Łódź', 'Đorđe'), song('ae', 'Ægir', 'Cœur'), song('dont', 'Don’t Stop', 'Ann'), song('ss', 'Grosse Liebe', 'Bo')];
  for (const [q, id] of [['ode mo', 'o'], ['lodz', 'l'], ['dorde', 'l'], ['aegir coeur', 'ae'], ["don't", 'dont'], ['don’t', 'dont'], ['große', 'ss']]) assert.deepEqual(found(q, list), [id], q);
  // Songs are told apart as they always were: only search reads them so.
  assert.deepEqual(titleWords('Straße'), ['straße']);
});

test('every word has to be there, in any order and in any of title, artist and album', () => {
  assert.deepEqual(found('beyonce halo'), ['halo']);
  assert.deepEqual(found('halo   beyonce'), ['halo']);
  assert.deepEqual(found('fierce halo'), ['halo']);
  assert.deepEqual(found('halo swift'), []);
});

test('titles that start with the first word come first, the rest keep their order', () => {
  assert.deepEqual(found('love'), ['love', 'crazy']);
  assert.deepEqual(found('swift love'), ['love']);
});

test('nothing typed, or only an accent, finds nothing instead of everything', () => {
  assert.deepEqual(found(''), []);
  assert.deepEqual(found('  '), []);
  assert.deepEqual(found('́'), []);
});

/** The page's own search over a library, with tiles as "kind:name". */
function page(tracks, playlists = []) {
  const env = {
    S: { tracks, playlists }, T: { unknownArtist: 'Unknown artist' }, searchable, lookThrough,
    splitArtists: (s) => (s || '').split(/\s*[,&]\s*/).filter(Boolean),
    artistTile: ([name]) => 'artist:' + name, albumTile: (a) => 'album:' + a.name, listTile: (p) => 'list:' + p.name,
  };
  return { S: env.S, ...run(['LOOK', 'lookIn', 'songsFound', 'tilesFound', 'albums', 'artists'], env) };
}

test('one row over the songs: up to three artists, three albums, then playlists', () => {
  const tracks = ['A', 'B', 'C', 'D'].map((x) => song(x, 'Song ' + x, 'Néon ' + x, 'Neon nights ' + x));
  const p = page(tracks, [{ name: 'Neon drive' }, { name: 'Calm' }, { name: 'My neon' }]);
  assert.deepEqual(p.tilesFound('neon', 9), ['artist:Néon A', 'artist:Néon B', 'artist:Néon C',
    'album:Neon nights A', 'album:Neon nights B', 'album:Neon nights C', 'list:Neon drive', 'list:My neon']);
  // Too narrow for all of them: one of each kind stays in sight.
  assert.deepEqual(p.tilesFound('neon', 3), ['artist:Néon A', 'album:Neon nights A', 'list:Neon drive']);
  // Narrower still, the playlist is the last to go.
  assert.deepEqual(p.tilesFound('neon', 2), ['album:Neon nights A', 'list:Neon drive']);
  assert.deepEqual(p.tilesFound('neon', 1), ['list:Neon drive']);
  assert.deepEqual(p.tilesFound('nothing', 9), []);
  // "Unknown artist" is a word of the app's, never an artist to find.
  assert.deepEqual(page([song('x', 'Hum', '')]).tilesFound('unknown', 9), []);
});

test('the songs are read once a library, and anew when it changed', () => {
  const p = page([song('a', 'One', 'Ann')]);
  let reads = 0;
  Object.defineProperty(p.S.tracks[0], 'title', { get() { reads++; return 'One'; } });
  p.songsFound('one'); const first = reads;
  p.songsFound('on'); p.songsFound('ann');
  assert.equal(reads, first, 'not again for every key pressed');
  p.S.tracks = [song('b', 'Two', 'Ann')];
  assert.deepEqual(p.songsFound('ann').map((t) => t.id), ['b']);
});

test('a song found by its name is never listed by its sound too', () => {
  assert.match(source('queueVibeSearch'), /const exact = new Set\(songsFound\(q\)\.map/);
});

test('Enter on a found song you already have plays it as a click does', () => {
  const page = fs.readFileSync(new URL('../../app/app.js', import.meta.url), 'utf8');
  // Its row has both ids; the library's rows alone carry the list a queue is made of.
  assert.match(page, /'Enter' && e\.target\.matches\?\.\('\.tr\[data-id\]:not\(\[data-web\]\)'\)\) playRow/);
});

test('no tile is found that the row has no room for: Tab would land on one nobody sees', () => {
  const { tileRoom } = run(['tileRoom'], {});
  // Page widths and the columns the grid makes of them, measured in the app.
  for (const [page, columns] of [[1191, 6], [765, 4], [658, 3], [571, 3], [507, 2]]) assert.equal(tileRoom(page), columns, page + ' px');
});

test('the row is drawn anew when the page has room for more or fewer tiles, and only then', () => {
  const env = { phone: () => env.narrow, SEARCH: { room: 6 }, tiles: {}, drawn: 0, render: () => env.drawn++ };
  env.$ = (s) => (s === '#view' ? { clientWidth: env.width } : env.tiles);
  const { refitTiles } = run(['tileRoom', 'refitTiles'], env);
  const at = (width, more) => { Object.assign(env, { width, drawn: 0, narrow: false, tiles: {} }, more); refitTiles(); return env.drawn; };
  assert.deepEqual([at(1191), at(1100), at(765), at(1500)], [0, 0, 1, 1]);
  assert.deepEqual([at(765, { tiles: null }), at(765, { narrow: true })], [0, 0], 'no such row on this page, or the phone\'s layout');
  const page = fs.readFileSync(new URL('../../app/app.js', import.meta.url), 'utf8');
  assert.match(page, /new ResizeObserver\(\(\) => \{ fitHero\(\); refitTiles\(\); fitShelves\(\); \}\)\.observe\(\$\('#view'\)\)/);
});
