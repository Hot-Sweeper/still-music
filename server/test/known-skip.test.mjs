// A skip is not always a no (December 2026): a song you know, skipped, only rests and says
// nothing against your taste; skipping known songs means looking for something new, so radio,
// autoplay and Freeplay lean to songs barely heard for a while.
import test from 'node:test';
import assert from 'node:assert/strict';
import { listeningProfile } from '../../app/listening-profile.js';
import { radio } from '../../app/sound.js';
import { freeplay } from '../../app/freeplay.js';

const day = 86400000;
function profile() {
  let now = 21000 * day;
  const data = {};
  const store = { get: (k, d) => data[k] ?? d, set: (k, v) => (data[k] = structuredClone(v)) };
  const p = listeningProfile(store, () => true, () => now);
  return { p, weight: (id, base = 2) => p.model(() => null).weight(id, base), later: (ms) => (now += ms) };
}

test('a known song skipped keeps its weight; an unknown song skipped twice loses some', () => {
  const { p, weight, later } = profile();
  // 'same' has the same history as 'known' and is never skipped: the two must stay equal.
  for (const id of ['known', 'same', 'new']) p.record('listen', id, { duration: 180, heard: 170, chosen: true });
  later(day);
  const before = { fresh: weight('new') };
  for (let i = 0; i < 3; i++) {
    later(60000);
    p.record('listen', 'known', { duration: 180, heard: 5, known: true });
    p.record('listen', 'new', { duration: 180, heard: 5 });
  }
  assert.equal(weight('known'), weight('same'));
  assert.ok(weight('new') < before.fresh, `${weight('new')} < ${before.fresh}`);
});

function library() {
  let s = 5;
  const rnd = () => ((s = (s * 1103515245 + 12345) & 0x7fffffff) / 0x7fffffff);
  const unit = (v) => { const n = Math.hypot(...v); return v.map((x) => x / n); };
  const tracks = [], stats = new Map();
  for (let i = 0; i < 240; i++) {
    const t = { id: 's' + i, artist: 'a' + (i % 50), title: 't' + i, v: unit(Array.from({ length: 12 }, () => rnd() - .5)), energy: .5 };
    tracks.push(t);
    // A third barely heard, the rest played often, a fifth liked.
    stats.set(t.id, { plays: i % 3 === 0 ? 0 : 3 + (i % 5), skips: 0, last: 0, liked: i % 5 === 1 });
  }
  return { tracks, stats, base: { taste: (t) => stats.get(t.id), affinity: new Map(), avoid: [], now: 1e13, hour: 15 } };
}
const newShare = (out, stats) => out.filter((t) => !stats.get(t.id).plays && !stats.get(t.id).liked).length / out.length;

test('exploring, radio and autoplay bring mostly songs barely heard', () => {
  const { tracks, stats, base } = library();
  let calm = 0, keen = 0;
  for (let k = 0; k < 8; k++) {
    let r = k; const random = () => ((r = (r * 9301 + 49297) % 233280) / 233280);
    calm += newShare(radio(tracks[k * 9], tracks, 20, new Set(), { ...base, random }), stats);
    r = k; keen += newShare(radio(tracks[k * 9], tracks, 20, new Set(), { ...base, random, explore: true }), stats);
  }
  calm /= 8; keen /= 8;
  // Measured: about .20 calm, .57 exploring (a third of this library is barely heard).
  assert.ok(calm < .45, `calm ${calm.toFixed(2)}`);
  assert.ok(keen > .5 && keen > 2 * calm, `exploring ${keen.toFixed(2)}`);
});

test('exploring, Freeplay brings mostly songs barely heard', () => {
  const { tracks, stats, base } = library();
  const run = (explore) => {
    let r = 3; const random = () => ((r = (r * 9301 + 49297) % 233280) / 233280);
    const played = [];
    for (let i = 0; i < 12; i++) played.push(...freeplay(tracks, played.map((t) => t.id).reverse(), 3, { ...base, explore, random }));
    return newShare(played, stats);
  };
  const calm = run(false), keen = run(true);
  assert.ok(keen > .6 && keen > calm + .2, `calm ${calm.toFixed(2)}, exploring ${keen.toFixed(2)}`);
});

test('a resting song steps back in Freeplay and radio for a few days, then comes back', () => {
  const unit = (v) => { const n = Math.hypot(...v); return v.map((x) => x / n); };
  const now = 1e13;
  const seed = { id: 'seed', artist: 's', title: 'seed', v: unit([1, 0, 0]), energy: .5 };
  const fav = { id: 'fav', artist: 'f', title: 'fav', v: unit([1, .5, 0]), energy: .5 };
  const other = { id: 'other', artist: 'o', title: 'other', v: unit([1, .5, .5]), energy: .5 };
  const tracks = [seed, fav, other];
  const taste = (tired) => (t) => ({ plays: 5, skips: 0, last: 0, liked: t.id === 'fav', tired: t.id === 'fav' ? tired : 0 });
  const opts = (tired) => ({ taste: taste(tired), affinity: new Map([['fav', .3]]), avoid: [], now, hour: 15, random: () => .5 });
  assert.equal(radio(seed, tracks, 1, new Set(), opts(0))[0].id, 'fav');
  assert.equal(radio(seed, tracks, 1, new Set(), opts(now - 3600e3))[0].id, 'other');
  assert.equal(radio(seed, tracks, 1, new Set(), opts(now - 8 * day))[0].id, 'fav');
  assert.equal(freeplay(tracks, ['seed'], 1, opts(0))[0].id, 'fav');
  assert.equal(freeplay(tracks, ['seed'], 1, opts(now - 3600e3))[0].id, 'other');
});
