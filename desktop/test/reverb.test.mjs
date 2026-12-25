// The reverb slider's sound on the computer (app/plate.js, space-worklet.js, space.js) against the
// phone's (android Dsp.kt class Plate, SpaceProcessor.kt): the same numbers, the same levels and
// decay, the same at every speed, no click anywhere, and nothing at all at 0. The last tests run the
// real worklet in a hidden Electron.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { execFile } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { createPlate, createSpace, roomOf, dryGain, wetGain, PLATE, LEVELS } from '../../app/plate.js';
import { createSpaces } from '../../app/space.js';

const FS = 48000;
const here = (p) => fileURLToPath(new URL(p, import.meta.url));
const near = (a, b, eps, what = '') => assert.ok(Math.abs(a - b) <= eps, `${what} ${a} is not ${b} (within ${eps})`);
const db = (p) => 10 * Math.log10(Math.max(p, 1e-30));
const energy = (x, from = 0, to = x.length) => { let e = 0; for (let i = Math.max(0, Math.round(from)); i < Math.min(x.length, Math.round(to)); i++) e += x[i] * x[i]; return e; };
const floats = (n) => new Float32Array(n);
/** Seeded noise, so every run is the same. */
function noise(n, gain = .2, seed = 7) { return Float32Array.from({ length: n }, () => { seed = (Math.imul(seed, 1103515245) + 12345) >>> 0; return gain * (seed / 0x80000000 - 1); }); }
/** Pink, about -20 dBFS (Paul Kellet's filter), as the phone's loudness test uses. */
function pink(n, seed) {
  const w = noise(n, 1, seed), b = [0, 0, 0, 0, 0, 0];
  const k = [[.99886, .0555179], [.99332, .0750759], [.969, .153852], [.8665, .3104856], [.55, .5329522], [-.7616, -.016898]];
  return w.map((v) => { let s = v * .5362; k.forEach(([a, g], i) => { b[i] = a * b[i] + v * g; s += b[i]; }); return s * .087; });
}
/** l and r through a plate or a space in the audio thread's own steps; `each(i)` may change it before each one. */
function run(p, l, r, n = l.length, each) {
  const yl = floats(n), yr = floats(n), Q = 128, pad = (x) => (x.length >= n ? x : Float32Array.from({ length: n }, (_, i) => x[i] || 0)), xl = pad(l), xr = pad(r);
  for (let i = 0; i < n; i += Q) { each?.(i); const m = Math.min(Q, n - i); p.process(xl.subarray(i, i + m), xr.subarray(i, i + m), yl.subarray(i, i + m), yr.subarray(i, i + m), m); }
  return [yl, yr];
}
const plate = (v, rate = FS) => { const p = createPlate(rate); p.set(v); return p; };
/** Seconds to fall 60 dB: Schroeder's backward integral, a line from -5 to -35 dB (Acoustics.kt rt60). */
function rt60([l, r], rate = FS) {
  const e = new Float64Array(l.length);
  let a = 0, k = 0, sx = 0, sy = 0, sxx = 0, sxy = 0;
  for (let i = l.length - 1; i >= 0; i--) e[i] = a += l[i] ** 2 + r[i] ** 2;
  for (let i = 0; i < e.length; i++) {
    const d = db(e[i] / e[0]), t = i / rate;
    if (d > -5) continue;
    if (d < -35) break;
    k++; sx += t; sy += d; sxx += t * t; sxy += t * d;
  }
  return -60 * (k * sxx - sx * sx) / (k * sxy - sx * sy);
}
/** A second order pass, Butterworth, run `times` over. */
function pass(x, hz, kind, times = 2) {
  const w = 2 * Math.PI * hz / FS, cos = Math.cos(w), al = Math.sin(w) / Math.SQRT2, hi = kind === 'high', b = (hi ? 1 + cos : 1 - cos) / 2 / (1 + al), b1 = hi ? -2 * b : 2 * b, a1 = -2 * cos / (1 + al), a2 = (1 - al) / (1 + al);
  for (let k = 0; k < times; k++) { let x1 = 0, x2 = 0, y1 = 0, y2 = 0; x = Float64Array.from(x, (v) => { const y = b * v + b1 * x1 + b * x2 - a1 * y1 - a2 * y2; x2 = x1; x1 = v; y2 = y1; y1 = y; return y; }); }
  return x;
}
const octave = (y, hz) => y.map((x) => pass(pass(x, hz / 1.414, 'high'), hz * 1.414, 'low'));
/** x played at speed `s`, the way a record is (windowed sinc, so nothing is lost on the way). */
function play(x, s, n) {
  const W = 24, c = Math.min(1, 1 / s) * .97, y = floats(n);
  for (let i = 0; i < n; i++) {
    const p = i * s, k0 = Math.floor(p);
    if (k0 - W > x.length) break;
    let v = 0;
    for (let k = Math.max(0, k0 - W + 1); k <= Math.min(x.length - 1, k0 + W); k++) { const u = p - k, z = Math.PI * u * c; v += x[k] * c * (z ? Math.sin(z) / z : 1) * (.42 + .5 * Math.cos(Math.PI * u / W) + .08 * Math.cos(2 * Math.PI * u / W)); }
    y[i] = v;
  }
  return y;
}

