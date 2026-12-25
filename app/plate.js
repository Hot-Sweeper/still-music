// The reverb slider's sound (slowed + reverb), as plain code: no Web Audio in here, so
// the tests run it in node and space-worklet.js runs the same file on the audio thread.
//
// It is the phone's reverb, number for number (android Dsp.kt class Plate and
// SpaceProcessor.kt, which say why each number is what it is; reverb.test.mjs reads
// them from there and compares). A stereo plate, Jot's feedback delay network:
//
//   song -> pre-delay -> 6 allpasses -+-> 16 early echoes (1.5 to 40 ms) ----+
//                                     +-> 16 lines (35 to 106 ms, drifting) -+-> level -> high cut -> low cut
//                                          ^                              |
//                                          +--- Hadamard mix <- damping <-+
//
// The one thing the phone does not need: speed. The phone slows a song down after its
// reverb, so the tail is slowed with it; a browser slows it before, in the media element.
// To sound the same, the plate here lives in the song's own time: every delay, the drift
// and the decay stretch by 1 / speed, and while the pitch follows the speed the damping
// and the cuts move with it. Then it is the phone's plate played slower. With only the
// decay, the pre-delay and the cuts moved, the first 50 ms were 1.3 dB too loud at 0.85x
// and 6 dB at 0.50x; like this they are within 0.2 dB (reverb.test.mjs).
//
// While the speed glides, every delay is looked up on the song's clock (behind), so what
// still rings bends with the song as on the phone. With Keep pitch nothing may bend, so
// there the lines drift to the new speed too slowly to hear.

export const PLATE = {
  /** The lines, ms (each rounded up to a prime number of samples), and how fast each drifts, Hz. */
  line: [34.5, 37.35, 39.9, 43.35, 46.8, 50.1, 54.15, 58.2, 63.15, 67.5, 73.35, 78.45, 85.2, 91.35, 98.85, 106.2],
  lfo: [.11, .17, .23, .29, .31, .37, .41, .47, .53, .59, .61, .67, .71, .79, .83, .89],
  /** Input diffusion: six allpasses a side, ms and gains. */
  apL: [4.77, 3.60, 12.73, 9.31, 17.3, 6.1],
  apR: [4.31, 3.29, 11.87, 8.67, 15.9, 6.9],
  apG: [.75, .75, .625, .625, .6, .6],
  /** Signs: in from the left and right, out to the left and right (each pair orthogonal). */
  inL: [1, 1, 1, -1, 1, 1, 1, -1, 1, 1, 1, -1, -1, -1, -1, 1],
  inR: [1, -1, 1, 1, -1, 1, -1, -1, -1, 1, -1, -1, -1, 1, -1, -1],
  outL: [1, 1, -1, -1, 1, -1, -1, 1, 1, 1, 1, 1, 1, -1, 1, -1],
  outR: [1, -1, 1, -1, 1, 1, 1, 1, -1, 1, 1, -1, -1, -1, 1, 1],
  /** The early taps, 1.5 ms to tapMax in a shuffled order. */
  tapL: [7, 0, 12, 2, 15, 5, 9, 1, 13, 4, 14, 3, 10, 6, 11, 8],
  tapR: [2, 9, 0, 12, 5, 15, 3, 10, 7, 1, 11, 14, 4, 13, 6, 8],
  tapMax: 40, inGain: .25, erGain: .6,
  dampHz: 6500, trim: 1.14, modMs: .5,
  /** The network's impulse energy at decays of 0.2 * 1.25^k s. */
  energy: [
    1.0890, 1.1118, 1.1132, 1.1302, 1.1447, 1.1725, 1.2028, 1.2509, 1.3201, 1.4023, 1.5644, 1.6437,
    1.8310, 2.0619, 2.3219, 2.6345, 3.0290, 3.4515, 3.9814, 4.6063, 5.3476, 6.1680, 7.1238, 8.2157,
  ],
};
/** Level per sample rate, left and right. The phone measures it once (12 ms of work), which here
    would hold up the audio thread: the same measurement, written down (reverb.test.mjs repeats it). */
