// A song's own sound settings ("adjust"), shared by the app, the sound chain
// and the home, the same on the phone (android/). A track may carry:
//
//   adjust = { pan, width, feed, swap, gain, eq, at }
//     pan    -1..1, 0 = centre. Balance: the other side is turned down.
//     width  0..2, 1 = as recorded, 0 = mono on both ears, 2 = twice as wide.
//     feed   0..1, 0 = off. Blend ears (crossfeed): each ear also hears a
//            low passed, slightly late copy of the other side, as from
//            speakers in a room. For songs panned hard to one side.
//     swap   left and right swapped.
//     gain   dB, -12..+6, 0 = unchanged.
//     eq     the song's own equalizer, on top of the global one: six gains
//            in dB (-12..+12), one per band of the global equalizer (EQ
//            below, the same as chain.js BANDS). Left out when flat.
//     at     ms timestamp of the last change, set by the device that made it.
//
// Absent fields are the defaults (an adjust from before `feed` existed has
// feed 0, one from before `eq` has a flat eq). Fields a device does not know
// yet are kept as they are and sent along (cleanAdjust keeps them), so a
// newer device's settings survive an older device's change. Reset is all
// defaults with a new `at` (sent like any change). The newest `at` wins
// everywhere.
//
// Processing order: eq, swap, width, feed, balance, gain. Swap and width are
// one 2x2 matrix (adjustMatrix), then the feed, then one gain per side
// (balance), then the trim (gain; it may as well come first, it is one
// number). The eq is the same filter on both sides, so it may sit anywhere
// before the clip guard; it comes first.
//
// THE EQ, exactly (eqBand; eqSamples is the reference): the global
// equalizer's six bands, each a biquad as the Web Audio spec defines
// BiquadFilterNode (a low shelf at 60 Hz, peaking at 150, 400, 1000 and
// 2400 Hz with Q 1.05, a high shelf at 15 kHz; shelves with slope 1), run as
// a direct form II transposed filter in doubles, from silence at a song's
// start. Before them the song is lowered by 60 % of the largest boost
// (headroom = 10^(-0.6 * max(0, gains) / 20)), like the global equalizer's
// Keep boosts clean, so a boost makes a song fuller rather than louder. Flat,
// it is left out: every sample passes untouched.
//
// THE FEED, exactly (adjustFeed; adjustSamples is the reference, sample by sample):
//
//   f  = feed (0..1)
//   r  = f * 10^(-6/20)                   cross level against direct, at low frequencies
//   d  = ((1 + r^2) * (1 + r)^2)^(-1/4)   direct level at low frequencies
//   c  = r * d                            cross level at low frequencies
//   a  = 1 - d                            how much the direct side is lowered (lows only)
//   x  = exp(-2 * pi * 700 / fs)          one pole low pass at 700 Hz, fs = sample rate
//   n  = round(0.00025 * fs)              0.25 ms, in whole samples (11 at 44.1 kHz, 12 at 48 kHz)
//
//   with L, R after swap and width, for every sample i (p starts at 0, and
//   p[i - n] is 0 before the start):
//     eL = c * R[i] - a * L[i]      eR = c * L[i] - a * R[i]
//     pL[i] = (1 - x) * eL + x * pL[i - 1]      pR[i] = (1 - x) * eR + x * pR[i - 1]
//     L'[i] = L[i] + pL[i - n]      R'[i] = R[i] + pR[i - n]
//
// So the other side arrives low passed, attenuated and 0.25 ms late (plus the
// low pass's own 0.23 ms in the lows), and the own side is lowered in the
// lows by the same delayed low pass, which keeps loudness and tone close to
// the original: at feed 1 a song panned hard to one side loses at most 1.3 dB
// in the lows (power of both ears), a centred sound gains at most 1.3 dB
// there, and from 200 Hz to 16 kHz neither moves more than 1.1 dB (measured
// with sines through feedSamples, December 2026). From 2 kHz up the other
// ear gets -17.8 dB or less, so the highs stay stereo.
// Feed 1 is a 6 dB difference between direct and cross in the lows at
// 700 Hz, Chu Moy's level in bs2b; Jan Meier's (9.5 dB) is feed 0.67. bs2b
// lowers the direct side with a shelf of its own and has no delay; here one
// delayed low pass does both, which keeps the dip a delay makes in centred
// sound to 0.6 dB near 1 kHz (a delay only on the cross would dip it 2.6 dB).