/* ---- the phone's numbers */
const dsp = fs.readFileSync(here('../../android/app/src/main/java/app/still/music/audio/Dsp.kt'), 'utf8');
const slider = fs.readFileSync(here('../../android/app/src/main/java/app/still/music/audio/SpaceProcessor.kt'), 'utf8');

test('every number of the plate is the phone\'s', () => {
  const list = (name) => { const m = dsp.match(new RegExp(`val ${name} = \\w+ArrayOf\\(([^)]*)\\)`)); assert.ok(m, name); return m[1].split(',').map((s) => s.trim()).filter(Boolean).map((s) => parseFloat(s)); };
  const one = (name, src = dsp) => { const m = src.match(new RegExp(`const val ${name} = ([\\d.e-]+)`)); assert.ok(m, name); return +m[1]; };
  for (const [key, name] of Object.entries({ line: 'LINE_MS', lfo: 'LFO_HZ', apL: 'AP_MS_L', apR: 'AP_MS_R', apG: 'AP_G', inL: 'IN_L', inR: 'IN_R', outL: 'OUT_L', outR: 'OUT_R', tapL: 'TAP_ORDER_L', tapR: 'TAP_ORDER_R', energy: 'ENERGY' })) assert.deepEqual(PLATE[key], list(name), name);
  for (const [key, name] of Object.entries({ tapMax: 'TAP_MAX', inGain: 'IN_GAIN', erGain: 'ER_GAIN', dampHz: 'DAMP_HZ', trim: 'DECAY_TRIM', modMs: 'MOD_MS' })) assert.equal(PLATE[key], one(name), name);
  // The slider: the room at an amount, the wet share, the glide and the knee.
  assert.match(dsp, /Params\(1\.8 \+ 2\.2 \* a\.pow\(1\.5\), 0\.020 \+ 0\.020 \* a, 6500\.0 - 1500\.0 \* a, 150\.0 \+ 100\.0 \* a\)/);
  assert.deepEqual(roomOf(0), { decay: 1.8, pre: .02, high: 6500, low: 150 });
  assert.deepEqual(roomOf(1), { decay: 4, pre: .04, high: 5000, low: 250 });
  assert.match(slider, /WET_MAX \* a\.pow\(1\.6\)/);
  assert.match(slider, /1 \/ sqrt\(0\.92 \+ 0\.044 \* a\)/);
  assert.equal(one('GLIDE_S', slider), .08);
  assert.equal(one('KNEE', slider), .891);
  near(20 * Math.log10(wetGain(1) / dryGain(1)), 10 * Math.log10(one('WET_MAX', slider)), 1e-9);
});

test('the bare network is as loud as the phone\'s own code measured it, at every decay and sample rate', () => {
  // Dsp.kt energies: an impulse into either side, one after the other, both sides' energy.
  const energies = (rate, t) => {
    const n = Math.trunc((t * 1.1 + .15) * rate), p = createPlate(rate, t), e = [0, 0];
    for (let side = 0; side < 2; side++) { const x = [floats(n), floats(n)]; x[side][0] = 1; p.clear(); run(p, ...x).forEach((y, c) => { e[c] += energy(y) / 2; }); }
    return e;
  };
  for (let k = 0; k < 16; k++) { const [l, r] = energies(FS, .2 * 1.25 ** k); near((l + r) / 2, PLATE.energy[k], 1e-4, `decay ${k}`); }
  const at = energies(FS, .8).map((e, i) => e / LEVELS.find(([r]) => r === FS)[i + 1])[0]; // the curve at 0.8 s
  for (const [rate, l, r] of LEVELS) { const e = energies(rate, .8); near(e[0] / at, l, 2e-5, `${rate} left`); near(e[1] / at, r, 2e-5, `${rate} right`); }
});