export const LEVELS = [
  [16000, 1.06248, 1.06178], [22050, 1.07032, 1.09895], [32000, 1.04500, 1.04807], [44100, 1.01766, 1.01946],
  [48000, .99196, 1.00848], [88200, .97812, .98220], [96000, .97646, .97400], [192000, .94570, .95080],
];
/** How far the speed may go here: the lines are as long as the slowest needs. */
const SLOWEST = .5, FASTEST = 1.5;

const N = 16, AP = 6, BLOCK = 32;
/** An offset that keeps every number inside a normal one: no slow denormals in a dying tail. */
const DC = 1e-18;
/** -100 dBFS, in and out: below it the plate is quiet. */
const FLOOR = 1e-5;
/** Per block: the plate's own glides take about 30 ms. */
const GLIDE = .06;
/** With Keep pitch the longest line moves at most a sample in this many: under a cent a round. */
const DRIFT = 2048;
/** And what passes only once (pre-delay, allpasses, early taps) at most one in 64: a quarter tone, inside the wet. */
const SLIDE = 64;
const clamp = (x, lo, hi) => Math.min(hi, Math.max(lo, x));

/** The slider, 0 to 1: a room of 1.8 s up to a 4 s hall, darker and cleaner in the lows as it grows. */
export function roomOf(amount) {
  const a = clamp(amount, 0, 1);
  return { decay: 1.8 + 2.2 * a ** 1.5, pre: .020 + .020 * a, high: 6500 - 1500 * a, low: 150 + 100 * a };
}

const pow2 = (n) => { let p = 1; while (p < n) p *= 2; return p; };
const prime = (n) => {
  for (let p = Math.max(n, 2); ; p++) {
    let d = 2;
    while (d * d <= p && p % d) d++;
    if (d * d > p) return p;
  }
};
const toward = (now, to, most) => (Math.abs(to - now) <= most * 1.001 ? to : now + Math.sign(to - now) * most);
/** From `now` toward `to` in ratio (pitch, time), so a sweep sounds even. */
const glide = (now, to, k) => {
  const r = k >= 1 ? 0 : Math.log(to / now);
  return Math.abs(r) < 1e-4 ? to : now * Math.exp(r * k);
};
/** PLATE.energy at any decay, straight lines between its points in log-log. */
const shape = (t) => {
  const e = PLATE.energy, x = clamp(Math.log(t / .2) / Math.log(1.25), 0, e.length - 1), k = Math.min(x | 0, e.length - 2);
  return Math.exp(Math.log(e[k]) * (1 - x + k) + Math.log(e[k + 1]) * (x - k));
};
const levelAt = (rate) => LEVELS.reduce((a, b) => (Math.abs(Math.log(b[0] / rate)) < Math.abs(Math.log(a[0] / rate)) ? b : a));

/** A wet cut (low or high pass) on both sides, as Web Audio's biquad with Q .5 dB. */
function cut(high) {
  const c = new Float64Array(5), s = new Float64Array(8);
  return {
    tune(rate, hz) {
      const w = Math.PI * Math.min(.999, 2 * hz / rate), cos = Math.cos(w), al = .5 * Math.sin(w) * 10 ** -.025, k = 1 / (1 + al);
      c[1] = (high ? 1 - cos : -1 - cos) * k; c[0] = c[2] = (high ? .5 : -.5) * c[1];
      c[3] = -2 * cos * k; c[4] = (1 - al) * k;
    },
    run(x, o, m) {
      const b0 = c[0], b1 = c[1], b2 = c[2], a1 = c[3], a2 = c[4];
      let x1 = s[o], x2 = s[o + 1], y1 = s[o + 2], y2 = s[o + 3];
      for (let i = 0; i < m; i++) {
        const v = x[i];
        let y = b0 * v + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
        if (y < 1e-30 && y > -1e-30) y = 0;
        x2 = x1; x1 = v; y2 = y1; y1 = y; x[i] = y;
      }
      s[o] = x1; s[o + 1] = x2; s[o + 2] = y1; s[o + 3] = y2;
    },
    clear() { s.fill(0); },
  };
}