export const ADJUST_PLAIN = Object.freeze({ pan: 0, width: 1, feed: 0, swap: false, gain: 0, eq: null });
export const ADJUST_RANGE = Object.freeze({ pan: [-1, 1], width: [0, 2], feed: [0, 1], gain: [-12, 6] });
/** The feed's fixed parts: cut frequency (Hz), delay (s), cross against direct in the lows at feed 1 (dB). */
export const FEED = Object.freeze({ cut: 700, delay: 0.00025, level: 6 });
/**
 * The equalizer's bands (the global one's, chain.js BANDS and RANGE come from
 * here), their Q, the range of a gain in dB, and the share of the largest
 * boost the song is lowered by.
 */
export const EQ = Object.freeze({ bands: Object.freeze([60, 150, 400, 1000, 2400, 15000]), q: 1.05, range: 12, headroom: 0.6 });
const KNOWN = new Set(['pan', 'width', 'feed', 'swap', 'gain', 'eq', 'at']);

const num = (x, [lo, hi], d) => (typeof x === 'number' && Number.isFinite(x) ? Math.min(hi, Math.max(lo, x)) : d);

/** Six gains in dB, clamped, or null when flat or not an eq. */
export function cleanEq(g) {
  if (!Array.isArray(g) || g.length !== EQ.bands.length || !g.every((x) => typeof x === 'number' && Number.isFinite(x))) return null;
  const out = g.map((x) => Math.min(EQ.range, Math.max(-EQ.range, x)) + 0);
  return out.some((x) => x !== 0) ? out : null;
}
export const flatEq = (g) => !g || g.every((x) => x === 0);

/**
 * The known keys, numbers clamped, plus any field this device does not know
 * yet, as it came (a newer device's setting, at most 4 kB of it); null when it
 * is not an adjust at all (no valid `at`).
 */
export function cleanAdjust(a) {
  if (!a || typeof a !== 'object' || Array.isArray(a)) return null;
  const at = a.at;
  if (typeof at !== 'number' || !Number.isFinite(at) || at <= 0) return null;
  const out = {};
  for (const [k, v] of Object.entries(a)) {
    if (KNOWN.has(k) || v === undefined || typeof v === 'function') continue;
    const json = JSON.stringify(v);
    if (json && json.length <= 4096) out[k] = JSON.parse(json);
  }
  const eq = cleanEq(a.eq);
  return Object.assign(out, {
    pan: num(a.pan, ADJUST_RANGE.pan, 0),
    width: num(a.width, ADJUST_RANGE.width, 1),
    feed: num(a.feed, ADJUST_RANGE.feed, 0),
    swap: a.swap === true,
    gain: num(a.gain, ADJUST_RANGE.gain, 0),
    ...(eq ? { eq } : {}),
    at: Math.round(at),
  });
}

/** True when it changes nothing (no adjust, or every value at its default). */
export const plainAdjust = (a) => !a || ((a.pan ?? 0) === 0 && (a.width ?? 1) === 1 && (a.feed ?? 0) === 0 && !a.swap && (a.gain ?? 0) === 0 && flatEq(a.eq));

/**
 * True when it can make the song louder than it is (a peak can rise). The feed
 * counts: a centred bass comes out up to 1.3 dB louder, and peaks of six
 * modern songs rose 0.6 to 1.6 dB at feed 1 (0.2 to 0.8 dB at 0.5). So does an
 * eq boost (the headroom takes back only 60 % of it).
 */
export const boostsAdjust = (a) => !!a && ((a.gain ?? 0) > 0 || (a.width ?? 1) > 1 || (a.feed ?? 0) > 0 || (Array.isArray(a.eq) && a.eq.some((x) => x > 0)));

/** True when `a` should replace `b`: the newest change wins, an older one never overwrites. */
export const newerAdjust = (a, b) => !!a && (!b || !(b.at >= a.at));

/**
 * The gains around the feed:
 *   before it, swap and width as a 2x2 matrix:  L1 = ll * L + rl * R,  R1 = lr * L + rr * R
 *   after it, balance:                          L3 = bl * L2,          R3 = br * R2
 *   and the trim, a linear `gain` on both.
 * With feed 0 the two fold into one matrix (ll * bl, rl * bl, lr * br, rr * br).
 * With the defaults it is exactly 1, 0, 0, 1, 1, 1 and 1 (the song passes untouched).
 */
