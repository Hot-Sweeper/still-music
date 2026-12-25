// A song's own sound (app/adjust.js): the eq part of the contract, and that
// fields a device does not know yet travel along.
import test from 'node:test';
import assert from 'node:assert/strict';
import { cleanAdjust, plainAdjust, boostsAdjust, eqBand, eqSamples, eqHeadroom, eqResponse, eqCurve, adjustSamples, EQ } from '../../app/adjust.js';
import { BANDS, RANGE } from '../../app/chain.js';

const sine = (f, fs, n, amp = 0.25) => Float32Array.from({ length: n }, (_, i) => amp * Math.sin(2 * Math.PI * f * i / fs));
const rmsDb = (x, from = 0) => { let s = 0; for (let i = from; i < x.length; i++) s += x[i] * x[i]; return 10 * Math.log10(s / (x.length - from)); };

test('the eq has the global equalizer\'s bands and range', () => {
  assert.deepEqual([...BANDS], [60, 150, 400, 1000, 2400, 15000]);
  assert.equal(RANGE, 12);
  assert.deepEqual([...EQ.bands], [...BANDS]);
});

test('cleanAdjust keeps an eq, clamps it, and leaves a flat one out', () => {
  const a = cleanAdjust({ at: 5, eq: [3, -20, 0, 0.5, 0, 14] });
  assert.deepEqual(a.eq, [3, -12, 0, 0.5, 0, 12]);
  assert.equal('eq' in cleanAdjust({ at: 5, eq: [0, 0, 0, 0, 0, 0] }), false);
  assert.equal('eq' in cleanAdjust({ at: 5, eq: [1, 2, 3] }), false);
  assert.equal('eq' in cleanAdjust({ at: 5, eq: [1, 2, 3, 4, 5, NaN] }), false);
  assert.equal('eq' in cleanAdjust({ at: 5, eq: 'bass' }), false);
});

test('fields this device does not know are kept as they came', () => {
  const a = cleanAdjust({ at: 9, pan: 0.2, speed: 1.1, reverb: { room: 0.4 } });
  assert.equal(a.speed, 1.1);
  assert.deepEqual(a.reverb, { room: 0.4 });
  assert.equal(a.pan, 0.2);
  // Not a blob of anything: a huge one is dropped.
  assert.equal('big' in cleanAdjust({ at: 9, big: 'x'.repeat(5000) }), false);
});

test('an eq is not plain, and a boost in it can raise peaks', () => {
  assert.equal(plainAdjust({ eq: [0, 0, 0, 0, 0, 0] }), true);
  assert.equal(plainAdjust({ eq: [0, 0, 0, -2, 0, 0] }), false);
  assert.equal(boostsAdjust({ eq: [0, 0, 0, -2, 0, 0] }), false);
  assert.equal(boostsAdjust({ eq: [0, 3, 0, -2, 0, 0] }), true);
  assert.equal(eqHeadroom([0, 5, 0, -2, 0, 0]), 10 ** (-3 / 20));
  assert.equal(eqHeadroom([-1, -5, 0, -2, 0, 0]), 1);
});

test('a band at 0 dB is b = a, and a flat eq passes every sample untouched', () => {
  for (let i = 0; i < 6; i++) for (const fs of [22050, 44100, 48000]) {
    const c = eqBand(i, 0, fs);
    // b0 = 1 and b1 = a1, b2 = a2 (to the last bit or so).
    assert.ok(Math.abs(c.b0 - 1) < 1e-15 && Math.abs(c.b1 - c.a1) < 1e-15 && Math.abs(c.b2 - c.a2) < 1e-15);
  }
  const x = sine(1000, 44100, 4410);
  assert.deepEqual(eqSamples(x, [0, 0, 0, 0, 0, 0], 44100), x);
  const [l, r] = adjustSamples(x, x, { eq: [0, 0, 0, 0, 0, 0] }, 44100);
  assert.deepEqual(l, x); assert.deepEqual(r, x);
});

test('a peaking band lifts a sine at its centre by its gain, less the headroom', () => {
  const fs = 48000;
  for (const [i, f] of [[1, 150], [2, 400], [3, 1000], [4, 2400]]) for (const g of [6, -6, 12]) {
    const eq = [0, 0, 0, 0, 0, 0]; eq[i] = g;
    const x = sine(f, fs, fs);
    const y = eqSamples(x, eq, fs);
    const got = rmsDb(y, fs / 2) - rmsDb(x, fs / 2), want = g - 0.6 * Math.max(0, g);
    assert.ok(Math.abs(got - want) < 0.05, `band ${f} Hz at ${g} dB: ${got.toFixed(3)} dB, want ${want}`);
  }
});