/** `m` samples out of a ring, `d` behind the writing place `w` and `step` further behind with each:
    whole samples as they are, anything between with a cubic through its four neighbours. */
function tap(buf, base, mask, w, d, step, out, m) {
  if (step === 0 && d === (d | 0)) { const r = (w - d) | 0; for (let f = 0; f < m; f++) out[f] = buf[base + ((r + f) & mask)]; return; }
  let r = w - (d | 0), t = d - (d | 0), x0 = buf[base + (r & mask)], x1 = buf[base + ((r - 1) & mask)], x2 = buf[base + ((r - 2) & mask)];
  for (let f = 0; f < m; f++) {
    t += step;
    // The neighbours are handed along, and looked up anew where the delay passes a whole sample.
    if (t < 0 || t >= 1) { const n = Math.floor(t) | 0; t -= n; r -= n; const e = r + f; x0 = buf[base + (e & mask)]; x1 = buf[base + ((e - 1) & mask)]; x2 = buf[base + ((e - 2) & mask)]; }
    const xm1 = buf[base + ((r + f + 1) & mask)];
    out[f] = (((.5 * (x2 - xm1) + 1.5 * (x0 - x1)) * t + xm1 - 2.5 * x0 + 2 * x1 - .5 * x2) * t + .5 * (x1 - xm1)) * t + x0;
    x2 = x1; x1 = x0; x0 = xm1;
  }
}

/**
 * The wet signal alone. set({ amount, speed, keepPitch }) may come while it rings (everything
 * glides; at once while it is quiet; keepPitch only right before a clear, see createSpace),
 * process adds nothing of the song itself, clear is silence. `raw` is for tests only: a decay in
 * seconds to run the bare network at (unit gain, no pre-delay, no cuts), as LEVELS were measured.
 */
