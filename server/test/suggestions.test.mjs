import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { createSuggestions } from '../suggestions.mjs';
import { discoverAtHome } from '../discover.mjs';
import { openProfile } from '../profile.mjs';
import { pickSongs } from '../../app/recommend.js';
import { songName, songsSeen } from '../../app/match.js';
import { discover, mergeFound, ROW } from '../../app/discovery.js';
import { forYou } from '../../app/for-you.js';
import { startHome, pairWith } from './home-fixture.mjs';

const HOUR = 3600000;
const song = (id, title = id, artist = 'Artist ' + id) => ({ id, title, artist });
const many = (n, at = 0) => Array.from({ length: n }, (_, i) => song('s' + (at + i)));

async function make(t, { find = async () => ({ releases: [], suggestions: many(24) }), lib = { rev: 1, tracks: {} } } = {}) {
  const data = await fs.mkdtemp(path.join(os.tmpdir(), 'still-suggest-'));
  t.after(() => fs.rm(data, { recursive: true, force: true }));
  const o = { t: Date.parse('2026-12-26T12:00Z'), runs: 0, told: 0, data, lib };
  o.open = () => createSuggestions({ data, lib, now: () => o.t, tell: () => { o.told++; }, kept: () => s => (s.id === 'kept' ? 'k' : null),
    writeAtomic: fs.writeFile, find: (...a) => { o.runs++; return find(...a); } });
  o.s = await o.open();
  t.after(() => o.s.close());
  return o;
}

test('the name of a song is the same whatever its version', () => {
  for (const x of ['IMPACTO FANTASMA (Slowed)', 'Impacto Fantasma - Sped Up', 'IMPACTO FANTASMA (Super Slowed + Reverb)', 'impacto fantasma'])
    assert.equal(songName(x), songName('Impacto Fantasma'), x);
  assert.notEqual(songName('Funk Ryzen 2'), songName('Funk Ryzen'));
  const seen = songsSeen([song('a', 'Funk Ryzen', 'One, Two')]);
  assert.ok(seen.has(song('b', 'FUNK RYZEN (Ultra Slowed)', 'Two')));
  assert.ok(!seen.has(song('c', 'Funk Ryzen', 'Three')), 'another artist, another song');
});

test('a row of picks never holds one song twice and is filled past two by one artist', () => {
  const rows = [song('a', 'Impacto', 'X'), song('b', 'Impacto (Slowed)', 'X'), song('c', 'Two', 'X'), song('d', 'Three', 'X'), song('e', 'Four', 'Y')];
  const picks = pickSongs(rows, []);
  assert.deepEqual(picks.map(x => x.id ?? x), ['a', 'c', 'e', 'd']);
});

test('a run asks on until the row is full, and joins versions into the plain song', async () => {
  const artists = Array.from({ length: 12 }, (_, i) => ({ artist: 'Fav ' + i, weight: 4 - i / 10 }));
  const asked = [];
  const result = await discover({ rows: artists, kept: () => false, rank: async () => [], now: 0,
    artist: async name => { asked.push(name); return { similar: [{ name: 'Near ' + name }] }; }, album: async () => null,
    search: async who => ['One', 'One (Slowed)', 'Two - Sped Up', 'Two', 'Three'].map(x => song(`${who} ${x}`, `${x.replace(/(One|Two|Three)/, `$1 ${who}`)}`, who)) });
  assert.ok(asked.length > 2, 'one pair of favourites is not enough');
  assert.equal(asked.length, new Set(asked).size, 'each question once');
  assert.equal(result.suggestions.length, ROW);
  assert.ok(!result.suggestions.some(x => /slowed|sped/i.test(x.title)));
});