export function adjustMatrix(a) {
  const pan = a?.pan ?? 0, w = a?.width ?? 1, swap = !!a?.swap, g = a?.gain ?? 0;
  // Width on (x, y), the swapped or plain pair: M = (x + y) / 2, S = (x - y) / 2.
  const same = (1 + w) / 2, other = (1 - w) / 2;
  const bl = pan > 0 ? 1 - pan : 1, br = pan < 0 ? 1 + pan : 1;
  // x is R when swapped, else L.
  return swap
    ? { ll: other, rl: same, lr: same, rr: other, bl, br, gain: 10 ** (g / 20) }
    : { ll: same, rl: other, lr: other, rr: same, bl, br, gain: 10 ** (g / 20) };
}

/** The feed's numbers at sample rate `fs` (see the top): `a`, `c`, the low pass's `x` and the delay `n` in samples. */
export function adjustFeed(a, fs) {
  const f = Math.min(1, Math.max(0, a?.feed ?? 0));
  const r = f * 10 ** (-FEED.level / 20);
  const d = ((1 + r * r) * (1 + r) ** 2) ** -0.25;
  return { a: 1 - d, c: r * d, x: Math.exp(-2 * Math.PI * FEED.cut / fs), n: Math.round(FEED.delay * fs) };
}

/** The feed on two channels, sample by sample (the reference; see the top). Returns new arrays. */
export function feedSamples(L, R, a, fs) {
  const { a: lo, c, x, n } = adjustFeed(a, fs), len = L.length;
  const oL = Float32Array.from(L), oR = Float32Array.from(R);
  if (!c) return [oL, oR];
  const pL = new Float64Array(len), pR = new Float64Array(len);
  let yl = 0, yr = 0;
  for (let i = 0; i < len; i++) {
    yl = (1 - x) * (c * R[i] - lo * L[i]) + x * yl;
    yr = (1 - x) * (c * L[i] - lo * R[i]) + x * yr;
    pL[i] = yl; pR[i] = yr;
  }
  for (let i = n; i < len; i++) { oL[i] = L[i] + pL[i - n]; oR[i] = R[i] + pR[i - n]; }
  return [oL, oR];
}

/** The eq's headroom: the linear gain that lowers the song by 60 % of its largest boost (1 when flat or only cutting). */
export const eqHeadroom = (g) => 10 ** (-EQ.headroom * Math.max(0, ...(g || [0])) / 20);

/**
 * One band's biquad as the Web Audio spec has it, normalised (a0 = 1):
 * { b0, b1, b2, a1, a2 }. Band 0 is a low shelf, the last a high shelf, the
 * rest peaking. A gain of 0 is exactly b = a (it passes the sound as it is).
 */
export function eqBand(i, gain, fs) {
  const f0 = EQ.bands[i], w0 = 2 * Math.PI * f0 / fs, cw = Math.cos(w0), sw = Math.sin(w0), A = 10 ** (gain / 40);
  let b0, b1, b2, a0, a1, a2;
  if (i === 0 || i === EQ.bands.length - 1) {
    const al = sw / 2 * Math.SQRT2, k = 2 * Math.sqrt(A) * al;
    if (i === 0) {
      b0 = A * ((A + 1) - (A - 1) * cw + k); b1 = 2 * A * ((A - 1) - (A + 1) * cw); b2 = A * ((A + 1) - (A - 1) * cw - k);
      a0 = (A + 1) + (A - 1) * cw + k; a1 = -2 * ((A - 1) + (A + 1) * cw); a2 = (A + 1) + (A - 1) * cw - k;
    } else {
      b0 = A * ((A + 1) + (A - 1) * cw + k); b1 = -2 * A * ((A - 1) + (A + 1) * cw); b2 = A * ((A + 1) + (A - 1) * cw - k);
      a0 = (A + 1) - (A - 1) * cw + k; a1 = 2 * ((A - 1) - (A + 1) * cw); a2 = (A + 1) - (A - 1) * cw - k;
    }
  } else {
    const al = sw / (2 * EQ.q);
    b0 = 1 + al * A; b1 = -2 * cw; b2 = 1 - al * A; a0 = 1 + al / A; a1 = -2 * cw; a2 = 1 - al / A;
  }
  return { b0: b0 / a0, b1: b1 / a0, b2: b2 / a0, a1: a1 / a0, a2: a2 / a0 };
}