export function createPlate(rate, raw = 0) {
  const smp = (ms) => Math.round(ms * rate / 1000), long = (n) => pow2(n / SLOWEST + BLOCK + 8);
  const lineLen = PLATE.line.map((ms) => prime(smp(ms))), longest = Math.max(...lineLen);
  const depth = PLATE.modMs * rate / 1000;
  const size = long(longest + depth), mask = size - 1, lines = new Float32Array(N * size);
  // The delays that rest on whole samples: the pre-delay, the allpasses (left, right), the early taps (left, right).
  const PRE = 0, APL = 1, TL = APL + 2 * AP, REST = TL + 2 * N;
  // A line hears the sum of the two sides where their signs agree, else their difference. The taps are
  // sorted so that four in a row have one side and one of the two: they are read four at a time.
  const same = PLATE.inL.map((s, i) => s === PLATE.inR[i]);
  const taps = [[PLATE.tapL, 0, PLATE.outL], [PLATE.tapR, .5, PLATE.outR]].flatMap(([order, half, out]) => [true, false].flatMap((sum) =>
    order.map((o, i) => ({ sum: same[i], ms: 1.5 * (PLATE.tapMax / 1.5) ** ((o + half) / (N - 1 + half)), sign: out[i] * PLATE.inL[i] })).filter((t) => t.sum === sum)));
  const sign = Float64Array.from(taps, (t) => t.sign);
  const len = Float64Array.from([0, ...[...PLATE.apL, ...PLATE.apR].map((ms) => prime(smp(ms))), ...taps.map((t) => smp(t.ms))]);
  // An allpass or an early echo no shorter than a block (only matters below 32 kHz).
  const least = (j) => (j < APL ? 0 : j < TL ? BLOCK + 2 : BLOCK);
  const apSize = long(Math.max(...len.subarray(APL, TL))), apMask = apSize - 1, ap = new Float32Array(2 * AP * apSize);
  const tapMost = Math.max(...len.subarray(TL)), erSize = long(tapMost), erMask = erSize - 1;
  const erS = new Float32Array(erSize), erD = new Float32Array(erSize);
  const preSize = long(roomOf(1).pre * rate), preMask = preSize - 1, preL = new Float32Array(preSize), preR = new Float32Array(preSize);
  const { outL, outR, apG } = PLATE, [, levelL, levelR] = levelAt(rate);
  // Per line: absorption (coefficients, state), its delay now and per sample, its drift as a turning phasor.
  const damp = new Float64Array(N), gb = new Float64Array(N), ga = new Float64Array(N);
  const dNow = new Float64Array(N), dStep = new Float64Array(N);
  const lfoC = Float64Array.from(PLATE.lfo, (_, i) => Math.cos(i * 2.399963)), lfoS = Float64Array.from(PLATE.lfo, (_, i) => Math.sin(i * 2.399963));
  const turnC = new Float64Array(N), turnS = new Float64Array(N);
  // The resting delays: now, at the end of this block, per sample.
  const at = new Float64Array(REST), to = new Float64Array(REST), by = new Float64Array(REST);
  // One block's worth: the diffused sides, a tap, their sum and difference, every line's samples, the two outputs.
  const [bl, br, z, sum, dif, ol, or] = Array.from({ length: 7 }, () => new Float64Array(BLOCK)), v = new Float64Array(N * BLOCK);
  const hc = cut(true), lc = cut(false);
  // The song's clock at the end of each block (in samples at normal speed), as far back as the lines reach.
  const clocks = size / BLOCK, times = new Float64Array(clocks);
  let clock = 0, turn = 0, uneven = 0;

  let room = raw ? { ...roomOf(0), decay: raw / PLATE.trim, pre: 0 } : roomOf(0), speed = 1, keep = false;
  // The clock's speed (the lines), the short delays' (another one only with Keep pitch), and how far the filters moved.
  let pace = 1, near = 1, paceStep = 0, tone = 1;
  let decay = room.decay, high = room.high, low = room.low, gainL = 0, gainR = 0;
  let gliding = true, still = false, blockLeft = 0, pos = 0, lastIn = -Infinity, lastOut = -Infinity;
  const settle = preSize + AP * apSize + size + 64;
  const quiet = () => pos - lastIn > settle && pos - lastOut > settle;

  /** How many samples ago the song's clock stood `n` before now: n / speed, or along its glide. */
  function behind(n, pace) {
    if (!uneven) return n / pace;
    const c = clock - n, back = clocks - 2;
    let j = Math.min(back, (n / pace / BLOCK) | 0);
    while (j > 0 && times[(turn - j) & (clocks - 1)] <= c) j--;
    while (j < back && times[(turn - j - 1) & (clocks - 1)] > c) j++;
    const a = times[(turn - j) & (clocks - 1)], b = times[(turn - j - 1) & (clocks - 1)];
    return BLOCK * (j + (a - c) / (a - b));
  }

  const rest = (j) => Math.max(least(j), Math.round(behind(len[j], near)));

  /** Moves the parameters toward the room (or onto it) and works out the coefficients. */
  function apply(snap) {
    const k = snap ? 1 : GLIDE;
    if (snap) {
      pace = near = speed; uneven = 0; still = true;
      for (let j = 0; j < clocks; j++) times[(turn - j) & (clocks - 1)] = clock - j * BLOCK * pace;
      len[PRE] = Math.round(room.pre * rate);
      for (let j = 0; j < REST; j++) { at[j] = to[j] = rest(j); by[j] = 0; }
    }
    const t = keep ? 1 : pace;
    decay = glide(decay, room.decay, k); high = glide(high, room.high, k); low = glide(low, room.low, k); tone = glide(tone, t, k);
    if (decay === room.decay && high === room.high && low === room.low && tone === t) gliding = false;
    // The decay is the new speed's at once, also while the lines are still on their way to it (Keep pitch).
    // Jot's absorption: a line loses exactly what makes the tail fall 60 dB in its time, twice that at dampHz.
    const tt = decay * PLATE.trim * pace / speed, c = Math.cos(2 * Math.PI * Math.min(PLATE.dampHz * tone, rate * .45) / rate);
    for (let i = 0; i < N; i++) {
      const g = 10 ** (-3 * lineLen[i] / (rate * tt)), p = 1 - g * g * c, q = 1 - g * g;
      ga[i] = q < 1e-12 ? 0 : (p - Math.sqrt(Math.max(0, p * p - q * q))) / q;
      gb[i] = g * (1 - ga[i]);
      const w = 2 * Math.PI * PLATE.lfo[i] * BLOCK * pace / rate;
      turnC[i] = Math.cos(w); turnS[i] = Math.sin(w);
    }
    const e = .5 / shape(tt);
    gainL = raw ? 1 : Math.sqrt(e / levelL); gainR = raw ? 1 : Math.sqrt(e / levelR);
    hc.tune(rate, high * tone); lc.tune(rate, low * tone);
    if (snap) for (let i = 0; i < N; i++) dNow[i] = (lineLen[i] + depth * lfoS[i]) / pace;
  }

  /** Every block: the song's clock, each delay at the block's end, the glides. */
  function control() {
    blockLeft = BLOCK;
    if (pace !== speed) {
      pace = toward(pace, speed, keep ? pace * pace * BLOCK / (DRIFT * longest) : paceStep);
      if (!keep) uneven = clocks;
      if (!keep || pace === speed || turn % 16 === 0) gliding = true;
    } else if (uneven) uneven--;
    near = keep ? toward(near, speed, near * near * BLOCK / (SLIDE * tapMost)) : pace;
    if (near !== speed || uneven) still = false;
    clock += pace * BLOCK;
    times[++turn & (clocks - 1)] = clock;
    if (gliding) apply(false);
    for (let i = 0; i < N; i++) {
      const c = lfoC[i] * turnC[i] - lfoS[i] * turnS[i], s = lfoC[i] * turnS[i] + lfoS[i] * turnC[i], k = 1.5 - .5 * (c * c + s * s);
      lfoC[i] = c * k; lfoS[i] = s * k;
      dStep[i] = (Math.min(size - BLOCK - 4, behind(lineLen[i] + depth * lfoS[i], pace)) - dNow[i]) / BLOCK;
    }
    const p = Math.round(room.pre * rate) - len[PRE];
    if (p) { len[PRE] += clamp(p, -BLOCK / SLIDE, BLOCK / SLIDE); still = false; }
    if (still) return;
    const moving = near !== speed || uneven > 0;
    still = !moving && !p;
    for (let j = 0; j < REST; j++) {
      at[j] = to[j]; to[j] = moving || (p && j === PRE) ? Math.max(least(j), behind(len[j], near)) : rest(j);
      by[j] = (to[j] - at[j]) / BLOCK;
      if (by[j]) still = false;
    }
  }

  // What the loops below touch most, handed over as locals: a tenth faster.
  const hot = { lines, mask, v, ol, or, z, sum, dif, bl, br, ap, apMask, erS, erD, erMask, preL, preR, preMask };
  /** `m` frames (at most a block) from xl and xr at `o`, into ol and or. */
  function block(xl, xr, o, m) {
    const { lines, mask, v, ol, or, z, sum, dif, bl, br, ap, apMask, erS, erD, erMask, preL, preR, preMask } = hot, p0 = pos;
    let loud = false;
    for (let f = 0; f < m; f++) {
      const l = xl[o + f], r = xr[o + f], w = (p0 + f) & preMask;
      if (l > FLOOR || l < -FLOOR || r > FLOOR || r < -FLOOR) loud = true;
      preL[w] = l + DC; preR[w] = r + DC;
    }
    if (loud) lastIn = p0 + m;
    tap(preL, 0, preMask, p0 & preMask, at[PRE], by[PRE], bl, m);
    tap(preR, 0, preMask, p0 & preMask, at[PRE], by[PRE], br, m);

    // Input diffusion: every allpass is longer than a block, so each runs as one loop.
    for (let k = 0; k < 2 * AP; k++) {
      const x = k < AP ? bl : br, base = k * apSize, g = apG[k % AP], w = p0 & apMask;
      tap(ap, base, apMask, w, at[APL + k], by[APL + k], z, m);
      for (let f = 0; f < m; f++) { const u = x[f] + g * z[f]; ap[base + ((w + f) & apMask)] = u; x[f] = z[f] - g * u; }
    }

    // The two sides reach the taps and the lines as their sum or their difference, by sign.
    const e0 = p0 & erMask;
    for (let f = 0; f < m; f++) {
      const a = PLATE.inGain * (bl[f] + br[f]), b = PLATE.inGain * (bl[f] - br[f]), w = (e0 + f) & erMask;
      sum[f] = a; dif[f] = b; erS[w] = a * PLATE.erGain; erD[w] = b * PLATE.erGain; ol[f] = 0; or[f] = 0;
    }
    // Early echoes: each tap as it would come out of its line on the first pass (the same signs).
    for (let k = 0; k < 2 * N; k += 4) {
      const out = k < N ? ol : or, er = k & 8 ? erD : erS, j = TL + k, g0 = sign[k], g1 = sign[k + 1], g2 = sign[k + 2], g3 = sign[k + 3];
      if (still) {
        const a = (e0 - at[j]) | 0, b = (e0 - at[j + 1]) | 0, c = (e0 - at[j + 2]) | 0, d = (e0 - at[j + 3]) | 0;
        for (let f = 0; f < m; f++) out[f] += g0 * er[(a + f) & erMask] + g1 * er[(b + f) & erMask] + g2 * er[(c + f) & erMask] + g3 * er[(d + f) & erMask];
      } else for (let i = 0; i < 4; i++) {
        tap(er, 0, erMask, e0, at[j + i], by[j + i], z, m);
        for (let f = 0; f < m; f++) out[f] += sign[k + i] * z[f];
      }
    }
    if (!still) for (let j = 0; j < REST; j++) at[j] += by[j] * m;

    // The lines at their drifting lengths (cubic, every other one linear), the outputs, the absorption.
    const w0 = p0 & mask;
    for (let i = 0; i < N; i += 2) {
      const h = i + 1, p = i * size, q = h * size, va = i * BLOCK, vb = h * BLOCK;
      const as = dStep[i], bs = dStep[h], al = outL[i], ar = outR[i], cl = outL[h], cr = outR[h], ab = gb[i], aa = ga[i], cb = gb[h], ca = ga[h];
      let ay = damp[i], cy = damp[h], ad = dNow[i], cd = dNow[h], ai = ad | 0, ci = cd | 0, a = ad - ai, c = cd - ci;
      // Whole samples first, the four (or two) neighbours handed along, looked up anew where the delay passes one.
      let r = w0 - ai, u = w0 - ci, x0 = lines[p + (r & mask)], x1 = lines[p + ((r - 1) & mask)], x2 = lines[p + ((r - 2) & mask)], y1 = lines[q + ((u - 1) & mask)];
      for (let f = 0; f < m; f++) {
        a += as; c += bs;
        if (a < 0 || a >= 1) { const w = Math.floor(a) | 0; a -= w; r -= w; const e = r + f; x0 = lines[p + (e & mask)]; x1 = lines[p + ((e - 1) & mask)]; x2 = lines[p + ((e - 2) & mask)]; }
        if (c < 0 || c >= 1) { const w = Math.floor(c) | 0; c -= w; u -= w; y1 = lines[q + ((u + f - 1) & mask)]; }
        const xm1 = lines[p + ((r + f + 1) & mask)], y0 = lines[q + ((u + f) & mask)];
        const s = (((.5 * (x2 - xm1) + 1.5 * (x0 - x1)) * a + xm1 - 2.5 * x0 + 2 * x1 - .5 * x2) * a + .5 * (x1 - xm1)) * a + x0;
        const t = y0 + c * (y1 - y0);
        x2 = x1; x1 = x0; x0 = xm1; y1 = y0;
        ol[f] += al * s + cl * t; or[f] += ar * s + cr * t;
        ay = ab * s + aa * ay; cy = cb * t + ca * cy;
        v[va + f] = ay + cy; v[vb + f] = ay - cy;
      }
      dNow[i] = ad + as * m; dNow[h] = cd + bs * m; damp[i] = ay; damp[h] = cy;
    }

    // Lossless mixing: the fast Walsh-Hadamard transform across the lines, over 4. Its first step
    // (pairs) was taken above, two more here, the last one on the way back into the lines, with the song.
    for (let i = 0; i < N; i++) if (!(i & 6)) {
      const a = i * BLOCK, b = a + 2 * BLOCK, c = b + 2 * BLOCK, d = c + 2 * BLOCK;
      for (let f = 0; f < m; f++) {
        const va = v[a + f], vb = v[b + f], vc = v[c + f], vd = v[d + f], p = va + vb, q = va - vb, r = vc + vd, s = vc - vd;
        v[a + f] = p + r; v[b + f] = q + s; v[c + f] = p - r; v[d + f] = q - s;
      }
    }
    for (let i = 0; i < N / 2; i++) {
      const h = i + N / 2, va = i * BLOCK, vb = h * BLOCK, p = i * size, q = h * size;
      const x = same[i] ? sum : dif, y = same[h] ? sum : dif, gx = PLATE.inL[i], gy = PLATE.inL[h];
      for (let f = 0; f < m; f++) {
        const a = v[va + f], b = v[vb + f], w = (w0 + f) & mask;
        lines[p + w] = .25 * (a + b) + gx * x[f]; lines[q + w] = .25 * (a - b) + gy * y[f];
      }
    }

    let heard = false;
    for (let f = 0; f < m; f++) {
      const l = ol[f] *= gainL, r = or[f] *= gainR;
      if (l > FLOOR || l < -FLOOR || r > FLOOR || r < -FLOOR) heard = true;
    }
    if (heard) lastOut = p0 + m;
    pos = p0 + m;
  }

  apply(true);
  return {
    /** Nothing above -100 dBFS inside and nothing coming: process then costs next to nothing. */
    get quiet() { return quiet(); },
    set(p) {
      if (p.amount != null && !raw) room = roomOf(p.amount);
      if (p.keepPitch != null) keep = !!p.keepPitch;
      const s = clamp(p.speed ?? speed, SLOWEST, FASTEST);
      // A song's speed changes at once (or in the slider's own small steps); 20 ms round off the corner.
      if (s !== speed) { speed = s; paceStep = Math.abs(speed - pace) * BLOCK / (.02 * rate); }
      gliding = true;
      if (quiet()) apply(true);
    },
    process(xl, xr, yl, yr, n) {
      if (quiet()) {
        let i = 0;
        while (i < n && Math.abs(xl[i]) <= FLOOR && Math.abs(xr[i]) <= FLOOR) i++;
        if (i === n) { yl.fill(0, 0, n); yr.fill(0, 0, n); pos += n; if (gliding || pace !== speed) apply(true); return; }
      }
      for (let done = 0; done < n;) {
        if (blockLeft === 0) control();
        const m = Math.min(blockLeft, n - done);
        block(xl, xr, done, m);
        if (!raw) { hc.run(ol, 0, m); lc.run(ol, 0, m); hc.run(or, 4, m); lc.run(or, 4, m); }
        for (let f = 0; f < m; f++) { yl[done + f] = ol[f]; yr[done + f] = or[f]; }
        blockLeft -= m; done += m;
      }
    },
    clear() {
      for (const b of [lines, ap, erS, erD, preL, preR, damp]) b.fill(0);
      hc.clear(); lc.clear();
      lastIn = lastOut = -Infinity;
      apply(true);
    },
  };
}

