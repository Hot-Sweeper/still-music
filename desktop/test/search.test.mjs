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
  const env = { phone: () => env.narrow, SEARCH: { room: 6 }, LINE_FILL: { room: 0 }, tiles: {}, drawn: 0, render: () => env.drawn++ };
  env.$ = (s) => (s === '#view' ? { clientWidth: env.width } : s === '#view .shelf.one' ? env.shelf : env.tiles);
  const { refitTiles } = run(['tileRoom', 'refitTiles'], env);
  const at = (width, more) => { Object.assign(env, { width, drawn: 0, narrow: false, tiles: {} }, more); refitTiles(); return env.drawn; };
  assert.deepEqual([at(1191), at(1100), at(765), at(1500)], [0, 0, 1, 1]);
  assert.deepEqual([at(765, { tiles: null }), at(765, { narrow: true })], [0, 0], 'no such row on this page, or the phone\'s layout');
  // Home's rows filled to the end of the line: drawn anew for another room, never when none depends on it.
  const home = (width, room, shelf = {}) => at(width, { tiles: null, shelf, LINE_FILL: { room } });
  assert.deepEqual([home(1191, 6), home(1500, 6), home(1500, 0), home(1500, 6, null), home(9000, 24)], [0, 1, 0, 0, 0]);
  const page = fs.readFileSync(new URL('../../app/app.js', import.meta.url), 'utf8');
  assert.match(page, /new ResizeObserver\(\(\) => \{ fitHero\(\); refitTiles\(\); fitShelves\(\); \}\)\.observe\(\$\('#view'\)\)/);
});

test('Home\'s rows of found songs say they depend on the room whenever another width would fill them otherwise', async () => {
  const { songsSeen } = await import('../../app/match.js');
  const song = (id) => ({ id, title: 'Song ' + id, artist: 'Artist ' + id });
  const own = Array.from({ length: 30 }, (_, i) => song('own' + i));
  const env = {
    LINE_FILL: { room: 0 }, songsSeen, phone: () => false, width: 1007, $: () => ({ clientWidth: env.width }),
    S: { byId: new Map(own.map((t) => [t.id, t])) }, isArchived: () => false, mineOf: () => null, foundId: (x) => 'web:' + x.id,
    rec: { picks: own.map((t) => t.id), suggestions: [], releases: [], known: () => false, profile: { blocked: () => false, restPreview: () => false, downranked: () => false } },
    WEB: { songs: new Map() }, previewOf: (x) => ({ id: 'web:' + x.id }), imgCover: () => '', cover: () => '', T: {}, REC: { picks: 'For you', releases: 'New', discover: 'Might like' },
    tile: (o) => o.t, homeShelf: (title, tiles) => tiles,
  };
  const { recommendations, tileRoom } = run(['tileRoom', 'songsOnce', 'recommendations'], env);
  const at = (width, found) => { Object.assign(env, { width }); env.rec.suggestions = found; const r = recommendations('shelf one'); return [env.LINE_FILL.room, r.discover.length]; };
  const found = (n) => Array.from({ length: n }, (_, i) => song('f' + i));
  assert.equal(tileRoom(1007), 5);
  // Six found in a row of five: full now, yet a wider window needs the next own picks.
  assert.deepEqual(at(1007, found(6)), [5, 6]);
  assert.deepEqual(at(1600, found(6)), [9, 9]);
  assert.deepEqual(at(1600, found(24)), [0, 24], 'a full 24 fills every width');
  assert.deepEqual(at(1600, []), [0, 0], 'nothing found, no row');
});
