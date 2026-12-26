// Where each song is (app/song-places.js, docs/song-places.md): which rows are marked, what the
// menus offer, what keep all wants and how far it is, the offer on Home, the Where it is list,
// and what this computer tells the home (old and new homes both).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import * as SP from '../../app/song-places.js';

const own = { id: 'own-111111', path: '/music/a.flac', home: true, size: 10 };
const copy = { id: 'copy-22222', path: '/Music/Still Music/b.mp3', mirrored: true, home: true, size: 20 };
const away = (n, extra = {}) => ({ id: `away-${String(n).padStart(5, '0')}`, home: true, remote: true, size: 100, title: `Song ${n}`, ...extra });
const preview = { id: 'yt:abcdef', web: true, title: 'Found' };
const local = { id: 'here-33333', path: '/x/c.mp3' }; // not sent home yet

test('only a song that streams from home is marked; kept, missing and previews are not', () => {
  assert.equal(SP.streams(away(1)), true);
  for (const t of [own, copy, preview, local, { id: 'blob-44444', blob: {}, home: true }, null]) assert.equal(SP.streams(t), false);
  assert.equal(SP.fromOf(own), 'here');
  assert.equal(SP.fromOf(away(1)), 'home');
  assert.equal(SP.fromOf(preview), 'preview');
});