test('earlier finds finish a short row, never as a second version or a kept song', () => {
  const next = { releases: [], suggestions: [song('a', 'Rain', 'X')] };
  const old = { releases: [{ ...song('r', 'Old', 'Z'), released: '2020-01-01' }], suggestions: [song('b', 'Rain (Slowed)', 'X'), song('kept'), song('c')] };
  const out = mergeFound(next, old, { gone: x => x.id === 'kept' });
  assert.deepEqual(out.suggestions.map(x => x.id), ['a', 'c']);
  assert.deepEqual(out.releases, [], 'no longer new');
});

test('the home looks by itself every four hours, once a device wants it, and keeps what it found', async t => {
  const o = await make(t);
  await o.s.look();
  assert.equal(o.runs, 0, 'nobody asked for new music');
  await o.s.ask({ device: 'pc', name: 'Studio', finds: true });
  await o.s.look();
  assert.deepEqual([o.runs, o.told], [1, 1]);
  const got = await o.s.ask({ device: 'pc', name: 'Studio', finds: true });
  assert.equal(got.suggestions.length, ROW);
  assert.deepEqual([got.finder, got.finders], ['home', [{ id: 'pc', name: 'Studio' }]]);
  o.t += 3 * HOUR; await o.s.look();
  assert.equal(o.runs, 1);
  o.t += HOUR; await o.s.look();
  assert.equal(o.runs, 2);
  o.s.close();
  o.s = await o.open();
  assert.equal((await o.s.ask()).suggestions.length, ROW, 'there after a restart');
  // A song that came into the library, in whatever version, is no suggestion any more.
  o.lib.tracks.x = song('x', 's3 (Slowed)', 'Artist s3'); o.lib.rev++;
  assert.ok(!(await o.s.ask()).suggestions.some(x => x.id === 's3'));
  await o.s.drop('pc');
  o.t += 9 * HOUR; await o.s.look();
  assert.equal(o.runs, 2, 'no device wants it any more');
  assert.deepEqual((await o.s.ask()).suggestions, []);
});

test('the chosen computer looks instead, and the home steps in after a day without it', async t => {
  const o = await make(t);
  await o.s.ask({ device: 'pc', name: 'Studio', finds: true });
  await o.s.look();
  await o.s.ask({ device: 'phone', name: 'Phone' });
  assert.equal(await o.s.choose('pc', 'phone'), null, 'a phone does not look for others');
  assert.equal((await o.s.choose('phone', 'pc')).finder, 'pc');
  o.t += 5 * HOUR; await o.s.look();
  assert.equal(o.runs, 1);
  assert.equal(await o.s.report('phone', { suggestions: many(3) }), null, 'only the chosen one is heard');
  const sent = await o.s.report('pc', { releases: [], suggestions: [{ ...song('new'), cover: 'javascript:1', clap: 'x', evil: 1 }, null, song('kept')] });
  assert.deepEqual(sent.suggestions[0], song('new'), 'only what a tile needs');
  assert.equal(sent.suggestions.length, ROW, 'finished with what was there');
  o.t += 23 * HOUR; await o.s.look();
  assert.equal(o.runs, 1);
  o.t += 2 * HOUR; await o.s.look();
  assert.equal(o.runs, 2);
  await o.s.drop('pc');
  assert.equal((await o.s.ask()).finder, 'home');
});

test('no answer keeps the row and waits half an hour; no votes yet waits for the first one', async t => {
  let answer = null;
  const o = await make(t, { find: async () => answer });
  await o.s.ask({ device: 'pc', name: 'Studio' }); await o.s.look();
  await o.s.look();
  assert.ok(o.runs >= 2, 'nothing to go by: asked again at the next chance');
  answer = { releases: [], suggestions: [] };
  await o.s.look();
  const n = o.runs;
  await o.s.look();
  assert.equal(o.runs, n);
  o.t += HOUR / 2; await o.s.look();
  assert.equal(o.runs, n + 1);
});