/* ---- the slider: how much of the plate, and how much of the song */
/** Wet over dry power at `a`: the space 2.2 dB under the song at 100 %, slower at the bottom. */
const ratio = (a) => .6 * a ** 1.6;
/** The song eases down as the space comes in, so together they are as loud as the song alone. */
export const dryGain = (a) => 1 / Math.sqrt(1 + ratio(a));
/** Into the plate: its level for pink noise at this size made up. */
const feedGain = (a) => (a > 0 ? 1 / Math.sqrt(.92 + .044 * a) : 0);
/** Out of the plate, not only into it: turning it down takes the tail down at once. */
export const wetGain = (a) => (a > 0 ? Math.sqrt(ratio(a) / (1 + ratio(a))) : 0);
/** -1 dBFS: below it nothing is touched, above it a soft knee toward full scale. */
const KNEE = .891;
const knee = (x) => {
  const a = Math.abs(x);
  if (a <= KNEE) return x;
  const y = KNEE + (1 - KNEE) * Math.tanh((a - KNEE) / (1 - KNEE));
  return x < 0 ? -y : y;
};

/**
 * The reverb slider of one deck (SpaceProcessor.kt). process gives what the slider adds to the
 * song, y - x, not the whole: the song itself keeps its own straight wire (space.js), so this
 * can come and go, or fail, and the music never notices. At 0 it is silence, sample for sample.
 */
