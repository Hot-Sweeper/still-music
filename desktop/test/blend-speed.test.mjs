// Blends between songs at their own speeds (app/blend.js planAt, planGlided): the plan is made in real time,
// so at 0.8x a blend lasts 1/0.8 as long, a landing on both beats still lands on both in what is heard, and
// at 1.00x it is planBlend() exactly. The songs and numbers of the phone's BlendSpeedTest.kt.
import test from 'node:test';
import assert from 'node:assert/strict';
import { planBlend, planAt, planGlided, wall, beatOf } from '../../app/blend.js';

const song = (inAt, end, tail, head, bpm, beat, pulse = .9, loud = -14) => ({
  loud, duration: end + 1, edges: { in: inAt, end, out: end - 1, rise: .1, last: end - .5, head, tail }, feel: { bpm, beat, pulse },
});
const steps = (n, f) => Array.from({ length: n }, (_, k) => f(k));
const back = (k) => (48 - k) * .25;
const hits = steps(32, () => 0);
const cut = steps(48, (k) => (k === 47 ? -2 : 0));
const ring = steps(48, (k) => (back(k) > 2 ? 0 : -40 * (1 - back(k) / 2)));
const fadeOut = steps(48, (k) => (back(k) > 8 ? 0 : -16 * (1 - back(k) / 8)));
const slowIn = steps(32, (k) => (k < 8 ? -24 + 3 * k : 0));
const beatA = .5;
const aCut = song(.4, 180, cut, hits, 120, 180 - .01 - 359 * beatA), aRing = song(.4, 180, ring, hits, 120, .23), aFade = song(.4, 180, fadeOut, hits, 120, .23);
const b100 = song(.6, 200, cut, hits, 100, 1.05), b120 = song(.6, 200, cut, slowIn, 120, .71), b80 = song(.6, 200, cut, hits, 80, .95);
const noBeat = song(.6, 200, cut, slowIn, 128, .3, .1, null), noBeatHit = song(.6, 200, cut, hits, 128, .3, .1);
const close = (a, b, e, what) => assert.ok(Math.abs(a - b) <= e, `${what}: ${a} is not ${b}`);
const offGrid = (t, x, speed) => { const p = beatOf(t), b = t.feel.beat; return Math.abs(x - (b + Math.round((x - b) / p) * p)) / speed; };

test('at 1.00x a blend is planned exactly as ever', () => {
  for (const a of [aCut, aRing, aFade, b120, noBeat]) for (const b of [b100, b120, b80, noBeat, { loud: null, duration: 100 }]) {
    for (const o of [{}, { level: false, target: -18, duration: 181 }]) assert.deepEqual(planAt(a, b, 1, 1, o), planBlend(a, b, o));
  }
  assert.deepEqual(planAt({ loud: -10 }, b100, 1, 1, { duration: 150 }), planBlend({ loud: -10 }, b100, { duration: 150 }));
  assert.equal(wall(aCut, 1), aCut);
});

test('a blend lasts as long as it sounds: longer when slowed, shorter when sped up', () => {
  for (const [a, b, tol] of [[aCut, b100, .005], [aRing, b100, .005], [aFade, b120, .005], [aRing, noBeatHit, .26], [aFade, noBeat, .26]]) {
    const one = planBlend(a, b);
    for (const speed of [.8, 1.2]) {
      const p = planAt(a, b, speed, speed), what = `${one.kind} at ${speed}`;
      assert.equal(p.kind, one.kind);
      close((p.land - p.at) / speed, (one.land - one.at) / speed, tol, `${what}, start to landing`);
      close(p.outDur, one.outDur / speed, tol + (one.kind === 'fade' ? 0 : .05), `${what}, length`);
      assert.equal(p.out.length, Math.max(3, Math.round(p.outDur / .01) + 1));
      close(p.end, one.end, 1e-9, `${what}, end`);
      close(p.offset, one.offset, 1e-9, `${what}, offset`);
    }
  }
  // A song that was never measured keeps its plain 6 s in what is heard.
  const p = planAt({ loud: -10 }, b100, .75, 1.2, { duration: 150 });
  close(p.outDur, 6, 1e-9, 'plain');
  close(p.at, 150 - 6 * .75, 1e-9, 'plain start');
});