test('a click rings as on the phone, window by window', () => {
  // Dsp.kt's maths carried over line by line (every Float rounded), a click on the left at 48 kHz: dB in each window, left and right.
  const from = [.02, .03, .04, .06, .1, .2, .5, 1, 2, 3], want = {
    .1: [[-36.63, -30.14, -21.92, -13.92, -8.18, -9.76, -20.41, -36.01, -66.13], [-37.11, -30.11, -21.92, -14.33, -8.15, -9.50, -20.26, -35.97, -66.45]],
    .4: [[-45.15, -33.70, -23.65, -15.48, -8.55, -8.92, -17.26, -29.71, -53.97], [-48.35, -34.27, -24.36, -15.57, -8.67, -8.74, -17.04, -29.83, -54.29]],
    1: [[null, null, -30.48, -18.72, -10.29, -8.30, -12.59, -19.76, -34.51], [null, null, -31.07, -19.01, -10.43, -8.14, -12.47, -19.87, -34.84]],
  };
  for (const [amount, sides] of Object.entries(want)) {
    const x = floats(3 * FS); x[0] = 1;
    run(plate({ amount: +amount }), x, floats(3 * FS)).forEach((y, c) => sides[c].forEach((w, i) => { const e = energy(y, from[i] * FS, from[i + 1] * FS); if (w == null) assert.equal(e, 0); else near(db(e), w, .011, `${amount} from ${from[i]} s`); }));
  }
});

test('it falls 60 dB in the room\'s time, the highs sooner', (t) => {
  for (const rate of [44100, 48000]) for (const amount of [.3, .6, 1]) {
    const n = Math.round((roomOf(amount).decay * 1.4 + .3) * rate), x = floats(n); x[0] = Math.SQRT1_2;
    const y = run(plate({ amount }, rate), x, x), whole = rt60(y, rate);
    near(whole / roomOf(amount).decay, 1, .1, `${amount} at ${rate}`);
    if (rate !== FS) continue;
    const [low, mid, high] = [250, 1000, 4000].map((hz) => rt60(octave(y, hz)));
    t.diagnostic(`${amount * 100} %: ${whole.toFixed(2)} s for ${roomOf(amount).decay.toFixed(2)} s; 250 Hz ${low.toFixed(2)}, 1 kHz ${mid.toFixed(2)}, 4 kHz ${high.toFixed(2)} s`);
    assert.ok(low > mid && mid > high);
  }
});

/* ---- speed */
test('a slowed or sped up song has the phone\'s reverb, though here the speed comes first', (t) => {
  // A hit under 9 kHz, so both ways carry all of it. The phone: plate, then speed. Here: speed, then plate.
  const hit = floats(FS / 4); hit[200] = 1;
  const x = Float32Array.from(pass(hit, 9000, 'low')), n = 5 * FS, amount = .4;
  for (const speed of [.5, .85, 1.5]) {
    const phone = run(plate({ amount }), x, x, n).map((y) => play(y, speed, n));
    const xs = play(x, speed, FS), y = run(plate({ amount, speed }), xs, xs, n);
    const pre = (roomOf(amount).pre + 200 / FS) / speed;
    const says = (z) => [[0, .02], [.02, .05], [.05, .1], [0, 5]].map(([a, b]) => db(z.reduce((e, c) => e + energy(c, (pre + a) * FS, (pre + b) * FS), 0)));
    const falls = (z) => [rt60(z), ...[250, 1000, 2500].map((hz) => rt60(octave(z, hz)))];
    const [pe, ye, pf, yf] = [says(phone), says(y), falls(phone), falls(y)], f = (l) => l.map((v) => v.toFixed(2)).join(' ');
    t.diagnostic(`${speed}x: first 20, 50, 100 ms and all, dB: phone ${f(pe)}, here ${f(ye)}; decay, 250, 1000, 2500 Hz, s: phone ${f(pf)}, here ${f(yf)}`);
    pe.forEach((e, i) => near(ye[i], e, .7, `${speed}x level ${i}`));
    pf.forEach((e, i) => near(yf[i] / e, 1, speed === .5 ? .05 : .03, `${speed}x decay ${i}`));
    if (speed === .85) pe.forEach((e, i) => near(ye[i], e, .25, `0.85x level ${i}`));
  }
});