export function createSpace(rate) {
  // A tail is let go over 10 ms, and the next one let in over 10 ms, so ending it is no click (in blocks).
  const plate = createPlate(rate), LET = 16, ease = (x) => .5 - .5 * Math.cos(Math.PI * x);
  let now = 0, aim = 0, step = 0, left = 0, letting = 0, keep = false;
  let feed = 0, back = 0, dry = 1; // the gains at the end of the last block
  const sl = new Float32Array(BLOCK), sr = new Float32Array(BLOCK), wl = new Float32Array(BLOCK), wr = new Float32Array(BLOCK);
  const land = () => { now = aim; left = 0; plate.set({ amount: now }); };
  const anew = () => { plate.set({ keepPitch: keep }); plate.clear(); };
  return {
    /** True at 0 with nothing left to hear: it can be unplugged. */
    get out() { return now === 0 && aim === 0 && back === 0 && !letting; },
    /** `seconds`: how long the amount glides there (0 = at once, for a song just loaded). */
    set({ amount, speed, keepPitch }, seconds = .08) {
      if (speed != null) plate.set({ speed });
      // What rang one way cannot go on the other way: the tail is let go and starts anew.
      if (keepPitch != null && !!keepPitch !== keep) { keep = !!keepPitch; if (plate.quiet) anew(); else letting = 2 * LET; }
      const a = Number.isFinite(amount) ? clamp(amount, 0, 1) : aim;
      if (a === aim && seconds) return;
      aim = a; left = Math.round(seconds * rate);
      if (left) step = (aim - now) / left; else land();
    },
    /** A seek, a new song: what still rings is gone, and the amount is where the slider is. */
    clear() { land(); if (plate.quiet) anew(); else letting = 2 * LET; },
    process(xl, xr, yl, yr, n) {
      if (this.out) { if (!plate.quiet) anew(); yl.fill(0, 0, n); yr.fill(0, 0, n); return; }
      for (let done = 0; done < n;) {
        const m = Math.min(BLOCK, n - done);
        if (left > 0) {
          const k = Math.min(left, m);
          left -= k; now = left ? now + step * k : aim;
          plate.set({ amount: now });
        }
        const f0 = feed, b0 = back, d0 = dry;
        feed = feedGain(now); dry = dryGain(now); back = wetGain(now);
        if (letting && --letting >= LET) back *= ease(letting / LET - 1); else if (letting) feed *= ease(1 - letting / LET);
        const df = (feed - f0) / m, db = (back - b0) / m, dd = (dry - d0) / m;
        for (let i = 0; i < m; i++) {
          // A broken sample (no number) stays out of the plate, or it would ring in there for good.
          const f = f0 + df * (i + 1), l = xl[done + i], r = xr[done + i];
          sl[i] = l - l === 0 ? f * l : 0; sr[i] = r - r === 0 ? f * r : 0;
        }
        plate.process(sl, sr, wl, wr, m);
        for (let i = 0; i < m; i++) {
          const l = xl[done + i], r = xr[done + i], d = d0 + dd * (i + 1), b = b0 + db * (i + 1);
          yl[done + i] = knee(d * l + b * wl[i]) - l; yr[done + i] = knee(d * r + b * wr[i]) - r;
        }
        if (letting === LET) { anew(); back = wetGain(now); feed = 0; }
        done += m;
      }
    },
  };
}
