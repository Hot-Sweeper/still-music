// What speed and reverb fit a song (app/fits.js, docs/signals.md): what a hand sets and leaves alone comes back
// with the song, a skipped try does not, and a guess for a new song only where it would have been right before.
import test from 'node:test';
import assert from 'node:assert/strict';
import { createFits } from '../../app/fits.js';
import { createSpeed } from '../../app/speed.js';

const box = (x = {}) => { const m = new Map(Object.entries(x)); return { get: (k, d) => m.get(k) ?? d, set: (k, v) => m.set(k, structuredClone(v)), m }; };
let seed = 7;
const rnd = () => (seed = (seed * 1103515245 + 12345) % 2147483648) / 2147483648;
/** A made up sound: one of three kinds, with some of its own. */
const sound = (kind) => { const v = Float32Array.from({ length: 24 }, (_, i) => (rnd() - .5) * .5 + (i % 3 === kind ? 1 : -.5)), l = Math.hypot(...v); return v.map((x) => x / l); };
const library = (n) => new Map(Array.from({ length: n }, (_, i) => ['s' + i, { v: sound(i % 3), title: 'Song ' + i, kind: i % 3 }]));
function app({ songs = library(60), store = box({ speed: { shown: true, seed: '42' } }), on = () => true } = {}) {
  const said = [];
  let heard = 0;
  const FITS = createFits(store, { on, song: (id) => songs.get(id) });
  const SPEED = createSpeed(store, { fits: FITS, hand: (k, id, v, was) => { said.push([k, id, was, v]); FITS.hand(id, k, v, heard); } });
  /** A listen: `set` maps seconds heard to [key, value]; it ends after `s` seconds of 200. */
  const listen = (id, s, set = {}) => {
    for (const [at, [k, v]] of Object.entries(set)) { heard = +at; if (k === 's') SPEED.set(id, v); else SPEED.setReverb(id, v); }
    FITS.ended(id, { heard: s, duration: 200, ran: s >= 132, from: SPEED.from(id) });
    heard = 0;
  };
  return { FITS, SPEED, store, songs, listen, said };
}

test('a speed set by hand and left alone for 30 s comes back with its song, whatever all songs play at', () => {
  const p = app();
  p.listen('s1', 90, { 20: ['s', .85] });
  assert.deepEqual(p.said, [['s', 's1', 1, .85]]);
  p.listen('s2', 60, { 5: ['s', 1.1] });
  assert.equal(p.SPEED.now.speed, 1.1);
  assert.deepEqual(p.SPEED.from('s1').s, [.85, 'song']);
  assert.deepEqual(p.SPEED.from('s9').s, [1.1, 'all'], 'a song never set still plays at the speed for all');
  p.SPEED.newQueue();
  assert.equal(p.SPEED.of('s1'), .85, 'also in the next list');
  // And after a restart.
  assert.equal(app({ songs: p.songs, store: p.store }).SPEED.of('s1'), .85);
});

test('a try that was left soon is not kept, and the setting before it returns', () => {
  const p = app();
  p.listen('s1', 90, { 1: ['s', .85] });
  p.listen('s1', 40, { 25: ['s', 1.3] });
  p.SPEED.set(null, 1);
  assert.equal(p.SPEED.of('s1'), .85);
  // Only the last place the slider rests at counts, from when it came to rest.
  p.listen('s2', 100, { 1: ['s', .6], 90: ['s', .7] });
  assert.equal(p.FITS.of('s2', 's'), null);
});

test('back to normal by hand is a setting too', () => {
  const p = app();
  p.listen('s1', 90, { 1: ['s', 1] });
  p.SPEED.set(null, .8);
  assert.deepEqual(p.SPEED.from('s1').s, [1, 'song']);
});

test('speed and reverb are kept apart', () => {
  const p = app();
  p.listen('s1', 120, { 10: ['s', .8], 100: ['r', .4] });
  p.SPEED.set(null, 1); p.SPEED.setReverb(null, 0);
  assert.equal(p.SPEED.of('s1'), .8);
  assert.equal(p.SPEED.reverbOf('s1'), 0, 'the reverb was left alone for 20 s only');
  p.listen('s1', 120, { 50: ['r', .4] });
  p.SPEED.setReverb(null, 0);
  assert.deepEqual(p.SPEED.fxOf('s1'), { speed: .8, reverb: .4 });
});

test('a speed for all songs becomes a song\'s own after three listens to the end', () => {
  const p = app();
  p.SPEED.set(null, .9);
  for (let i = 0; i < 2; i++) p.listen('s4', 200);
  p.listen('s4', 20); // a skip counts for nothing
  assert.equal(p.FITS.of('s4', 's'), null);
  p.listen('s4', 200);
  p.SPEED.set(null, 1);
  assert.equal(p.SPEED.of('s4'), .9);
});