test('with Keep pitch the tail is as much longer and no darker', () => {
  const x = floats(FS); x[0] = Math.SQRT1_2;
  const one = run(plate({ amount: .4 }), x, x, 4 * FS), slow = run(plate({ amount: .4, speed: .7, keepPitch: true }), x, x, 6 * FS);
  near(rt60(slow) * .7 / rt60(one), 1, .04);
  for (const hz of [250, 1000, 4000]) near(rt60(octave(slow, hz)) * .7 / rt60(octave(one, hz)), 1, .06, `${hz} Hz`);
  // Its colour: the share of what is above 2 kHz.
  const bright = (y) => db(energy(pass(y[0], 2000, 'high')) / energy(y[0]));
  near(bright(slow), bright(one), .5);
});

test('while it rings, a tail bends with the speed as on the phone, and with Keep pitch it does not', () => {
  // 440 Hz for a second, then the slider's 160 ms glide to 0.85x.
  const n = 3 * FS, x = Float32Array.from({ length: n }, (_, i) => (i < FS ? .3 * Math.min(1, i / 960, (FS - i) / 960) * Math.sin(2 * Math.PI * 440 * i / FS) : 0));
  const hz = (y, a, b) => { let best = 0, at = 0; for (let h = 330; h < 480; h++) { let c = 0, s = 0; for (let i = a * FS; i < b * FS; i++) { const w = .5 - .5 * Math.cos(2 * Math.PI * (i - a * FS) / ((b - a) * FS)); c += w * y[i] * Math.cos(2 * Math.PI * h * i / FS); s += w * y[i] * Math.sin(2 * Math.PI * h * i / FS); } if (c * c + s * s > best) { best = c * c + s * s; at = h; } } return at; };
  for (const keepPitch of [false, true]) {
    const p = createPlate(FS); if (keepPitch) { p.set({ keepPitch }); p.clear(); } p.set({ amount: .4 });
    const [y] = run(p, x, x, n, (i) => { const k = Math.floor((i / FS - 1.2) / .016) + 1; if (k > 0 && k <= 10) p.set({ speed: 1 - .15 * (1 - (1 - k / 10) ** 3) }); });
    near(hz(y, 1.5, 2), keepPitch ? 440 : 374, 3);
    near(hz(y, 2, 2.5), keepPitch ? 440 : 374, 4);
    // And nothing jumps: no step larger than those of the tone itself before.
    const step = (a, b) => { let m = 0; for (let i = a * FS + 1; i < b * FS; i++) m = Math.max(m, Math.abs(y[i] - y[i - 1])); return m; };
    assert.ok(step(1.2, 1.7) < step(.6, 1));
  }
});

/* ---- the slider */
const heard = (x, y) => x.map((v, i) => v + y[i]);
test('as loud as the song alone, at any amount and speed', (t) => {
  const n = 7 * FS, l = pink(n, 11), r = pink(n, 12), level = (a, b) => db(energy(a, 3 * FS) + energy(b, 3 * FS)), song = level(l, r);
  for (const [speed, keepPitch] of [[1, false], [.85, false], [.5, true], [1.5, false]]) {
    const off = [.1, .3, .4, .6, .8, 1].map((amount) => { const s = createSpace(FS); s.set({ amount, speed, keepPitch }, 0); const [a, b] = run(s, l, r); return level(heard(l, a), heard(r, b)) - song; });
    t.diagnostic(`${speed}x${keepPitch ? ', pitch kept' : ''}: ${off.map((v) => v.toFixed(2)).join(' ')} dB`);
    for (const v of off) near(v, 0, .4);
  }
});

test('at 0 nothing is added, and back at 0 it is gone with the glide, not seconds later', () => {
  const l = pink(3 * FS, 4), r = pink(3 * FS, 5), s = createSpace(FS);
  const [a] = run(s, l, r, l.length, (i) => { if (i === 128 * 188) s.set({ amount: 1 }); if (i === 128 * 750) s.set({ amount: 0 }); });
  const on = 128 * 188, off = 128 * 750, end = off + .08 * FS;
  assert.ok(a.subarray(0, on).every((v) => v === 0));
  assert.ok(energy(a, on + FS / 2, off) > 10);
  assert.ok(a.subarray(end + 128).every((v) => v === 0));
  assert.equal(s.out, true);
});

