// Recent on the computer's empty search page: what was opened or played from search, as on the phone (Recent.kt).
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import * as RF from '../../app/recent.js';
import { searchable } from '../../app/match.js';
import { run, source } from './app-source.mjs';

const ids = (list) => list.map(RF.keyOf);
const song = (id) => ({ k: 'song', id });

test('newest first, each once, at most twenty', () => {
  let list = [];
  for (let i = 0; i < 25; i++) list = RF.put(list, song('s' + i));
  assert.equal(list.length, 20);
  assert.equal(list[0].id, 's24');
  list = RF.put(list, song('s10'));
  assert.equal(list[0].id, 's10');
  assert.equal(list.filter((e) => e.id === 's10').length, 1);
});

test('Undo puts one back where it was, and Clear back under what was opened since', () => {
  const was = ['a', 'b', 'c'].map(song);
  assert.deepEqual(ids(RF.putBack([was[0], was[2]], [was[1]], 1)), ids(was));
  // Opened again before Undo: it stays on top, once.
  assert.deepEqual(ids(RF.putBack([was[1], was[0], was[2]], [was[1]], 1)), ['song:b', 'song:a', 'song:c']);
  assert.deepEqual(ids(RF.putBack([song('new')], was, Infinity)), ['song:new', ...ids(was)]);
});

test('a broken list is an empty one, never an error', () => {
  for (const x of [null, 'no', {}, [null, 3, { k: 'song' }, { k: 'tag', id: 'x' }, { k: 'found', id: 'yt:x' }]]) assert.deepEqual(RF.read(x), []);
  assert.deepEqual(ids(RF.read([song('a'), song('a'), { k: 'found', id: 'yt:x', raw: { id: 'x' } }])), ['song:a', 'found:yt:x']);
});

/** An element that answers closest() with the parts it stands in. */
const el = (parts) => ({ closest: (sel) => Object.entries(parts).find(([k]) => sel.split(/,\s*/).includes(k))?.[1] || null });
const a = (href) => ({ getAttribute: () => href });

test('only what is opened or played from search\'s results is kept', () => {
  const x = { id: 'w1', prefix: 'yt', title: 'Halo', have: 's9', clap: [1] };
  const env = { WEB: { songs: new Map([['w1', x]]) }, foundId: (f) => `${f.prefix}:${f.id}`, slimSong: ({ clap, eg, ...rest }) => rest };
  const { foundBy } = run(['foundBy'], env);
  const page = { '.v-search': {} };
  assert.deepEqual(foundBy(el({ ...page, '.tr': { dataset: { id: 's1' } } })), song('s1'));
  assert.deepEqual(foundBy(el({ ...page, 'a[href]': a('#/artist/Beyonc%C3%A9') })), { k: 'artist', id: 'Beyoncé' });
  assert.deepEqual(foundBy(el({ ...page, 'a[href]': a('#/album/One%7CAnn') })), { k: 'album', id: 'One|Ann' });
  // A found song is kept with what its source said, not with what this library had of it then.
  assert.deepEqual(foundBy(el({ ...page, '.tr': { dataset: { web: 'w1', id: 's9' } } })), { k: 'found', id: 'yt:w1', raw: { id: 'w1', prefix: 'yt', title: 'Halo' } });
  // Not a play on another page, not one from Recent itself, not a like, not a download, not a press on nothing.
  assert.equal(foundBy(el({ '.tr': { dataset: { id: 's1' } } })), null);
  assert.equal(foundBy(el({ ...page, '.recent': {}, '.tr': { dataset: { id: 's1' } } })), null);
  assert.equal(foundBy(el({ ...page, '[data-like]': {}, '.tr': { dataset: { id: 's1' } } })), null);
  assert.equal(foundBy(el({ ...page, '.get': {}, '.tr': { dataset: { web: 'w1' } } })), null);
  assert.equal(foundBy(el(page)), null);
});

/** The empty page over a library. */
function page(FINDS, { connected = true, archived = [] } = {}) {
  const tracks = ['s1', 's2', 's3'].map((id) => ({ id, title: 'Song ' + id, artist: 'Ann', album: 'One', duration: 60 }));
  const env = {
    RF, FINDS, searchable, pageWarm: [], home: { connected }, isArchived: (id) => archived.includes(id), SP: { streams: () => false }, awayMark: () => '',
    S: { tracks, byId: new Map(tracks.map((t) => [t.id, t])), playlists: [{ id: 'p', name: 'Drive', items: [1, 2] }] },
    WEB: { songs: new Map() }, previewOf: (x) => ({ id: 'yt:' + x.id, sid: x.id, web: true, title: x.title, artist: x.artist }),
    lookIn: () => ({ artists: searchable([['Ann', tracks]], ([n]) => [n]), albums: searchable([{ key: 'One|Ann', name: 'One', artist: 'Ann', tracks }], (x) => [x.name]) }),
    T: { kindArtist: 'Artist', kindAlbum: 'Album', kindPlaylist: 'Playlist', songsCount: (n) => `${n} songs`, explicit: 'Explicit' }, FOUND: { none: 'NONE', remove: 'Remove' },
    current: () => null, cover: () => '', listCover: () => '', icon: () => '', likeBtn: () => '', artistLinks: (s) => s, fmt: String, w: (k) => k, esc: String, attr: JSON.stringify,
  };
  const html = run(['findNow', 'recentFinds'], env).recentFinds();
  return { html, names: [...html.matchAll(/class="t">([^<]*)</g)].map((m) => m[1]), queue: /data-ids="([^"]*)"/.exec(html)?.[1] };
}
const ALL = [song('s2'), { k: 'artist', id: 'Ann' }, { k: 'found', id: 'yt:w', raw: { id: 'w', title: 'Found', artist: 'Bo' } }, { k: 'album', id: 'One|Ann' }, song('gone'), { k: 'playlist', id: 'p' }, song('s1')];