test('with a new speed for every song the learned one goes before the drawn one', () => {
  const p = app({ store: box({ speed: { shown: true, perSong: true, seed: '42' } }) });
  p.listen('s1', 90, { 1: ['s', .75] });
  p.SPEED.newQueue();
  assert.deepEqual(p.SPEED.from('s1').s, [.75, 'song']);
  assert.equal(p.SPEED.from('s2').s[1], 'drawn');
  for (let i = 0; i < 4; i++) p.listen('s2', 200);
  assert.equal(p.FITS.of('s2', 's'), null, 'a drawn speed teaches nothing');
});

/** Songs of kind 0 slowed to .8 with reverb, the others heard as recorded. */
function taught(p, n = 45, rule = (t) => t.kind === 0) {
  let i = 0;
  for (const [id, t] of p.songs) {
    if (i++ >= n) break;
    if (rule(t, i)) p.listen(id, 190, { 1: ['s', .8], 2: ['r', .3] }); else { p.SPEED.set(null, 1); p.SPEED.setReverb(null, 0); for (let k = 0; k < 3; k++) p.listen(id, 200); }
  }
  p.SPEED.set(null, 1); p.SPEED.setReverb(null, 0);
  p.SPEED.newQueue();
}
test('a new song follows the songs that sound like it, once that proved right', () => {
  const p = app();
  taught(p);
  for (const [id, t] of [...p.songs].slice(45)) {
    const x = p.SPEED.from(id);
    if (t.kind === 0) { assert.equal(x.s[1], 'guess'); assert.ok(x.s[0] <= .85 && x.s[0] >= .8, String(x.s[0])); assert.equal(x.r[1], 'guess'); } else assert.deepEqual(x, { s: [1, 'all'], r: [0, 'all'] });
  }
  // A guess let run is no evidence, and a hand on it is.
  const was = JSON.stringify(p.store.get('fits').songs.s45);
  p.listen('s45', 200);
  assert.equal(JSON.stringify(p.store.get('fits').songs.s45), was);
  p.listen('s45', 200, { 3: ['s', 1] });
  assert.deepEqual(p.SPEED.from('s45').s, [1, 'song']);
  // The speed for all songs, or the sliders put away: nothing is guessed.
  p.SPEED.set(null, 1.1);
  assert.deepEqual(p.SPEED.from('s48').s, [1.1, 'all']);
  p.SPEED.set(null, 1); p.SPEED.use('hidden', true);
  assert.deepEqual(p.SPEED.from('s48').s, [1, 'all']);
});

test('without a pattern, or with few songs set, nothing is guessed', () => {
  const p = app();
  taught(p, 45, () => rnd() < .33);
  for (const [id] of [...p.songs].slice(45)) assert.equal(p.SPEED.from(id).s[1], 'all', id);
  const q = app();
  taught(q, 18);
  for (const [id] of [...q.songs].slice(45)) assert.equal(q.SPEED.from(id).s[1], 'all', id);
});

test('a slowed version is never slowed again on a guess', () => {
  const p = app();
  p.songs.get('s48').title = 'Song (Super Slowed)';
  taught(p);
  assert.equal(p.SPEED.of('s48'), 1);
  assert.notEqual(p.SPEED.of('s51'), 1);
});

test('a guess stays the same for the length of a list, whatever is learned meanwhile', () => {
  const p = app();
  taught(p);
  const was = p.SPEED.of('s48');
  for (let i = 0; i < 40; i++) p.listen('s' + (i - i % 3), 190, { 1: ['s', .6] });
  p.SPEED.set(null, 1);
  assert.equal(p.SPEED.of('s48'), was);
});

test('learning off: nothing is kept or used, and what was learned is gone', () => {
  let on = true;
  const p = app({ on: () => on });
  p.listen('s1', 90, { 1: ['s', .85] });
  p.SPEED.set(null, 1);
  on = false;
  assert.equal(p.SPEED.of('s1'), 1);
  p.FITS.forget();
  p.listen('s2', 90, { 1: ['s', .85] });
  on = true;
  assert.equal(p.SPEED.now.speed, .85);
  assert.equal(p.FITS.count, 0);
  assert.equal(p.store.get('fits', null), null);
  // Its own switch keeps what was learned but does not use it.
  p.listen('s1', 90, { 1: ['s', .7] });
  p.SPEED.set(null, 1);
  p.FITS.setUse(false);
  assert.equal(p.SPEED.of('s1'), 1);
  p.FITS.setUse(true);
  assert.equal(p.SPEED.of('s1'), .7);
});

test('a song on repeat keeps what the hand set, and a found song takes it along when it is kept', () => {
  const p = app();
  p.SPEED.set('s1', .85);
  p.FITS.ended('s1', { heard: 5, duration: 200, again: true, from: p.SPEED.from('s1') });
  assert.deepEqual(p.SPEED.from('s1').s, [.85, 'hand']);
  p.FITS.ended('s1', { heard: 190, duration: 200, ran: true, from: p.SPEED.from('s1') });
  p.FITS.rename('s1', 'n1');
  assert.equal(p.FITS.of('n1', 's')[0], .85);
  assert.equal(p.FITS.of('s1', 's'), null);
});