test('nothing clicks: in, out, another amount, another speed, a seek', (t) => {
  // A quiet 220 Hz tone. A click is a step: the sound never moves faster than such a tone of its own
  // peak does, and nothing shows above 5 kHz (SpaceProcessorTest glideHasNoClick).
  const slide = (from, to) => (s, k) => { if (k <= 10) s.set({ speed: to + (from - to) * (1 - k / 10) ** 3 }); }; // the slider's 160 ms
  const x = Float32Array.from({ length: 2 * FS }, (_, i) => .05 * Math.sin(2 * Math.PI * 220 * i / FS));
  for (const [what, before, act] of [
    ['in', { amount: 0 }, (s, k) => k > 1 || s.set({ amount: 1 })], ['out', { amount: 1 }, (s, k) => k > 1 || s.set({ amount: 0 })],
    ['in at once', { amount: 0 }, (s, k) => k > 1 || s.set({ amount: .4 }, 0)], ['more', { amount: .2 }, (s, k) => k > 1 || s.set({ amount: .9 })],
    ['slower', { amount: .5 }, slide(1, .85)], ['much slower', { amount: .5 }, slide(1, .5)], ['faster', { amount: .5, speed: .5 }, slide(.5, 1.5)],
    ['slower, pitch kept', { amount: .5, keepPitch: true }, slide(1, .5)], ['pitch kept', { amount: .5, speed: .8 }, (s, k) => k > 1 || s.set({ keepPitch: true })],
    ['cleared', { amount: 1 }, (s, k) => k > 1 || s.clear()],
  ]) {
    const s = createSpace(FS), at = 128 * 375;
    s.set(before, 0);
    const y = heard(x, run(s, x, x, x.length, (i) => { if (i >= at && (i - at) % 768 === 0) act(s, (i - at) / 768 + 1); })[0]), high = pass(y, 5000, 'high');
    let step = 0, peak = 0, top = 0;
    for (let i = at; i < at + FS / 2; i++) { step = Math.max(step, Math.abs(y[i] - y[i - 1])); peak = Math.max(peak, Math.abs(y[i])); top = Math.max(top, Math.abs(high[i])); }
    const quick = ['cleared', 'pitch kept'].includes(what), own = (a) => a * 2 * Math.sin(Math.PI * 220 / FS); // let go over 10 ms
    t.diagnostic(`${what}: ${db((top / .05) ** 2).toFixed(1)} dB above 5 kHz, largest step ${(step / own(peak)).toFixed(2)} of the tone's own`);
    assert.ok(step <= own(peak) * 1.05 * (what === 'faster' ? 3 : 1), `${what}: step ${step} at peak ${peak}`); // what rings goes from 0.50x to 1.50x with it
    assert.ok(db((top / .05) ** 2) < (what === 'faster' || quick ? -45 : -55), `${what}: ${db((top / .05) ** 2).toFixed(1)} dB above 5 kHz`);
  }
});

test('a seek and a new song leave no tail, and the amount is where it is set', () => {
  const l = noise(FS), s = createSpace(FS), at = 128 * 200;
  s.set({ amount: .4 }, 0);
  const x = l.map((v, i) => (i < at ? v : 0)), [a, b] = run(s, x, x, FS, (i) => { if (i === at) { s.clear(); s.set({ amount: .8, speed: .7 }, 0); } });
  assert.ok(energy(a, at - 2000, at) > 1);
  for (const y of [a, b]) assert.ok(y.subarray(at + .011 * FS).every((v) => v === 0));
  assert.equal(s.out, false);
});

test('silence in is silence out, a dying tail makes no slow numbers, and a broken sample does no harm', () => {
  const s = createSpace(FS), z = floats(FS);
  s.set({ amount: .4 }, 0);
  for (const y of run(s, z, z)) assert.ok(y.every((v) => v === 0));
  // One hit, then 20 s of nothing: every number is 0 or a normal one, and in the end it is quiet.
  const p = plate({ amount: 1 }, 44100), n = 20 * 44100, x = floats(n); x[0] = 1;
  for (const y of run(p, x, x)) assert.ok(y.every((v) => v === 0 || Math.abs(v) >= 2 ** -126));
  assert.equal(p.quiet, true);
  // No number at all, and one far too large: neither stays in the plate.
  const q = createSpace(FS), w = noise(FS); w[4800] = NaN; w[4801] = Infinity;
  q.set({ amount: .4 }, 0);
  const [y] = run(q, w, w);
  assert.ok(y.subarray(4802).every(Number.isFinite));
  assert.ok(energy(y, 24000) > 1 && energy(y, 24000) < 1000);
});