test('the home sums every device like the devices do, and leaves out artists asked for less of', async t => {
  const lib = { tracks: { a: song('a', 'A', 'Ana'), b: song('b', 'B', 'Bo'), c: song('c', 'C', 'Cy'), d: song('d') }, likes: { c: { on: true } }, archived: { d: { on: true } } };
  const profile = await openProfile('/nowhere', lib, async () => {});
  await profile({ device: 'pc', name: 'PC', seq: 1, rows: [['a', 2, 0, 0, .5, true]], artists: [['ana', 1, 0]] });
  await profile({ device: 'phone', name: 'Phone', seq: 1, rows: [['a', 1, 0, 0, .5, true], ['b', 9, 0, 0, 1, true]], artists: [['ana', 1, 0], ['bo', 0, Date.now()]] });
  const { signals, artists, less } = profile.votes();
  const byId = Object.fromEntries(signals.map(([id, w, fresh]) => [id, [w, fresh]]));
  assert.ok(Math.abs(byId.a[0] - 2.2) < 1e-9);
  assert.deepEqual([byId.c, byId.d], [[2, false], undefined]);
  assert.deepEqual([artists, [...less]], [[['ana', 2], ['bo', 0]], ['bo']]);
  const asked = [];
  await discoverAtHome({ lib, signals, artists, less, kept: () => null, now: 0, active: () => true,
    sources: { artist: async ({ name }) => { asked.push(name); return null; }, album: async () => null, search: async () => ({ songs: [] }) } });
  assert.deepEqual(asked.sort(), ['Ana', 'Cy']);
});

test('over the wire: ask, choose, report, and no more', async t => {
  const { base } = await startHome(t);
  const { headers, ask } = await pairWith(base);
  assert.equal((await fetch(base + '/api/suggestions')).status, 401);
  const first = await ask('/api/suggestions?device=pc&name=Studio&finds=1');
  assert.deepEqual([first.v, first.finder, first.suggestions], [1, 'home', []]);
  assert.equal((await ask('/api/suggestions', { device: 'pc', finder: 'pc' })).finder, 'pc');
  await ask('/api/suggestions', { device: 'pc', found: { releases: [], suggestions: many(3) } });
  assert.equal((await ask('/api/suggestions?device=phone&name=Phone')).suggestions.length, 3);
  assert.equal((await fetch(base + '/api/suggestions', { method: 'POST', headers, body: '{"device":"phone","found":{}}' })).status, 409);
  await fetch(base + '/api/suggestions?device=pc', { method: 'DELETE', headers });
  assert.equal((await ask('/api/suggestions?device=phone&name=Phone')).finder, 'home');
});

function device({ reply, plays = 3, saved = { recommendations: { enabled: true, explore: true } } }) {
  const calls = [];
  const rec = forYou({
    store: { get: (k, d) => saved[k] ?? d, set(k, v) { saved[k] = v; } }, tracks: () => [song('own', 'Own', 'Me')],
    taste: () => ({ plays, skips: 0, liked: false }), mixJob: async () => ({ scores: [], picks: [] }), device: () => ({ id: 'pc', name: 'Studio' }), finds: true, changed() {},
    home: { connected: true, conf: { base: 'x', token: 'y' }, async call(p, opts = {}) {
      calls.push([opts.method || 'GET', p.split('?')[0], opts.body]);
      if (p.startsWith('/api/suggestions')) { if (!reply) throw Object.assign(new Error('nothing here'), { status: 404 }); return { v: 1, at: 0, finders: [], releases: [], suggestions: [], ...reply }; }
      if (p.startsWith('/api/web/artist')) return { artist: { similar: [{ name: 'Near' }] } };
      if (p.startsWith('/api/web/search')) return { songs: [song('n1', 'N1', 'Near'), song('v', 'Own (Slowed)', 'Me')] };
      return {};
    } },
  });
  return { rec, calls, saved, asked: () => calls.filter(c => c[1].startsWith('/api/web')).length };
}

test('a device shows what the home found and looks for nothing itself', async () => {
  const o = device({ reply: { finder: 'home', at: Date.now(), suggestions: [song('one'), song('v', 'Own (Sped Up)', 'Me')] } });
  await o.rec.pull();
  assert.deepEqual(o.rec.suggestions.map(x => x.id), ['one'], 'no version of a song that is here');
  assert.equal(o.asked(), 0);
  o.rec.configure('explore', false);
  assert.equal(o.calls.at(-1)[0], 'DELETE');
  o.rec.configure('enabled', false);
});

