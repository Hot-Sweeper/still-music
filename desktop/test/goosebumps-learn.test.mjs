// What a goosebumps moment teaches (app/goosebumps.js): not the pair, but what worked after songs like those.
import test from 'node:test';
import assert from 'node:assert/strict';
import { arcOf, goodPath, learned, pathOf, eventsOf, PATH } from '../../app/goosebumps.js';
import { pickBy } from '../../app/upnext.js';
import { mergeMemory } from '../../app/shuffle.js';

// Two calm sounds and two loud ones: in each pair the songs are other songs, only the kind is the same.
const unit = (v) => { const n = Math.hypot(...v); return Float32Array.from(v, (x) => x / n); };
const songs = new Map();
const kinds = { calm: [[1, 0, 0, 0], .2], hit: [[0, 1, 0, 0], .75], other: [[0, 0, 1, 0], .75], mid: [[0, 0, 0, 1], .45] };
let s = 9; const rnd = () => (s = (s * 16807) % 2147483647) / 2147483647;
for (const [kind, [v, energy]] of Object.entries(kinds)) for (let i = 0; i < 30; i++) {
  songs.set(`${kind}-${i}`, { id: `${kind}-${i}`, title: `${kind} ${i}`, artist: `a ${kind} ${i}`, v: unit([...v.map((x) => x + .25 * (rnd() - .5)), ...Array.from({ length: 12 }, () => .7 * (rnd() - .5))]), energy: energy + .06 * (rnd() - .5) });
}
const song = (id) => songs.get(id), tracks = [...songs.values()];
const heard = (...ids) => ids.map((id) => ({ id, how: 'heard', at: 1 }));
const moment = { path: heard('calm-0', 'calm-1', 'calm-2', 'calm-3'), to: 'hit-0' };

test('after other calm songs, another song of the kind that hit is worth most, not the pair', () => {
  const g = learned(heard('calm-10', 'calm-11', 'calm-12', 'calm-13'), [moment], song);
  assert.ok(g.fit > .8, `alike ${g.fit}`);
  const mean = (kind) => Array.from({ length: 20 }, (_, i) => g.gain(song(`${kind}-${i + 5}`))).reduce((a, b) => a + b) / 20;
  assert.ok(mean('hit') > .5 && mean('hit') > 1.6 * mean('other') && mean('hit') > 3 * mean('calm'), ['hit', 'other', 'calm'].map((k) => mean(k).toFixed(2)).join());
});

test('after loud songs the same moment says next to nothing', () => {
  const g = learned(heard('other-10', 'other-11', 'other-12'), [moment], song);
  assert.ok(!g || g.gain(song('hit-9')) < .15);
  assert.equal(learned(heard('calm-1'), [], song), null);
});

test('now and then a pick leaves the calm for it, only after songs let run and never after a skip', () => {
  const lib = { tracks, byId: songs, taste: () => ({ plays: 1, skips: 0, last: 0, liked: false }), affinity: new Map() };
  const run = (events, moments) => { let hit = 0, off = 0; for (let k = 0; k < 200; k++) { const { ids: [id], probe } = pickBy(events, 1, lib, { probes: true, moments, now: 1e13, hour: 15 }); if (id.startsWith('hit')) { hit++; assert.equal(probe, id); } else if (!id.startsWith('calm')) off++; } return { hit, off }; };
  const moments = [{ path: pathOf(moment.path, 'hit-0'), to: 'hit-0' }];
  const calm = heard('calm-10', 'calm-11', 'calm-12', 'calm-13');
  const got = run(calm, moments);
  assert.ok(got.hit > 40 && got.hit < 120, JSON.stringify(got));
  assert.equal(run(calm, []).hit, 0);
  assert.equal(run([...calm.slice(0, 3), { id: 'hit-3', how: 'skipped', at: 1 }], moments).hit, 0);
});

test('the way is kept short, cleaned, and joined between devices', () => {
  const way = pathOf([...heard(...Array.from({ length: 12 }, (_, i) => `calm-${i}`)), { id: 'mid-1', how: 'skipped', at: 1 }], 'hit-0');
  assert.equal(way.length, PATH);
  assert.equal(way.at(-1), 's:mid-1');
  assert.deepEqual(eventsOf(way).at(-1), { id: 'mid-1', how: 'skipped' });
  assert.equal(arcOf(eventsOf(['s:mid-1']), song), null);
  assert.equal(goodPath('x'), null);
  assert.deepEqual(goodPath(['h:calm-1', 'x:calm-2', 'h:../../x', 3]), ['h:calm-1']);
  const memory = {};
  mergeMemory(memory, { hits: { 'calm-3>hit-0': { on: true, at: 5, path: way, more: 1 } } });
  assert.deepEqual(memory.hits['calm-3>hit-0'], { on: true, at: 5, path: way });
});