test('50 rows of which most stream: one mark each, nothing on the kept ones', () => {
  const rows = [...Array.from({ length: 45 }, (_, i) => away(i)), ...Array.from({ length: 5 }, (_, i) => ({ ...copy, id: `copy-${i}aaaa` }))];
  assert.equal(rows.filter(SP.streams).length, 45);
  // The mark is the home's own icon (device-icons.js), else the kit's home glyph, faint and small; app.css keeps it 13 px in the faint text tone.
  const css = fs.readFileSync(new URL('../../app/app.css', import.meta.url), 'utf8');
  assert.match(css, /\.tr \.away, \.p-meta \.away \{[^}]*color: var\(--faint\)/);
  assert.match(css, /\.tr \.away \.ic, \.p-meta \.away \.ic \{ width: 13px; height: 13px;/);
  const app = fs.readFileSync(new URL('../../app/app.js', import.meta.url), 'utf8');
  assert.match(app, /const away = t && SP\.streams\(t\) \? awayMark\(\) : '';/);
  assert.match(app, /role="img" title="\$\{w\}" aria-label="\$\{w\}">\$\{icon\(homeIcon\(\)\)\}/);
  assert.match(app, /const homeIcon = \(\) => pickedIcon\(ICONS_NOW, HOME_KEY, hasIcon\) \|\| 'home';/);
});

test('the menus: Keep while it streams, Remove for copies made here, never for his own files', () => {
  const on = { can: true, connected: true };
  const none = new Set();
  assert.deepEqual(SP.keepActions([away(1)], none, on), ['keep']);
  assert.deepEqual(SP.keepActions([copy], none, on), ['remove']);
  assert.deepEqual(SP.keepActions([own], none, on), [], 'his own file has neither');
  assert.deepEqual(SP.keepActions([away(1)], new Set([away(1).id]), on), ['remove'], 'on its way: it can be taken back');
  assert.deepEqual(SP.keepActions([own, copy, away(2)], none, on), ['keep', 'remove'], 'an album with a bit of each');
  assert.deepEqual(SP.keepActions([away(1)], none, { can: true, connected: false }), [], 'no home: nothing to copy from');
  assert.deepEqual(SP.keepActions([away(1)], none, { can: false, connected: true }), [], 'a browser keeps nothing');
  assert.equal(SP.copyOf(own), false);
  assert.equal(SP.copyOf(copy), true);
});

test('what is wanted: all, or songs, albums and playlists asked for, less what was removed here', () => {
  const every = [own, copy, away(1), away(2), away(3), preview, local];
  const lists = { 'playlist:p1': [away(2).id, own.id], 'album:A|B': [away(3).id] };
  const of = (k) => lists[k] || [];
  assert.deepEqual([...SP.wanted(every, { all: true }, of)].sort(), [own, copy, away(1), away(2), away(3)].map((t) => t.id).sort());
  assert.deepEqual([...SP.wanted(every, { all: true, not: [away(1).id] }, of)].includes(away(1).id), false);
  assert.deepEqual([...SP.wanted(every, { lists: ['playlist:p1'] }, of)].sort(), [away(2).id, own.id].sort());
  // A song kept by hand wins over an earlier Remove of its album.
  assert.ok(SP.wanted(every, { ids: [away(3).id], lists: ['album:A|B'], not: [away(3).id] }, of).has(away(3).id));
});

test('progress: n of all, the songs asked for first, the bytes still to come', () => {
  const every = [own, copy, away(1), away(2, { size: 300 }), away(3)];
  const want = SP.wanted(every, { all: true });
  const p = SP.progress(every, want, [away(3).id]);
  assert.equal(p.all, 5);
  assert.equal(p.done, 2);
  assert.equal(p.left[0].id, away(3).id);
  assert.equal(p.bytes, 500);
  // A restart: the same store gives the same picture (nothing about it lives in memory only).
  assert.deepEqual(SP.progress(every, SP.wanted(every, { all: true }), [away(3).id]), p);
});

test('Home offers it once while this computer keeps few of the songs', () => {
  const many = Array.from({ length: 30 }, (_, i) => away(i));
  assert.equal(SP.offers([...many, own], { connected: true }), true);
  assert.equal(SP.offers([...many, own], { connected: true, gone: true }), false, 'put away');
  assert.equal(SP.offers([...many, own], { connected: true, keepAll: true }), false);
  assert.equal(SP.offers([...many, own], { connected: false }), false);
  const kept = Array.from({ length: 40 }, (_, i) => ({ ...copy, id: `copy-${i}bbbb` }));
  assert.equal(SP.offers([...many, ...kept], { connected: true }), false, 'most are here already');
  assert.equal(SP.offers([away(1), away(2)], { connected: true }), false, 'two songs are no reason');
});

test('Where it is: home, this computer, the others as home told, stale ones with when', () => {
  const now = 1e12;
  const report = { devices: [
    { name: 'Laptop', kind: 'computer', me: true, keeps: [copy.id], seen: now },
    { name: 'Pixel', kind: 'phone', keeps: [copy.id], seen: now - 3600e3 },
    { name: 'Old phone', kind: 'phone', keeps: [copy.id], seen: now - 12 * 864e5 },
    { name: 'Tablet', kind: 'tablet', keeps: [], seen: now },
  ] };
  const rows = SP.placesOf(copy, { home: 'ARES', report, now });
  assert.deepEqual(rows.map((r) => [r.kind, r.name ?? null, r.seen ?? null]), [['home', 'ARES', null], ['this', null, null], ['phone', 'Pixel', null], ['phone', 'Old phone', now - 12 * 864e5]]);
  assert.equal(rows[1].own, false);
  assert.equal(SP.placesOf(own, { home: 'ARES' })[1].own, true);
  // Not asked yet, or an old home: only what this computer knows.
  assert.deepEqual(SP.placesOf(away(1), { home: 'ARES' }).map((r) => r.kind), ['home']);
  assert.deepEqual(SP.placesOf(local, { home: 'ARES' }).map((r) => r.kind), ['this']);
});

test('the report: the whole list first, then change sets, nothing when nothing changed', () => {
  assert.deepEqual(SP.keepsReport(null, ['a', 'b']), { all: ['a', 'b'] });
  assert.equal(SP.keepsReport(['a', 'b'], ['b', 'a']), null);
  assert.deepEqual(SP.keepsReport(['a', 'b', 'c'], ['a', 'b', 'c', 'd']), { n: 3, add: ['d'], drop: [] });
  assert.deepEqual(SP.keepsReport(['a', 'b', 'c', 'd'], ['a', 'b', 'c']), { n: 4, add: [], drop: ['d'] });
  assert.deepEqual(SP.keepsReport(['a'], ['b']), { all: ['b'] }, 'more change than list: the list');
});

test('new home: its answer settles the list; asked again, the next sync sends all', () => {
  const ids = ['a', 'b', 'c'];
  assert.deepEqual(SP.keepsTold(['a', 'b'], { n: 3 }, ids), ids);
  assert.equal(SP.keepsTold(['a', 'b'], { again: true }, ids), null);
  assert.equal(SP.keepsTold(['a', 'b'], { n: 2 }, ids), null, 'counts differ: start over');
});

test('old home with a new client: nothing is sent and nothing settles; new home with an old client sends nothing', () => {
  // A home without places never says `places` in /api/library, so the app never builds a report for it.
  const app = fs.readFileSync(new URL('../../app/app.js', import.meta.url), 'utf8');
  assert.match(app, /store\.set\('home-places', lib\.places >= 1 \? home\.conf\.base : ''\)/);
  assert.match(app, /const keepIds = placesOk\(\) \?/);
  assert.match(app, /\.\.\.\(keeps \? \{ keeps \} : \{\}\)/);
  // And if one answers without `keeps`, what was told stays as it was.
  assert.deepEqual(SP.keepsTold(['a'], undefined, ['a', 'b']), ['a']);
  // Where it is says the home is older instead of showing no other device.
  assert.match(app, /: !placesOk\(\) \? KEEP\.oldHome\(homeName\(\)\)/);
});

test('copying waits while the playing stream needs the line', () => {
  const deck = (ahead, { paused = false, ready = 4, duration = 200 } = {}) => ({ paused, readyState: ready, currentTime: 50, duration, buffered: { length: 1, start: () => 0, end: () => 50 + ahead } });
  assert.equal(SP.needsLine(deck(5), 'home'), true);
  assert.equal(SP.needsLine(deck(40), 'home'), false);
  assert.equal(SP.needsLine(deck(20), 'home', 30), true, 'once waiting, it goes on only with 30 s ahead');
  assert.equal(SP.needsLine(deck(5), 'here'), false, 'a file on disk needs no line');
  assert.equal(SP.needsLine(deck(5, { paused: true }), 'home'), false);
  assert.equal(SP.needsLine(deck(0, { ready: 1 }), 'home'), true);
  assert.equal(SP.needsLine(deck(5, { duration: 55.2 }), 'home'), false, 'loaded to the end');
});

test('a drive almost full stops keeping and says so; a folder not there too', () => {
  const GB = 1024 ** 3;
  assert.equal(SP.room(null, 5e6), 'missing');
  assert.equal(SP.room(1.5 * GB, 5e6), 'full');
  assert.equal(SP.room(2 * GB + 4e6, 5e6), 'full');
  assert.equal(SP.room(3 * GB, 5e6), 'ok');
  const app = fs.readFileSync(new URL('../../app/app.js', import.meta.url), 'utf8');
  assert.match(app, /if \(fits === 'full'\) \{ MR\.problem = KEEP\.full; break; \}/);
});