test('it costs little', (t) => {
  const a = noise(128, .1, 3), b = noise(128, .1, 4), y = floats(128), z = floats(128), s = createSpace(FS);
  s.set({ amount: .4, speed: .85 }, 0);
  for (let i = 0; i < 4000; i++) s.process(a, b, y, z, 128);
  let best = Infinity;
  for (let k = 0; k < 8; k++) { const at = performance.now(); for (let i = 0; i < 1000; i++) s.process(a, b, y, z, 128); best = Math.min(best, performance.now() - at); }
  t.diagnostic(`${(best * 1e6 / 128000).toFixed(0)} ns a frame, ${(best / 128000 * FS / 10).toFixed(2)} % of this core for one deck`);
  assert.ok(best * 1e6 / 128000 < 1000);
});

/* ---- its place in the chain (space.js) */
function standIn({ worklet = true, fails = false } = {}) {
  const log = [], nodes = [];
  const node = (name) => ({ name, links: new Set(), connect(to) { this.links.add(to); }, disconnect(to) { this.links.delete(to); } });
  globalThis.OfflineAudioContext = class { audioWorklet = { addModule: async () => { log.push('try'); if (fails) throw new Error('no'); } }; };
  globalThis.AudioWorkletNode = class { constructor(ctx, kind, o) { Object.assign(this, node(kind), { port: { said: [], postMessage(m) { this.said.push(m); } }, o }); nodes.push(this); } };
  const ctx = { sampleRate: FS, ...(worklet && { audioWorklet: { addModule: async () => { log.push('load'); if (fails) throw new Error('no'); } } }) };
  return { ctx, log, nodes, from: node('mix'), to: node('bus') };
}
const settle = () => new Promise((r) => setTimeout(r, 5));

test('at 0 the two nodes are joined directly and the context is left alone', async () => {
  const { ctx, log, nodes, from, to } = standIn(), spaces = createSpaces(ctx), place = spaces.make(from, to);
  assert.equal(await spaces.ready, true);
  place.set({ amount: 0, speed: .8, keepPitch: true }); place.clear();
  await settle();
  assert.deepEqual(log, ['try']); // in a context of its own, or the output would stop and start
  assert.deepEqual([...from.links], [to]);
  assert.equal(nodes.length, 0);
  // Above 0 the worklet comes beside the wire, never in it; at 0 and silent it goes.
  place.set({ amount: .4 });
  await settle();
  assert.deepEqual(log, ['try', 'load']);
  assert.deepEqual([...from.links], [to, nodes[0]]);
  assert.deepEqual([...nodes[0].links], [to]);
  assert.deepEqual(nodes[0].port.said.map(({ n, ...m }) => m), [{ amount: .4, speed: .8, keepPitch: true, seconds: .08 }]);
  place.set({ amount: 0 }, 16);
  assert.equal(place.active, true, 'it glides away first');
  place.set({ amount: .3 });
  nodes[0].port.onmessage({ data: 2 }); // "out" at the 0 that no longer holds
  assert.equal(place.active, true);
  place.set({ amount: 0 });
  nodes[0].port.onmessage({ data: 4 });
  assert.equal(place.active, false);
  assert.deepEqual([...from.links], [to]);
});

