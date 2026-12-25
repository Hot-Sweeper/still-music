// Base, the layout people know from other music apps (DESIGN.md, Base): its rules, and what app.js does only there.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { addedOn, within, topOf } from '../../app/base.js';
import { searchable } from '../../app/match.js';
import { run } from './app-source.mjs';

const read = (file) => fs.readFileSync(new URL('../../' + file, import.meta.url), 'utf8');

test('date added: near days in words, then the date, in both languages', () => {
  const now = new Date(2026, 11, 20, 0, 30).getTime();
  const at = (...d) => new Date(...d).getTime();
  assert.equal(addedOn(at(2026, 11, 20, 0, 5), 'en', now), 'today');
  // By the calendar, not by 24 hours: an hour ago can be yesterday.
  assert.equal(addedOn(at(2026, 11, 19, 23, 30), 'en', now), 'yesterday');
  assert.equal(addedOn(at(2026, 11, 2), 'de', now), 'vor 18 Tagen');
  assert.equal(addedOn(at(2026, 10, 13), 'en', now), 'Nov 13, 2026');
  assert.equal(addedOn(at(2026, 11, 24), 'en', now), 'Dec 24, 2026', 'a clock that ran ahead shows the date');
  assert.equal(addedOn(0, 'en', now), '');
});

test('the search inside a list keeps the order and every row its place', () => {
  const rows = ['Harbour', 'Paper Boats', 'Night Train', 'Paper Moon'].map((title) => ({ title }));
  const say = (r) => [r.title];
  assert.equal(within(rows, '  ', say), rows);
  assert.deepEqual(within(rows, 'paper', say).map((r) => [r.title, r.at]), [['Paper Boats', 1], ['Paper Moon', 3]]);
  assert.deepEqual(within(rows, 'zebra', say), []);
});

test('the top result: the exact name first, then one that starts with it, then the order of kinds', () => {
  const texts = (names) => searchable(names, (n) => [n]);
  const kinds = (artists, albums, songs) => [['artist', texts(artists)], ['album', texts(albums)], ['song', texts(songs)]];
  assert.deepEqual(topOf('paper', kinds(['Paper Otter'], ['Paper'], ['Paper Boats'])), { kind: 'album', x: 'Paper' });
  assert.deepEqual(topOf('paper', kinds(['Paper Otter'], [], ['Paper Boats'])), { kind: 'artist', x: 'Paper Otter' });
  assert.deepEqual(topOf('boats', kinds(['The Boats'], [], ['Boats at Night'])), { kind: 'song', x: 'Boats at Night' });
  assert.equal(topOf('zebra', kinds(['Paper Otter'], [], [])), null);
});

test('what Still leaves out until asked (the album column) Base shows until told otherwise', () => {
  const env = { LAYOUT: { name: 'base' }, phone: () => false, store: { chosen: () => undefined, get: (k, d) => d } };
  const base = () => run(['isBase', 'baseDesk', 'shows'], env).shows('any');
  assert.equal(base(), true);
  env.store.chosen = () => false;
  assert.equal(base(), false, 'your own choice wins');
  env.store.chosen = () => undefined;
  env.LAYOUT.name = 'still';
  assert.equal(base(), false);
});

test('everything Base draws answers a command, and its words are there in both languages', () => {
  const app = read('app/app.js'), page = read('app/index.html');
  for (const cmd of ['panel-queue', 'lib-fold', 'fullscreen', 'hero-get', 'list-view']) {
    assert.match(app + page, new RegExp(`data-cmd="${cmd}"`), cmd + ' has a button');
    assert.match(app, new RegExp(`case '${cmd}'`), cmd + ' does something');
  }
  const [en, de] = ['en', 'de'].map((l) => Object.keys(JSON.parse(read(`strings/${l}.json`))).filter((k) => k.startsWith('base')).sort());
  assert.deepEqual(en, de);
});

test('the bar on top stands there in Base without a hover', () => {
  const css = read('app/base.css').replace(/\/\*[\s\S]*?\*\//g, '');
  const rules = [...css.matchAll(/([^{}]+)\{([^{}]*)\}/g)];
  const shown = rules.find(([, sel]) => /\.top-controls > \.top-control$/.test(sel.trim()));
  assert.ok(shown && !/:hover|:has/.test(shown[1]));
  assert.match(shown[2], /opacity: 1; transform: none/);
});

test('Base keeps the page readable: without room for all three the library is its rail, elsewhere never', () => {
  const env = { LAYOUT: { name: 'base' }, phone: () => false, sideOpen: () => true, size: { lib: null, side: null, tall: false }, innerWidth: 1000, VIEW_MIN: 420 };
  const tight = () => run(['isBase', 'baseDesk', 'sideWidth', 'libTight'], env).libTight();
  assert.equal(tight(), true);
  env.innerWidth = 1184;
  assert.equal(tight(), false);
  env.size.lib = 500;
  assert.equal(tight(), true, 'by the widths you chose');
  env.sideOpen = () => false;
  assert.equal(tight(), false, 'the panel closed');
  env.sideOpen = () => true;
  env.LAYOUT.name = 'still';
  assert.equal(tight(), false);
});