test('the chosen computer looks, and tells the home; with an older home it looks for itself only', async () => {
  const o = device({ reply: { finder: 'pc' } });
  await o.rec.pull();
  assert.deepEqual(o.rec.suggestions.map(x => x.id), ['n1']);
  const [method, , body] = o.calls.at(-1);
  assert.deepEqual([method, body.device, body.found.suggestions.map(x => x.id)], ['POST', 'pc', ['n1']]);
  await o.rec.pull();
  assert.equal(o.asked(), 2, 'not again for four hours');
  const old = device({ reply: null });
  await old.rec.pull();
  assert.deepEqual([old.rec.finder, old.rec.suggestions.map(x => x.id)], ['', ['n1']]);
  assert.ok(!old.calls.some(c => c[0] === 'POST'));
});

test('the file stays small: devices silent for 30 days are forgotten, and never more than 32 are kept', async t => {
  const o = await make(t);
  await o.s.ask({ device: 'old', name: 'Old', finds: true });
  o.t += 31 * 24 * HOUR;
  for (let i = 0; i < 40; i++) { o.t += 1000; await o.s.ask({ device: 'd' + i, name: 'Device ' + i }); }
  const saved = JSON.parse(await fs.readFile(path.join(o.data, 'suggestions.json'), 'utf8'));
  assert.equal(Object.keys(saved.want).length, 32);
  assert.ok(!saved.want.old && !saved.want.d0 && saved.want.d39, 'the newest stay');
});

test('turned off in the middle of a lookup and on again: the new turn asks again once the old one has ended', async () => {
  let release, gets = 0;
  const saved = { recommendations: { enabled: true, explore: true } };
  const rec = forYou({
    store: { get: (k, d) => saved[k] ?? d, set(k, v) { saved[k] = v; } }, tracks: () => [song('own', 'Own', 'Me')],
    taste: () => ({ plays: 3, skips: 0, liked: false }), mixJob: async () => ({ scores: [], picks: [] }), device: () => ({ id: 'pc', name: 'Studio' }), changed() {},
    home: { connected: true, conf: { base: 'x', token: 'y' }, async call(p, opts = {}) {
      if (!p.startsWith('/api/suggestions') || opts.method) return {};
      gets++;
      if (gets === 1) await new Promise(r => { release = r; });
      return { v: 1, at: Date.now(), finder: 'home', finders: [], releases: [], suggestions: [song('got' + gets)] };
    } },
  });
  const first = rec.pull();
  await new Promise(r => setTimeout(r, 0));
  rec.configure('explore', false);
  rec.configure('explore', true);
  const second = rec.pull();
  release();
  await first; await second;
  assert.equal(gets, 2);
  assert.deepEqual(rec.suggestions.map(x => x.id), ['got2'], 'the answer from before the change is dropped');
});

test('two quick choices of who looks: the later one stays, whichever answer comes last', async () => {
  const answers = [];
  const rec = forYou({
    store: { get: (k, d) => ({ recommendations: { enabled: true, explore: true } })[k] ?? d, set() {} }, tracks: () => [],
    taste: () => ({ plays: 0, skips: 0, liked: false }), mixJob: async () => ({ scores: [], picks: [] }), device: () => ({ id: 'pc', name: 'Studio' }), changed() {},
    home: { connected: true, conf: {}, call: (p, opts = {}) => opts.body?.finder ? new Promise(r => answers.push([opts.body.finder, r])) : Promise.resolve({}) },
  });
  const a = rec.choose('pc'), b = rec.choose('home');
  answers[1][1]({ v: 1, finder: 'home', finders: [] });
  await b;
  answers[0][1](null);
  await a;
  assert.equal(rec.finder, 'home');
});