test('a landing on both beats stays on both in real time', () => {
  for (const [a, b, speeds] of [
    [aCut, b100, [[.8, .8], [1.2, 1.2], [.8, 1.2], [1.2, .8], [1, 1]]], [aRing, b100, [[.8, .8], [1.2, 1.2], [.8, 1.2], [1.2, .8], [1, 1]]],
    [aFade, b120, [[.8, .8], [1.2, 1.2], [1, 1]]], [aFade, b80, [[.8, 1.2]]],
  ]) for (const [sa, sb] of speeds) {
    const p = planAt(a, b, sa, sb), what = `${p.kind} at ${sa}/${sb}`;
    const ratio = (beatA / sa) / (beatOf(b) / sb), many = Math.max(ratio, 1 / ratio);
    assert.equal(p.swap != null, many <= 1.045 || Math.abs(many - 2) <= .09, what);
    assert.ok(offGrid(a, p.land, sa) < .003, `${what}: the old song is off its beat`);
    assert.ok(offGrid(b, p.offset + (p.land - p.at) / sa * sb, sb) < .003, `${what}: the new song is off its beat`);
    if (p.swap != null) close(p.swap, (p.land - p.at) / sa, 1e-9, what);
  }
});

test('the envelopes follow the speed', () => {
  const slow = wall(aFade, .8), t = slow.edges.tail;
  assert.equal(t.length, 60); // 12 s of song are 15 s at 0.8x
  assert.equal(wall(aFade, 1.25).edges.tail.length, 38);
  assert.equal(slow.edges.head.length, 40);
  assert.equal(t.at(-40), 0); // the last 8 s of song are the last 10 s
  assert.ok(t.at(-39) < 0 && t.at(-1) < -15);
  close(slow.edges.end, 225, 1e-9, 'end'); close(slow.feel.bpm, 96, 1e-9, 'bpm'); close(slow.feel.beat, .23 / .8, 1e-9, 'beat');
});

test('while both songs glide to another speed the curves stay on the same places of the songs', () => {
  for (const [a, b] of [[aFade, b120], [aRing, b100], [{ loud: -10 }, b100]]) for (const [from, to] of [[.8, 1.2], [1.2, .7], [.5, 1.5]]) {
    const p = planAt(a, b, from, from, { duration: 180 }), ms = Math.max(3, p.outDur), g = planGlided(p, from, to, ms);
    // Seconds of the old song gone by `t`, stepped as the decks are.
    const gone = (t, n = 20000) => { let s = 0; for (let i = 0; i < n; i++) { const x = (i + .5) / n * t; s += (from + (to - from) * (.5 - .5 * Math.cos(Math.PI * Math.min(1, x / ms)))) * t / n; } return s; };
    const what = `${p.kind} ${from} to ${to}`;
    close(gone(g.outDur), p.outDur * from, .002, `${what}: ends at the same place`);
    if (p.swap != null) close(gone(g.swap), p.swap * from, .002, `${what}: the bass swaps at the same place`);
    if (p.out) for (const u of [.1, .35, .6, .85]) {
      const at = (c, dur, t) => { const x = t / dur * (c.length - 1), k = Math.min(c.length - 2, Math.floor(x)); return c[k] + (c[k + 1] - c[k]) * (x - k); };
      const t = u * g.outDur;
      for (const k of ['out', 'in']) close(at(g[k], g.outDur, t), at(p[k], p.outDur, gone(t) / from), .03, `${what}: ${k} at ${u}`);
    }
  }
  const p = planAt(aFade, b120, .8, .8);
  assert.equal(planGlided(p, .8, .8, 6), p);
});