test('the shelves lift what is beyond them', () => {
  const fs = 44100;
  const low = eqSamples(sine(25, fs, fs * 2), [6, 0, 0, 0, 0, 0], fs);
  const lowGain = rmsDb(low, fs) - rmsDb(sine(25, fs, fs * 2), fs);
  assert.ok(Math.abs(lowGain - (6 - 3.6)) < 0.8, `low shelf: ${lowGain}`);
  const high = eqSamples(sine(19000, fs, fs), [0, 0, 0, 0, 0, -6], fs);
  const highGain = rmsDb(high, fs / 2) - rmsDb(sine(19000, fs, fs), fs / 2);
  assert.ok(Math.abs(highGain + 6) < 0.8, `high shelf: ${highGain}`);
});

test('the eq is the same on both sides and comes before the rest', () => {
  const fs = 44100, x = sine(1000, fs, 4410);
  const [l, r] = adjustSamples(x, x, { pan: 0.5, eq: [0, 0, 0, 6, 0, 0] }, fs);
  const e = eqSamples(x, [0, 0, 0, 6, 0, 0], fs);
  for (let i = 0; i < x.length; i += 97) { assert.ok(Math.abs(l[i] - e[i] * 0.5) < 1e-6); assert.ok(Math.abs(r[i] - e[i]) < 1e-6); }
});

test('the bands together: a band peaks at its gain at its centre, as a sine through them hears', () => {
  for (let i = 1; i <= 4; i++) for (const g of [6, -4.5, 12]) {
    const gs = [0, 0, 0, 0, 0, 0]; gs[i] = g;
    assert.ok(Math.abs(eqResponse(gs, EQ.bands[i]) - g) < 0.05, `band ${i} at ${g}`);
  }
  // Shelves: half at the corner, most of it out past it.
  assert.ok(Math.abs(eqResponse([8, 0, 0, 0, 0, 0], 60) - 4) < 0.1);
  assert.ok(eqResponse([0, 0, 0, 0, 0, 8], 22000) > 6.5);
  // What a sine through eqSamples gains, less the headroom.
  const g = [5, -3, 2, 4, -6, 3], fs = 48000;
  for (const f of [45, 250, 700, 1700, 5000]) {
    const x = Float32Array.from({ length: fs }, (_, n) => 0.2 * Math.sin(2 * Math.PI * f * n / fs));
    const y = eqSamples(x, g, fs);
    const rms = (a) => Math.sqrt(a.slice(fs / 2).reduce((s, v) => s + v * v, 0) / (fs / 2));
    const heard = 20 * Math.log10(rms(y) / rms(x)) - 20 * Math.log10(eqHeadroom(g));
    assert.ok(Math.abs(heard - eqResponse(g, f)) < 0.1, `at ${f} Hz: ${heard} vs ${eqResponse(g, f)}`);
  }
});

test('the equalizers line passes through every dot, never overshoots, and flat is a straight line', () => {
  const nums = (d) => d.split(/[MC]/).filter(Boolean).map((seg) => seg.trim().split(/\s+/).map(Number));
  const dots = (g) => g.map((v, i) => [(Math.log(EQ.bands[i]) - Math.log(28)) / (Math.log(22000) - Math.log(28)) * 1000, (EQ.range - v) / (2 * EQ.range) * 200]);
  const g = [5, -3, 2, 2, -6, 3];
  const segs = nums(eqCurve(g));
  // Each cubic ends on a knot: the left edge, the six dots, the right edge.
  const ends = segs.slice(1).map((s) => s.slice(4, 6));
  dots(g).forEach(([x, y], i) => { assert.ok(Math.abs(ends[i][0] - x) < 0.1 && Math.abs(ends[i][1] - y) < 0.1, `dot ${i}`); });
  // Between two equal neighbours (400 Hz and 1 kHz at +2) the line stays level: both control points on it.
  const mid = segs[4];
  assert.ok(Math.abs(mid[1] - dots(g)[2][1]) < 0.1 && Math.abs(mid[3] - dots(g)[2][1]) < 0.1);
  // Flat is a straight line along 0 dB.
  const ys = nums(eqCurve([0, 0, 0, 0, 0, 0])).flatMap((s) => s.filter((_, i) => i % 2 === 1));
  assert.deepEqual([...new Set(ys)], [100]);
});