test('a reverb that stops comes back once by itself; a second time it is over and the slider goes', async (t) => {
  t.mock.method(console, 'warn', () => {});
  let told = 0;
  const { ctx, nodes, from, to } = standIn(), spaces = createSpaces(ctx, () => told++), place = spaces.make(from, to);
  place.set({ amount: .4, speed: .8 });
  await settle();
  nodes[0].onprocessorerror();
  assert.deepEqual([...from.links], [to, nodes[1]], 'the song never left its wire');
  assert.deepEqual([nodes[1].port.said[0].amount, nodes[1].port.said[0].speed, nodes[1].port.said[0].seconds], [.4, .8, .08]);
  assert.deepEqual([told, await spaces.ready], [0, true]);
  nodes[1].onprocessorerror();
  assert.deepEqual([...from.links], [to]);
  assert.deepEqual([nodes.length, place.active, told, await spaces.ready], [2, false, 1, false]);
  // On its way out nobody misses it.
  const q = standIn(), quiet = createSpaces(q.ctx, () => told++).make(q.from, q.to);
  quiet.set({ amount: .4 }); await settle(); quiet.set({ amount: 0 });
  q.nodes[0].onprocessorerror();
  assert.deepEqual([q.nodes.length, quiet.active, told], [1, false, 1]);
});

test('where the worklet cannot be loaded the slider is not offered, and the song plays', async (t) => {
  t.mock.method(console, 'warn', () => {});
  for (const how of [{ worklet: false }, { fails: true }]) {
    const { ctx, nodes, from, to } = standIn(how), spaces = createSpaces(ctx), place = spaces.make(from, to);
    assert.equal(await spaces.ready, false);
    place.set({ amount: .4 });
    await settle();
    assert.deepEqual([...from.links], [to]);
    assert.equal(nodes.length, 0);
  }
});

/* ---- the real worklet */
const electron = [process.env.STILL_ELECTRON, here('../node_modules/electron/dist/electron')].find((f) => f && fs.existsSync(f));
const render = (cases) => new Promise((ok, fail) => {
  const { DISPLAY, WAYLAND_DISPLAY, ELECTRON_RUN_AS_NODE, ...env } = process.env;
  execFile(electron, [here('space-render.cjs'), '--ozone-platform=headless', '--no-sandbox', '--disable-gpu', JSON.stringify(cases)], { timeout: 120000, env: { ...env, ELECTRON_ENABLE_LOGGING: '' } }, (err, stdout) => {
    const line = stdout.split('\n').find((l) => l.startsWith('RESULT '));
    if (!line) return fail(err || new Error('no result'));
    const r = JSON.parse(line.slice(7));
    return r.error ? fail(new Error(r.error)) : ok(r);
  });
});

test('through the real worklet: the same samples, no click, nothing at 0', { skip: !electron && 'no Electron here' }, async (t) => {
  const [zero, inOut, glide, seek, silence, mono, two] = await render([
    { signal: 'noise', secs: 1, steps: [{ at: .3, set: { amount: 0, speed: .8 } }] },
    { signal: 'tone', secs: 4, steps: [{ at: .5, set: { amount: 1 } }, { at: 1.5, set: { amount: 0 } }], from: .45, to: 1.8 },
    { signal: 'tone', secs: 2, steps: [{ at: .2, set: { amount: .4 } }, { at: .8, set: { speed: .85 } }, { at: 1.2, set: { amount: .9, speed: 1.3 } }], from: .7, to: 2 },
    { signal: 'burst', secs: 2, steps: [{ at: .1, set: { amount: .8 }, ms: 0 }, { at: 1, clear: true }], from: 1.012 },
    { signal: 'silence', secs: 1, steps: [{ at: .1, set: { amount: .4 } }] },
    { signal: 'noise', secs: 1, steps: [{ at: .1, set: { amount: .4 } }], mono: true },
    { decks: 2, secs: 20 },
  ]);
  assert.equal(zero.ready, true);
  assert.equal(zero.added, 0); // bit for bit
  assert.deepEqual(zero.active, [false, false]);
  // The worklet gives what plate.js gives, and the wire beside it the song.
  for (const r of [zero, inOut, glide, seek, silence, mono]) near(r.off, 0, 1e-7);
  assert.deepEqual(inOut.active, [false, true, false]); // plugged in, and out again on its own
  assert.ok(inOut.step <= inOut.peak * 2 * Math.sin(Math.PI * 220 / FS) * 1.05, `step ${inOut.step} at peak ${inOut.peak}`);
  assert.ok(db((inOut.high / .05) ** 2) < -55, `${inOut.high} above 5 kHz`);
  assert.equal(seek.peak, 0);
  assert.equal(silence.peak, 0);
  assert.ok(mono.sides > .01, 'mono becomes stereo');
  t.diagnostic(`two decks: ${two.percent.toFixed(2)} % of one core (the same without reverb ${two.dry.toFixed(2)} %)`);
  assert.ok(two.percent < 10);
});