/**
 * What the six bands do together at `hz`, in dB: the shape the ear hears,
 * without the headroom (which only turns the whole song down). The phone's
 * Eq.response is the same math.
 */
export function eqResponse(g, hz, fs = 48000) {
  const w = 2 * Math.PI * hz / fs, c1 = Math.cos(w), c2 = Math.cos(2 * w);
  let db = 0;
  for (let i = 0; i < EQ.bands.length; i++) {
    const { b0, b1, b2, a1, a2 } = eqBand(i, g?.[i] || 0, fs);
    const num = b0 * b0 + b1 * b1 + b2 * b2 + 2 * (b0 * b1 + b1 * b2) * c1 + 2 * b0 * b2 * c2;
    const den = 1 + a1 * a1 + a2 * a2 + 2 * (a1 + a1 * a2) * c1 + 2 * a2 * c2;
    db += 10 * Math.log10(num / den);
  }
  return db;
}

/**
 * The equalizers' line (app.js eqCard, songsound.js; the phone's EqCurve):
 * a monotone cubic through the six dots (Fritsch and Carlson), flat out to
 * both edges from the end dots, so it passes exactly through every dot and
 * never swings past one or below a flat band. Frequencies from 28 Hz to
 * 22 kHz on a log scale, ±EQ.range top to bottom, as an SVG path in a
 * 1000 x 200 box.
 */
export function eqCurve(g) {
  const lo = Math.log(28), hi = Math.log(22000), at = (hz) => (Math.log(hz) - lo) / (hi - lo);
  const y = (v) => (EQ.range - Math.max(-EQ.range, Math.min(EQ.range, v || 0))) / (2 * EQ.range) * 200;
  const p = [[0, g?.[0]], ...EQ.bands.map((hz, i) => [at(hz), g?.[i]]), [1, g?.[EQ.bands.length - 1]]].map(([x, v]) => [x * 1000, y(v)]);
  const sec = p.slice(1).map((c, i) => (c[1] - p[i][1]) / (c[0] - p[i][0]));
  const m = p.map((_, i) => (i === 0 || i === p.length - 1 || sec[i - 1] * sec[i] <= 0 ? 0 : 2 / (1 / sec[i - 1] + 1 / sec[i])));
  const f = (n) => n.toFixed(1);
  let d = `M${f(p[0][0])} ${f(p[0][1])}`;
  for (let i = 0; i < p.length - 1; i++) {
    const [x0, y0] = p[i], [x1, y1] = p[i + 1], h = (x1 - x0) / 3;
    d += `C${f(x0 + h)} ${f(y0 + m[i] * h)} ${f(x1 - h)} ${f(y1 - m[i + 1] * h)} ${f(x1)} ${f(y1)}`;
  }
  return d;
}


/** The eq on one channel (the reference; see the top). Returns a new array; flat returns a plain copy. */
export function eqSamples(x, g, fs) {
  const out = Float32Array.from(x);
  if (flatEq(g)) return out;
  const h = eqHeadroom(g), bands = g.map((gain, i) => eqBand(i, gain, fs));
  const z = bands.map(() => [0, 0]);
  for (let n = 0; n < out.length; n++) {
    let v = x[n] * h;
    for (let k = 0; k < bands.length; k++) {
      const c = bands[k], s = z[k], y = c.b0 * v + s[0];
      s[0] = c.b1 * v - c.a1 * y + s[1];
      s[1] = c.b2 * v - c.a2 * y;
      v = y;
    }
    out[n] = v;
  }
  return out;
}

/** Plain math on two channels (tests, and the phone's reference): eq, swap, width, feed, balance, gain. Returns [L', R']. */
export function adjustSamples(L, R, a, fs = 44100) {
  const m = adjustMatrix(a), n = L.length;
  if (!flatEq(a?.eq)) { L = eqSamples(L, a.eq, fs); R = eqSamples(R, a.eq, fs); }
  let oL = new Float32Array(n), oR = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    oL[i] = m.ll * L[i] + m.rl * R[i];
    oR[i] = m.lr * L[i] + m.rr * R[i];
  }
  if (a?.feed > 0) [oL, oR] = feedSamples(oL, oR, a, fs);
  const gl = m.bl * m.gain, gr = m.br * m.gain;
  for (let i = 0; i < n; i++) { oL[i] *= gl; oR[i] *= gr; }
  return [oL, oR];
}