test('the rows are the ones opened, newest first, and its songs are the queue', () => {
  const r = page(ALL);
  assert.deepEqual(r.names, ['Song s2', 'Ann', 'Found', 'One', 'Drive', 'Song s1']);
  assert.equal(r.queue, 's2,yt:w,s1');
  assert.match(r.html, /href="#\/artist\/Ann".*Artist · 3 songs/);
  assert.match(r.html, /aria-label="Remove: Song s2"/);
});

test('what the library lost or archived is left out, and a found song without home', () => {
  assert.deepEqual(page(ALL, { connected: false, archived: ['s1'] }).names, ['Song s2', 'Ann', 'One', 'Drive']);
  const none = page([song('gone')]).html;
  assert.match(none, /NONE/);
  assert.doesNotMatch(none, /data-finds-clear/);
});

test('nothing about it leaves this computer, and the phone keeps its words', () => {
  assert.match(source('keepFinds'), /store\.set\('search-recent'/);
  assert.doesNotMatch(fs.readFileSync(new URL('../../app/packs.js', import.meta.url), 'utf8'), /search-recent/);
  const { shared } = JSON.parse(fs.readFileSync(new URL('../../still-app.json', import.meta.url), 'utf8')).strings.android;
  for (const k of ['recent', 'recent.none', 'recent.remove', 'recent.removed', 'recent.cleared', 'clear']) assert.ok(shared.includes(k), k);
});

/** Search and Home's pill as the window drives them: addresses, history and the page's own handlers. */
function searching() {
  const page = { hash: '#/', last: '#/', states: [null], shown: null };
  const go = (hash, state) => { page.hash = hash; page.states.push(state); render(); };
  const env = {
    phone: () => false, baseDesk: () => false, searchField: () => null, render: () => render(),
    location: { set hash(h) { go(h, null); } },
    history: { get state() { return page.states.at(-1); }, replaceState(s, _, h) { page.hash = h; page.states[page.states.length - 1] = s; }, back() { page.back = true; } },
  };
  const p = run(['SEARCH', 'pageOf', 'searchOpened', 'openSearch'], env);
  // As render() does, in its own words.
  const app = fs.readFileSync(new URL('../../app/app.js', import.meta.url), 'utf8');
  const [, opened] = source('render').match(/(const fresh = .*\n.*searchOpened.*)/);
  function render() {
    const [, name = '', arg = ''] = page.hash.match(/^#\/([^/]*)\/?(.*)$/);
    new Function('route', 'lastRoute', 'view', 'arg', 'pageOf', 'searchOpened', opened)(page.hash, page.last, name || 'home', arg, p.pageOf, p.searchOpened);
    page.last = page.hash;
  }
  const [, typed] = app.match(/if \(e\.target\.id !== 'searchPage'\) return;\n([\s\S]*?)\n\}\);/);
  const [, key] = app.match(/if \(e\.target\.id !== 'homeSearch'\) return;\n([\s\S]*?)\n\}\);/);
  const input = new Function('e', 'SEARCH', 'history', 'render', typed), press = new Function('e', 'openSearch', key);
  return { page, go, ...p, type: (value) => { input({ target: { value } }, p.SEARCH, env.history, render); return page.hash; },
    enter: (value) => press({ key: 'Enter', target: { value }, preventDefault() {} }, p.openSearch) };
}

test('opened empty, whichever way, emptying the field goes back to Recent; opened with a letter, to Home', () => {
  for (const open of [(s) => s.openSearch(), (s) => s.go('#/search', null), (s) => s.enter('')]) {
    const s = searching();
    open(s);
    s.type('hal');
    // A result opened, and back again: it still is the page that was opened empty.
    const there = s.page.states.at(-1);
    s.go('#/artist/Ann', null);
    s.go('#/search/hal', there);
    assert.equal(s.type(''), '#/search/');
  }
  const s = searching();
  s.openSearch(); // the page opened empty before leaves nothing behind
  s.go('#/', null);
  s.openSearch('h');
  s.type('ha');
  assert.equal(s.type(''), '#/');
});

test('Enter in Home\'s empty pill opens search with Recent; with something typed it is the search page\'s', () => {
  const s = searching();
  s.enter('x');
  assert.equal(s.page.hash, '#/');
  s.enter('');
  assert.equal(s.page.hash, '#/search/');
  assert.equal(s.SEARCH.empty, true);
});
