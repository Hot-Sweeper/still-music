// The sound chain between the songs and the speakers, all in Web Audio:
//
//   deck A -> level (evens out loudness) -> song -> low cut -> mix -+
//   deck B -> level                      -> song -> low cut -> mix -+-> six EQ bands
//        -> headroom -> clip guard -> mono -> fade (soft pause) -> analyser -> out
//
// "song" is the song's own sound settings (adjust.js): a trim gain, then the
// two channels split into four gains (swap and width in one 2x2 matrix), the
// feed (blend ears) while a song has it, one gain per side (balance), merged
// again. Each deck has its own, so in a crossfade each song keeps its
// settings. At the defaults the gains are 1, 0, 0, 1, 1, 1 and the trim 1
// and the feed is out, which passes every sample through exactly.
//
// Two decks so one song can fade into the next. The low cut only works during
// a crossfade (the bass swap); otherwise it sits at 12 Hz, below what music
// holds. A crossfade can also colour the way out (see TRANSITIONS): between
// low cut and mix each deck has a dry gain (1, so it passes every sample
// through exactly) and, wired in only during a transition, a sweeping low
// pass and a send into one shared reverb, whose return joins the mix bus
// before the EQ and the clip guard:
//
//   low cut -> dry --------------------------> mix
//           -> low pass -> wet --------------> mix      (only while fading)
//                      \-> send -> reverb -> high cut -> low cut -> return -> bus
//
// The reverb rings out on its own after the old deck stops, then the whole
// branch is unplugged, so between songs it costs nothing.
//
// Behind each deck's mix sits the listener's own reverb (Speed and reverb, speed.js): space.js puts it between
// mix and bus while its slider is up, so in a blend each song keeps its own and the old one's rings out, and
// joins the two directly at 0. The speed is the media element's own (playbackRate), before all of this.
//
// Stages that are off are left out of the wiring, so with everything
// off the song reaches the speakers untouched (only the analyser listens). With "keep boosts clean"
// off, headroom stays out too and a boost may distort; the clip guard stays in while loudness is evened out.
//
// Nothing here ever turns the music down because it got loud: no limiter, no
// compressor, no gain that moves with the music. Every gain is set once per song
// (or per setting) and stays. Turning a song up is a fixed amount, capped by the
// song's own highest sample (peakDb), so a boost can never push it over full scale.
// The clip guard is a fixed curve, sample by sample (a WaveShaper): straight
// below -0.5 dBFS, rounding off softly above it. It has no attack and no release,
// it only touches the very top samples, and with the caps above it almost never
// has anything to do.

import { adjustMatrix, adjustFeed, boostsAdjust, EQ, eqHeadroom, flatEq } from './adjust.js';

// The bands live in adjust.js, so a song's own eq (adjust.eq) has the same ones.
export const BANDS = EQ.bands;
export const RANGE = EQ.range; // dB, up and down
export const PRESETS = {
  flat: [0, 0, 0, 0, 0, 0],
  bass: [6, 4, 1, 0, 0, 0],
  warm: [3, 2, 1, 0, -1, -3],
  vocal: [-2, -1, 1, 4, 3, 0],
  bright: [-1, 0, 0, 1, 3, 5],
  night: [-4, -2, 0, 2, 1, -3],
  loud: [5, 2, 0, -1, 1, 4],
};
/* Where songs are levelled to: the middle of the library, not a fixed number (December 2026).
   A fixed -14 turned a loud library down 3 dB on average and left about 300 of 1677 songs
   too quiet ("Even out loudness makes the songs quieter"); -18 evened them but 7 dB
   quieter. Levelled to the library's median (app.js levelRef) the typical song stays exactly
   as loud as with Even out loudness off: louder songs come down, quieter ones come up, as far
   as their peak and the volume slider's headroom allow (peakRoom). TARGET is only the start,
   until 20 songs are measured. */
export const TARGET = -14; // dB
/**
 * How loud "Even out loudness" levels songs: quiet, normal (TARGET) or loud,
 * in this file's own measure (on the computer's ffmpeg mono mix loudnessOf
 * reads about 2.3 dB below LUFS, measured on 39 real songs in December 2026,
 * so -14 is about -11.7 LUFS). A loud song is turned down as
 * far as 12 dB. A quiet one is turned up by a fixed amount, at most 12 dB and
 * never past its own highest sample: up to PEAK_MARGIN below full scale
 * (`peakDb`, dBFS, from measureSamples). A song whose peak is not known yet is
 * not turned up at all.
 */
/** Quiet, Normal and Loud: dB from the library's middle (app.js levelRef). */
export const LEVELS = { quiet: -4, normal: 0, loud: 3 };
/** The crest (peak over loudness, dB) assumed for a song whose peak is not measured yet, until
    the library says better (app.js levelRef: its 95th percentile, 16.8 dB in a loud library). */
export const CREST = 17;
/** How far below full scale a boost may bring a song's highest sample, in dB. */
export const PEAK_MARGIN = .5;
/** The room a song has above it, in dB: how far it may be turned up (0 when its peak is not known).
    `head`: the volume slider's attenuation in dB. The slider turns the song down before the chain
    (the media element's volume), so a song played at 44 % has 7 dB more room before full scale. */
export const peakRoom = (peakDb, head = 0) => (peakDb == null || !Number.isFinite(peakDb) ? 0 : Math.max(0, -peakDb - PEAK_MARGIN + Math.max(0, head || 0)));
/** `room.head`: the slider's headroom (peakRoom); `room.crest`: with it, a song whose peak is not
    measured yet is taken to peak that far above its loudness (most of the songs, measured before
    peaks were: without it they were never turned up). The clip guard catches the rare one over. */
export function levelGain(loud, target = TARGET, peakDb = null, { head = 0, crest = null } = {}) {
  if (loud == null) return 0;
  const want = Math.max(-12, Math.min(12, target - loud));
  const pk = peakDb ?? (crest != null ? loud + crest : null);
  return want <= 0 ? want : Math.min(want, peakRoom(pk, head));
}
/**
 * How much a song's own settings (adjust.js) can raise its peaks, in dB, as
 * the chain budgets for it: its volume in full, width above 1 and the feed at
 * 60 % of their worst case (like the EQ's headroom), its own EQ's boost at the
 * 40 % its headroom leaves.
 */
export function songUp(a) {
  if (!a) return 0;
  const w = a.width ?? 1, eq = Array.isArray(a.eq) ? Math.max(0, ...a.eq) : 0;
  return Math.max(0, a.gain ?? 0) + (w > 1 ? .6 * 20 * Math.log10(w) : 0) + .6 * 1.3 * Math.min(1, Math.max(0, a.feed ?? 0)) + .4 * eq;
}
/**
 * The clip guard (see the top): straight up to GUARD_KNEE, then a tanh shoulder
 * that never reaches full scale. The knee sits at the boost cap (PEAK_MARGIN
 * below full scale), so a song turned up passes it untouched.
 */
export const GUARD_KNEE = 10 ** (-PEAK_MARGIN / 20);
export const GUARD_RANGE = 4; // inputs up to 4 (+12 dBFS) are shaped, louder ones sit on the curve's end
export function guardSample(x) {
  const a = Math.abs(x), k = GUARD_KNEE;
  if (a <= k) return x;
  return Math.sign(x) * (k + (1 - k) * Math.tanh((a - k) / (1 - k)));
}
/** The guard's WaveShaper curve over -GUARD_RANGE..GUARD_RANGE (the node is fed the sound divided by GUARD_RANGE). */
export function guardCurve(n = 16385) {
  const c = new Float32Array(n);
  for (let i = 0; i < n; i++) c[i] = guardSample((i / (n - 1) * 2 - 1) * GUARD_RANGE);
  return c;
}

const kind = (i) => (i === 0 ? 'lowshelf' : i === BANDS.length - 1 ? 'highshelf' : 'peaking');
function band(ctx, i, gain) {
  const f = ctx.createBiquadFilter();
  f.type = kind(i);
  f.frequency.value = BANDS[i];
  f.Q.value = EQ.q;
  f.gain.value = gain;
  return f;
}
const db = (x) => 10 ** (x / 20);
/** A boost needs room above it: lower everything by part of the largest boost. */
const headroom = (gains) => -Math.max(0, ...gains) * .6;

/**
 * How loud a song is, in dB: the mean power of its 400 ms blocks after a
 * low-cut (bass weighs less to the ear), ignoring silence and quiet
 * passages the way loudness meters gate them.
 */
export function loudnessOf(ch, rate) {
  const n = Math.floor(rate * .4);
  const a = Math.exp(-2 * Math.PI * 100 / rate);
  let prevX = 0, prevY = 0;
  const blocks = [];
  for (let s = 0; s + n <= ch.length; s += n) {
    let sum = 0;
    for (let i = s; i < s + n; i++) {
      const y = a * (prevY + ch[i] - prevX);
      prevX = ch[i]; prevY = y;
      sum += y * y;
    }
    blocks.push(sum / n);
  }
  const loud = (bs) => 10 * Math.log10(bs.reduce((x, y) => x + y, 0) / Math.max(1, bs.length) || 1e-12);
  const gated = blocks.filter((p) => 10 * Math.log10(p || 1e-12) > -70);
  if (!gated.length) return null;
  const rel = loud(gated) - 10;
  const kept = gated.filter((p) => 10 * Math.log10(p) > rel);
  return Math.round(loud(kept.length ? kept : gated) * 10) / 10;
}

/** Raised when edgesOf changes, so songs measured the old way are measured again. */
export const EDGES_V = 3;
/** The envelopes in `edges` are in steps of this many seconds. */
export const EDGE_STEP = .25;
/**
 * Where a song's sound starts and stops, in seconds, from 10 ms blocks:
 * `in` and `end` skip silence; `rise` is how long the start takes to reach
 * the body of the song (near 0 when it opens on a hit); `out` is where the
 * ending drops below the body for good (the outro or fade-out begins);
 * `last` is the end of the last loud moment (within 12 dB of the song's
 * loudness), so `end - last` is how long a final hit rings or a fade trails.
 * `head` (the first 8 s from `in`) and `tail` (the last 12 s up to `end`) are
 * the level every 0.25 s in dB against the song's loudness, so the next
 * crossfade can be planned for both songs' real shapes (blend.js).
 */
export function edgesOf(ch, rate, loud) {
  if (!(rate >= 100) || !Number.isFinite(rate) || !ch.length) return null;
  const hz = 100, duration = ch.length / rate;
  const pw = new Float64Array(Math.ceil(duration * hz));
  const sum = new Float64Array(pw.length + 1);
  const dB = p => 10 * Math.log10(Math.max(1e-12, p));
  const ref = loud ?? -20, full = ref - 8, body = ref - 5;
  // Quiet notes and decays can be far below the gated programme level.
  // Stop above the dither floor, then require sustained sound, not a pop.
  const floor = 10 ** (Math.max(-74, Math.min(-64, ref - 45)) / 10);
  let a = -1, b = -1, previous = -Infinity;
  for (let k = 0; k < pw.length; k++) {
    // At 22,050 Hz a frame alternates between 220 and 221 samples.
    // Rounding one fixed frame size would shift the outro by seconds.
    const lo = Math.round(k * rate / hz), hi = Math.min(ch.length, Math.round((k + 1) * rate / hz));
    let energy = 0, magnitude = 0;
    for (let i = lo; i < hi; i++) {
      energy += ch[i] * ch[i];
      magnitude += Math.abs(ch[i]);
    }
    pw[k] = energy / Math.max(1, hi - lo);
    sum[k + 1] = sum[k] + pw[k];
    // A click can straddle two frames. Reject frames where the energy
    // is concentrated in less than about half a millisecond of samples.
    if (pw[k] <= floor || magnitude * magnitude < energy * (hi - lo) * .05) continue;
    // Allow one quiet frame between two active ones (e.g. low strings).
    if (k - previous <= 2) {
      if (a < 0) a = previous;
      b = k;
    }
    previous = k;
  }
  if (a < 0) return null;
  // A short lead protects the first attack from the incoming gain ramp.
  a = Math.max(0, a - 1);
  const sec = i => Math.min(duration, i / hz);
  const mean = (lo, hi) => dB((sum[hi] - sum[lo]) / (hi - lo));
  // One second around each block, so a single drum gap is no ending.
  // Trim padding before averaging so it cannot change the measured rise.
  const avg = i => mean(Math.max(a, i - 50), Math.min(b + 1, i + 50));
  let out = b;
  while (out > a && avg(out) < body) out--;
  let rise = a;
  while (rise < b && avg(rise) < full) rise++;
  let last = b;
  while (last > a && dB(pw[last]) < ref - 12) last--;
  // Keep the quarter-second format shared with Android and older players.
  const stride = EDGE_STEP * hz, steps = Math.floor((b + 1 - a) / stride);
  const env = (from, count) => Array.from({ length: count }, (_, k) => {
    const lo = from + stride * k;
    return Math.max(-60, Math.round((mean(lo, lo + stride) - ref) * 2) / 2);
  });
  return {
    v: EDGES_V, in: sec(a), rise: sec(rise - a), out: sec(out), end: sec(b + 1), last: sec(last + 1),
    head: env(a, Math.min(32, steps)), tail: env(b + 1 - stride * Math.min(48, steps), Math.min(48, steps)),
  };
}

/**
 * How a song moves, from its onsets (where low or high sound suddenly grows,
 * ~23 ms frames): `bpm` from the autocorrelation of those onsets (weighted
 * toward 120, a beat's usual place, and helped by the bar above it), `beat`
 * one beat's time so every beat is `beat + k * 60 / bpm`, `pulse` how clear
 * the beat is (0 to 1), `punch` how hard and often the hits come, `bright`
 * how much of the sound is high. Energy is worked out from these against the
 * whole library (see sound.js), not here.
 */
/** Raised when feelOf changes, so songs measured the old way are measured again. */
export const FEEL_V = 2;
export function feelOf(ch, rate, edges) {
  const hop = Math.max(32, Math.round(rate / 86)), fps = rate / hop;
  const frames = Math.floor(ch.length / hop);
  if (frames < fps * 8) return null;
  const aL = Math.exp(-2 * Math.PI * 150 / rate);
  const eL = new Float32Array(frames), eH = new Float32Array(frames);
  let lp = 0, prev = 0, sumH = 0, sumF = 0;
  for (let f = 0; f < frames; f++) {
    let sl = 0, sh = 0, sf = 0;
    for (let i = f * hop, end = i + hop; i < end; i++) {
      const x = ch[i];
      lp = (1 - aL) * x + aL * lp;
      const h = x - prev; prev = x;
      sl += lp * lp; sh += h * h; sf += x * x;
    }
    eL[f] = Math.log1p(1e4 * sl / hop); eH[f] = Math.log1p(1e4 * sh / hop);
    sumH += sh; sumF += sf;
  }
  // Onsets: where a band suddenly grows, kept only where it rises above its
  // own half second (so a loud part is no onset by itself), blurred a little
  // so a beat between two frames still lines up with itself.
  const W = Math.round(fps * .25);
  const onsets = (rise) => {
    const raw = new Float32Array(frames), top = new Float32Array(frames), out = new Float32Array(frames);
    for (let f = 1; f < frames; f++) raw[f] = rise(f);
    let run = 0;
    for (let f = 0; f < Math.min(frames, W); f++) run += raw[f];
    for (let f = 0; f < frames; f++) {
      if (f + W < frames) run += raw[f + W];
      if (f - W - 1 >= 0) run -= raw[f - W - 1];
      const n = Math.min(frames, f + W + 1) - Math.max(0, f - W);
      top[f] = Math.max(0, raw[f] - run / n);
    }
    for (let f = 1; f < frames - 1; f++) out[f] = .25 * top[f - 1] + .5 * top[f] + .25 * top[f + 1];
    return out;
  };
  const env = onsets((f) => Math.max(0, eL[f] - eL[f - 1]) + Math.max(0, eH[f] - eH[f - 1]));
  // The kick sits on the beat; the bright hits of funk and trap often sit between.
  const kick = onsets((f) => Math.max(0, eL[f] - eL[f - 1]));
  const onBeat = env.map((x, f) => kick[f] + .35 * x);
  // The body of the song: past its start, before its ending.
  let a = Math.round(((edges?.in ?? 0) + 2) * fps), b = Math.round((edges?.out ?? frames / fps) * fps);
  if (b - a < fps * 8) { a = 0; b = frames; }
  b = Math.min(b, frames);
  const minL = Math.floor(fps * 60 / 200), maxL = Math.ceil(fps * 60 / 55);
  const ac = new Float32Array(2 * maxL + 2);
  for (let L = 0; L < ac.length; L++) {
    let s = 0;
    for (let i = a; i + L < b; i++) s += env[i] * env[i + L];
    ac[L] = s / Math.max(1, b - a - L);
  }
  if (!(ac[0] > 0)) return { v: FEEL_V, bpm: null, beat: null, pulse: 0, punch: 0, bright: sumF ? sumH / sumF : 0 };
  let best = minL, bestS = -Infinity;
  for (let L = minL; L <= maxL; L++) {
    const bpm = 60 * fps / L;
    const w = Math.exp(-.5 * (Math.log2(bpm / 120) / .9) ** 2);
    const s = (ac[L] + .5 * ac[2 * L]) * w;
    if (s > bestS) { bestS = s; best = L; }
  }
  const y0 = ac[best - 1], y1 = ac[best], y2 = ac[best + 1];
  const den = y0 - 2 * y1 + y2;
  const P = best + (Math.abs(den) > 1e-12 ? Math.max(-.5, Math.min(.5, (y0 - y2) / (2 * den))) : 0);
  // Where the beats fall: the period (near P) and phase whose comb catches the
  // most onsets over the whole body, so a tiny tempo error does not drift.
  const comb = (per, p) => { let s = 0; for (let x = a + p; x < b; x += per) s += onBeat[Math.round(x)] || 0; return s; };
  let phi = 0, per = P, combS = -1;
  const search = (lo, hi, step, pStep, around) => {
    for (let q = lo; q <= hi; q += step) {
      const p0 = around == null ? 0 : around - 1, p1 = around == null ? q : around + 1;
      for (let p = p0; p < p1; p += pStep) {
        const s = comb(q, ((p % q) + q) % q);
        if (s > combS) { combS = s; per = q; phi = ((p % q) + q) % q; }
      }
    }
  };
  search(P - 1, P + 1, .02, .5);
  // Then finer around the best, as a long song shows the smallest tempo error.
  search(per - .03, per + .03, .002, .1, phi);
  const period = per / fps, t0 = (a + phi + .5) / fps, start = edges?.in ?? 0;
  const beat = start + ((((t0 - start) % period) + period) % period);
  let mean = 0;
  for (let i = a; i < b; i++) mean += env[i];
  mean /= Math.max(1, b - a);
  const r3 = (x) => Math.round(x * 1000) / 1000;
  return { v: FEEL_V, bpm: r3(60 / period), beat: r3(beat), pulse: r3(Math.min(1, ac[best] / ac[0])), punch: r3(mean), bright: r3(sumF ? sumH / sumF : 0) };
}

/**
 * A song's highest sample in dBFS over all its channels, rounded up to 0.1 dB
 * (so a boost capped by it never lands above it); null for silence.
 */
export function peakOf(...chs) {
  let m = 0;
  for (const ch of chs) for (let i = 0; i < ch.length; i++) { const a = Math.abs(ch[i]); if (a > m) m = a; }
  return m > 0 ? Math.ceil(20 * Math.log10(m) * 10) / 10 : null;
}
/**
 * Loudness, edges, feel and peak of decoded samples (run in measure-worker.js).
 * `peakDb` is the song's peak when it was found on the full file (the computer's
 * ffmpeg reads it at the file's own rate and channels); otherwise it comes from `ch`.
 */
export function measureSamples(ch, rate, peakDb) {
  const loud = loudnessOf(ch, rate), edges = edgesOf(ch, rate, loud);
  return { loud, edges, feel: feelOf(ch, rate, edges), peakDb: peakDb !== undefined ? peakDb : peakOf(ch) };
}
/* Measuring takes 20 to 60 ms of number crunching a song, so it runs in a
   worker: the page only decodes (the browser does that off the main thread)
   and hands the samples over, and never misses a frame for it. */
const MW = { worker: null, n: 0, wait: new Map() };
function measureWorker() {
  if (MW.worker) return MW.worker;
  MW.worker = new Worker(new URL('./measure-worker.js', import.meta.url), { type: 'module' });
  MW.worker.onmessage = ({ data }) => {
    const w = MW.wait.get(data.id);
    MW.wait.delete(data.id);
    if (data.error) w?.fail(new Error(data.error)); else w?.ok(data.m);
  };
  return MW.worker;
}
/** Decodes a song small (22 kHz) just to measure it: its loudness, edges and feel. */
export async function measure(file) {
  measure.ctx ||= new OfflineAudioContext(1, 1, 22050);
  const buf = await measure.ctx.decodeAudioData(await file.arrayBuffer());
  const ch = new Float32Array(buf.length);
  buf.copyFromChannel(ch, 0);
  // The peak over every channel (decoded at 22 kHz, close to the file's own).
  const peakDb = peakOf(...Array.from({ length: buf.numberOfChannels }, (_, i) => buf.getChannelData(i)));
  if (typeof Worker === 'undefined') return measureSamples(ch, buf.sampleRate, peakDb);
  const id = ++MW.n;
  return new Promise((ok, fail) => {
    MW.wait.set(id, { ok, fail });
    measureWorker().postMessage({ id, ch, rate: buf.sampleRate, peakDb }, [ch.buffer]);
  });
}

/** Auto's sound settings for a song in a browser (autoadjust.js): decoded small, both channels, analysed in the worker. */
export async function autoMeasure(file) {
  autoMeasure.ctx ||= new OfflineAudioContext(2, 1, 22050);
  const buf = await autoMeasure.ctx.decodeAudioData(await file.arrayBuffer());
  const L = new Float32Array(buf.length), R = new Float32Array(buf.length);
  buf.copyFromChannel(L, 0);
  buf.copyFromChannel(R, buf.numberOfChannels > 1 ? 1 : 0);
  const id = ++MW.n;
  return new Promise((ok, fail) => {
    MW.wait.set(id, { ok, fail });
    measureWorker().postMessage({ id, ch: L, R, rate: buf.sampleRate }, [L.buffer, R.buffer]);
  });
}

/* Soft pause: the music sinks away over FADE_OUT and comes back over FADE_IN.
   Both move in decibels (how loudness is heard) and change most at the start,
   so the press is heard at once: play starts at -18 dB, already audible, and
   is near full within a quarter second; pause drops 9 dB in its first 50 ms
   and then trails away. The old curves eased in like a breath, changed almost
   nothing for the first 100 ms and took 0.47 s to reach -10 dB on play, which
   felt like the button lagging (December 2026). */
const FADE_OUT = .5, FADE_IN = .5;
const IN_FROM = -18, OUT_TO = -45;
const toDb = (g) => (g > 1e-4 ? 20 * Math.log10(g) : -80);
const curveN = (n, f) => Float32Array.from({ length: n }, (_, i) => f(i / (n - 1)));
/** Rising from `from` (a gain): starts no lower than -18 dB and lands softly on full. */
const riseCurve = (from) => { const a = Math.max(IN_FROM, toDb(from)); return curveN(96, (x) => 10 ** ((a * (1 - x) ** 2.5) / 20)); };
/** Falling from `from` to silence: most of the drop at the start, then a soft tail. */
const fallCurve = (from) => { const a = toDb(from); return curveN(96, (x) => (x === 1 ? 0 : 10 ** ((a + (OUT_TO - a) * (1 - (1 - x) ** 2)) / 20))); };

/** Equal-power curves, so a crossfade keeps the same loudness throughout.
    `hold` keeps the first part at full (an ending that plays out its last hits). */
const curve = (up, hold = 0) => Float32Array.from({ length: 96 }, (_, i) => {
  const x = Math.max(0, (i / 95 - hold) / (1 - hold));
  return up ? Math.sin(x * Math.PI / 2) : Math.cos(x * Math.PI / 2);
});
/** The low cut on each deck: open (out of the way) or cutting the bass under 220 Hz. */
const CUT_OPEN = 12, CUT_BASS = 220, FILTER_BASS = 270, TRADE = .09;
// Web Audio takes pass-filter Q in dB. A Butterworth response avoids
// sweeping a resonant bump across the bass as the incoming kick opens.
const FLAT_Q = -10 * Math.log10(2);
const ease = x => x * x * (3 - 2 * x);

/*
 * Transition styles, chosen in Settings. "smooth" is the plain blend (equal
 * power curves and the bass swap). The others keep its timing and curves and
 * add to them:
 *  - filter: the outgoing song closes through a low pass (from 20 kHz down to
 *    `lpEnd`, a gentle resonance `lpQ` growing with it, swept in equal steps
 *    of pitch rather than of Hz) while the incoming song rises through a high
 *    pass (from `hpFrom` down to fully open), so the two never fight in the
 *    lows and mids.
 *  - reverb: the outgoing song is sent into a soft plate (`decay` seconds to
 *    fade by 60 dB, highs dying sooner, high cut `highCut` and a 180 Hz low
 *    cut on the return) at a send that rises to `verb` dB as it fades, so it
 *    dissolves into space while the new one comes in dry.
 *  - both: the filter and the reverb, the reverb fed after the low pass.
 * `amount` scales them from subtle (the default) to strong.
 */
export const TRANSITIONS = ['smooth', 'filter', 'reverb', 'both'];
export const AMOUNTS = ['subtle', 'medium', 'strong'];
export const FX = {
  subtle: { lpEnd: 650, lpQ: 1.0, hpFrom: 300, verb: -1, decay: 1.6, highCut: 4500 },
  medium: { lpEnd: 450, lpQ: 1.5, hpFrom: 350, verb: 2, decay: 2.0, highCut: 5500 },
  strong: { lpEnd: 320, lpQ: 2.2, hpFrom: 400, verb: 5, decay: 2.5, highCut: 6500 },
};
/** Shorter blends than this stay plain: an effect needs time to be heard as a move. */
const FX_MIN = 1.5;
const LP_OPEN = 20000, VERB_LOW = 180, VERB_PRE = .012;

/**
 * A soft plate as an impulse response: two channels of different noise (so
 * it is wide), a 6 ms onset after a 12 ms pre-delay, an exponential decay to
 * -60 dB at `decay` seconds, and a low pass that closes from 9 kHz to 1.5 kHz
 * as it rings, because highs die sooner in a real room. Each channel carries
 * unit energy, so the send's gain is the reverb's level. The noise is seeded:
 * every render of a transition is the same.
 */
export function plateResponse(ctx, decay) {
  const rate = ctx.sampleRate, pre = Math.round(rate * VERB_PRE), n = pre + Math.ceil(rate * decay * 1.1);
  const buf = ctx.createBuffer(2, n, rate);
  for (let c = 0; c < 2; c++) {
    const d = buf.getChannelData(c);
    let seed = c ? 0x9e3779b9 : 0x2545f491, lp = 0, e = 0;
    for (let i = pre; i < n; i++) {
      const t = (i - pre) / rate;
      seed ^= seed << 13; seed ^= seed >>> 17; seed ^= seed << 5;
      const w = (seed >>> 0) / 2147483648 - 1;
      const a = Math.exp(-2 * Math.PI * (1500 + 7500 * Math.exp(-t / (decay * .25))) / rate);
      lp = (1 - a) * w + a * lp;
      d[i] = lp * Math.exp(-6.91 * t / decay) * Math.min(1, t / .006);
      e += d[i] * d[i];
    }
    const k = 1 / Math.sqrt(e || 1);
    for (let i = pre; i < n; i++) d[i] *= k;
  }
  return buf;
}
/** `n` points from `a` to `b` in equal steps of pitch (a musical sweep), `shape` > 1 lingers at `a`. */
const sweep = (a, b, n = 128, shape = 1, from = 0) => Float32Array.from({ length: n }, (_, i) => {
  const x = Math.max(0, (i / (n - 1) - from) / (1 - from));
  return a * (b / a) ** ease(x ** shape);
});

/**
 * A song's own sound settings as Web Audio nodes (adjust.js): a trim gain,
 * the two channels split into four gains (swap and width, a 2x2 matrix) and
 * summed per side, the feed, one gain per side (balance), merged again.
 * `input` takes the song, `output` gives it on. At the defaults the gains are
 * 1, 0, 0, 1, 1, 1 and the trim 1 and the feed is not wired in, which passes
 * every sample through exactly. The trim takes two channels, so a mono file
 * reaches both sides of the matrix (speakers up-mix: L = R = mono).
 *
 * The feed, per side: c * other - a * own, low passed (one pole at 700 Hz, an
 * IIR filter with adjust.js's exact numbers), delayed 0.25 ms in whole
 * samples, added to the side before its balance gain. It is wired in while a
 * song has feed and taken out again once a glide back to 0 has settled.
 */
export function songStage(ctx) {
  const trim = ctx.createGain();
  trim.channelCount = 2; trim.channelCountMode = 'explicit'; trim.channelInterpretation = 'speakers';
  const split = ctx.createChannelSplitter(2), merge = ctx.createChannelMerger(2);
  const g = () => ctx.createGain();
  const [ll, rl, lr, rr, sumL, sumR, bl, br] = [0, 1, 2, 3, 4, 5, 6, 7].map(g);
  // The song's own eq (adjust.js, THE EQ): its headroom and six bands between the trim and the
  // splitter, wired in only while the song has one, so a flat song passes untouched.
  const eqPre = g(), eqBands = BANDS.map((_, i) => band(ctx, i, 0));
  eqPre.connect(eqBands[0]);
  for (let i = 0; i < eqBands.length - 1; i++) eqBands[i].connect(eqBands[i + 1]);
  let eqd = false, uneq = 0;
  const eqWire = (on) => {
    clearTimeout(uneq);
    if (on === eqd) return;
    eqd = on;
    trim.disconnect();
    if (on) { trim.connect(eqPre); eqBands.at(-1).connect(split); } else { eqBands.at(-1).disconnect(); trim.connect(split); }
  };
  trim.connect(split);
  split.connect(ll, 0); split.connect(lr, 0); split.connect(rl, 1); split.connect(rr, 1);
  ll.connect(sumL); rl.connect(sumL); lr.connect(sumR); rr.connect(sumR);
  sumL.connect(bl); sumR.connect(br);
  bl.connect(merge, 0, 0); br.connect(merge, 0, 1);
  rl.gain.value = 0; lr.gain.value = 0;
  // The feed: into the left ear c * R - a * L, into the right c * L - a * R.
  const { x, n } = adjustFeed({ feed: 1 }, ctx.sampleRate);
  const [aL, cL, aR, cR] = [0, 1, 2, 3].map(g); // aL: -a from L into the left ear; cL: c from R into the left ear
  for (const k of [aL, cL, aR, cR]) k.gain.value = 0;
  const lpL = ctx.createIIRFilter([1 - x], [1, -x]), lpR = ctx.createIIRFilter([1 - x], [1, -x]);
  const dlL = ctx.createDelay(.01), dlR = ctx.createDelay(.01);
  dlL.delayTime.value = dlR.delayTime.value = n / ctx.sampleRate;
  aL.connect(lpL); cL.connect(lpL); aR.connect(lpR); cR.connect(lpR);
  lpL.connect(dlL); lpR.connect(dlR);
  dlL.connect(bl); dlR.connect(br);
  let fed = false, unfeed = 0;
  const feedWire = (on) => {
    clearTimeout(unfeed);
    if (on === fed) return;
    fed = on;
    for (const [from, to] of [[sumL, aL], [sumR, cL], [sumR, aR], [sumL, cR]]) if (on) from.connect(to); else from.disconnect(to);
  };
  return {
    input: trim, output: merge,
    /** True while the feed is wired in (tests). */
    get fed() { return fed; },
    /** True while the song's own eq is wired in (tests). */
    get eqd() { return eqd; },
    /**
     * Glides there over about `t` seconds, or lands at once when `t` is 0. A
     * glide always starts from wherever the last one has got to, so a slider
     * moved 60 times a second makes one smooth line, never a step. (A linear
     * ramp after cancelAndHoldAtTime started from the last event instead,
     * which jumped most of the way in one sample, measured December 2026.)
     */
    set(a, t = .05) {
      const m = adjustMatrix(a), f = adjustFeed(a, ctx.sampleRate), now = ctx.currentTime;
      const eq = a?.eq, flat = flatEq(eq);
      if (f.c) feedWire(true);
      if (!flat) eqWire(true);
      const eqGains = eqBands.map((b, i) => [b, flat ? 0 : eq[i]]);
      for (const [node, v] of [[ll, m.ll], [rl, m.rl], [lr, m.lr], [rr, m.rr], [bl, m.bl], [br, m.br], [trim, m.gain], [aL, -f.a], [aR, -f.a], [cL, f.c], [cR, f.c], [eqPre, flat ? 1 : eqHeadroom(eq)], ...eqGains]) {
        const p = node.gain;
        if (!t) { p.cancelScheduledValues(now); p.setValueAtTime(v, now); } else p.setTargetAtTime(v, now, t / 3);
      }
      // Out of the wiring once the glide to 0 has settled (t / 3 is its time constant: 15 of them is far below a bit).
      if (!f.c && fed) { if (!t) feedWire(false); else unfeed = setTimeout(() => feedWire(false), t * 5000 + 50); }
      if (flat && eqd) { if (!t) eqWire(false); else uneq = setTimeout(() => eqWire(false), t * 5000 + 50); }
    },
  };
}

/** What keeps a warm output from being silence (chain.warm): -180 dBFS. */
export const KEEP = 1e-9;
/** How long the sound takes to sink and to come back around what would click in playing music (dip), ms. */
const SINK = 40, RISE = 80;

/**
 * `env.spaces(ctx)` makes the places for the listener's reverb (space.js createSpaces); without it there is none.
 * `env.spaceSoon()` says that it may be asked for, so it gets ready with the chain, before any music (makeRoom).
 * The rest of `env` is for tests only: `context` a context to build in (an
 * OfflineAudioContext), `source(el)` the node a deck's sound comes from, and
 * `later(fn, ms)` / `cancel(id)` in place of the page's timers, `built(nodes)`
 * a look at the nodes once they are made.
 */
export function createChain(decks, opts, env = {}) {
  const st = { eq: false, gains: PRESETS.flat.slice(), level: false, target: TARGET, mono: false, soft: true, guard: true, ...opts };
  const dbs = [null, null]; // each deck's song loudness
  const pks = [null, null]; // each deck's song peak (dBFS), the cap on turning it up
  const adj = [null, null]; // each deck's song sound settings (adjust.js)
  let boosted = false; // a song setting can raise peaks, so the clip guard stays in
  const spaces = [null, null]; // each deck's own reverb and the speed it plays at ({ amount, speed, keepPitch })
  let wet = false, dryTimer = 0; // a reverb can raise peaks too
  let places = null, room = null, roomy = false; // the reverb getting ready (makeRoom)
  let dips = 0, sunk = null, dipped = false; // dip(): how many are under way, when it is quiet, and whether the gain is still ours
  let ctx = null, nodes = null, fadeTimer = 0, pausing = false, cur = 0, xf = null;
  // Still Connect's handover (docs/connect-handoff.md): its own gain after the Play/Pause fade, so a
  // Play ramp never lifts a muted start. `held` while a muted start waits for its timed fade in.
  let held = false;
  // warm(): the inaudible constant that keeps the output open while a handover may soon start here.
  let keep = null;
  const later = env.later || ((fn, ms) => setTimeout(fn, ms)), cancel = env.cancel || clearTimeout;
  const verbs = new Set(); // reverbs still ringing, each unplugged when it is done
  const irs = new Map(); // plate impulse responses by decay
  let spareVerb = null; // a fresh reverb made ahead, so a transition never waits for one
  const deck = () => decks[cur];

  function build() {
    ctx = env.context || new AudioContext({ latencyHint: 'playback' });
    // The clip guard: a fixed curve, sample by sample (see the top). Fed a quarter
    // of the sound, so overs up to +12 dBFS still land on the curve.
    const guardIn = ctx.createGain();
    guardIn.gain.value = 1 / GUARD_RANGE;
    const guard = ctx.createWaveShaper();
    guard.curve = guardCurve();
    guard.oversample = 'none';
    guardIn.connect(guard);
    const mono = ctx.createGain();
    mono.channelCount = 1; mono.channelCountMode = 'explicit'; mono.channelInterpretation = 'speakers';
    const an = ctx.createAnalyser();
    an.fftSize = 2048; an.smoothingTimeConstant = .5; an.minDecibels = -90; an.maxDecibels = -20;
    places = env.spaces?.(ctx);
    nodes = {
      decks: decks.map((el) => {
        const cut = ctx.createBiquadFilter();
        cut.type = 'highpass'; cut.frequency.value = CUT_OPEN; cut.Q.value = FLAT_Q;
        return { src: env.source ? env.source(el) : ctx.createMediaElementSource(el), level: ctx.createGain(), song: songStage(ctx), cut, dry: ctx.createGain(), mix: ctx.createGain(), fx: null };
      }),
      bus: ctx.createGain(),
      bands: st.gains.map((g, i) => band(ctx, i, g)),
      pre: ctx.createGain(),
      guardIn, guard, mono,
      fade: ctx.createGain(),
      hand: ctx.createGain(),
      an,
    };
    for (const d of nodes.decks) {
      d.src.connect(d.level); d.level.connect(d.song.input); d.song.output.connect(d.cut); d.cut.connect(d.dry); d.dry.connect(d.mix);
      if (places) d.space = places.make(d.mix, nodes.bus); else d.mix.connect(nodes.bus);
    }
    for (let i = 0; i < nodes.bands.length - 1; i++) nodes.bands[i].connect(nodes.bands[i + 1]);
    nodes.fade.connect(nodes.hand);
    nodes.hand.connect(an);
    nodes.hand.gain.value = held ? 0 : 1;
    an.connect(ctx.destination);
    applyLevel(0);
    applyGains(0);
    applyAdjust(0, 0); applyAdjust(1, 0);
    boosted = adj.some(boostsAdjust);
    if (env.spaceSoon?.()) makeRoom();
    freshSpace(cur);
    wire();
    env.built?.(nodes);
  }

  // A song set louder or wider than recorded can peak higher, so it gets the clip guard too;
  // so does a quiet song turned up to the level of the rest, and a song with reverb.
  const guarded = () => st.level || wet || (st.guard && (st.eq || boosted));
  function wire() {
    const n = nodes;
    for (const x of [n.bus, n.bands.at(-1), n.pre, n.guard, n.mono]) x.disconnect();
    const path = [n.bus];
    if (st.eq) path.push(n.bands[0], n.pre);
    if (guarded()) path.push(n.guardIn);
    if (st.mono) path.push(n.mono);
    path.push(n.fade);
    for (let i = 0; i < path.length - 1; i++) {
      // The bands are chained among themselves, the guard's input feeds its curve; the last one feeds on.
      const from = path[i] === n.bands[0] ? n.bands.at(-1) : path[i] === n.guardIn ? n.guard : path[i];
      from.connect(path[i + 1]);
    }
  }

  const smooth = (param, value, t = .06) => (ctx ? param.setTargetAtTime(value, ctx.currentTime, t) : null);

  /**
   * A deck's level in dB, fixed for its song: Even out loudness, then, with Keep
   * boosts clean on and the song's peak known, pulled back so the song's own
   * boosts (songUp) and the global EQ's (the 40 % its headroom leaves) together
   * never take its peak past peakRoom. While the peak is not known, Even out
   * loudness does not turn it up and a boost set by hand stays as asked (the
   * clip guard is its safety), as on the phone (Sound.kt Leveling).
   */
  const levelOf = (i) => {
    let g = st.level ? levelGain(dbs[i], st.target, pks[i], { head: st.head, crest: st.crest }) : 0;
    if (st.guard && pks[i] != null) {
      const up = songUp(adj[i]) + (st.eq ? .4 * Math.max(0, ...st.gains) : 0);
      const room = peakRoom(pks[i], st.head);
      if (up > 0 && g + up > room) g = Math.min(g, room - up);
    }
    return g;
  };
  function applyLevel(t = .25, only) {
    if (!nodes) return;
    nodes.decks.forEach((d, i) => { if (only == null || only === i) smooth(d.level.gain, st.level ? db(levelOf(i)) : 1, t); });
  }
  function applyGains(t = .03) {
    if (!nodes) return;
    nodes.bands.forEach((f, i) => smooth(f.gain, st.gains[i], t));
    smooth(nodes.pre.gain, st.guard ? db(headroom(st.gains)) : 1, t);
    applyLevel(t);
  }

  /** Sets a deck's matrix and trim: ramped over 50 ms (no clicks), or at once (`t` 0) for a song just loaded. */
  function applyAdjust(i, t = .05) { if (nodes) nodes.decks[i].song.set(adj[i], t); }

  /**
   * For what would click in the middle of a song: the sound sinks, `fn` runs (what it returns is waited for), and
   * `rest` ms later it comes back. `drain` ms: so long the quiet lasts before `fn`. Where nothing sounds, `fn` just
   * runs. Two at once share one dip. On the handover's gain, so a handover or a Play in the meantime simply takes
   * over. Resolves with what `fn` gave.
   */
  function dip(fn, { rest = 0, drain = 0 } = {}) {
    if (!nodes || deck().paused || pausing || held || ctx.state !== 'running') return Promise.resolve(fn());
    const g = nodes.hand.gain;
    if (!dips++) {
      dipped = true;
      g.cancelScheduledValues(ctx.currentTime);
      g.setValueAtTime(g.value, ctx.currentTime);
      g.linearRampToValueAtTime(0, ctx.currentTime + SINK / 1000);
      sunk = new Promise((go) => later(go, SINK + 10 + drain));
    }
    const up = () => {
      if (--dips || !dipped) return;
      dipped = false;
      g.setValueAtTime(0, ctx.currentTime + .03);
      g.linearRampToValueAtTime(1, ctx.currentTime + .03 + RISE / 1000);
    };
    return sunk.then(fn).finally(() => { if (rest) later(up, rest); else up(); });
  }
  /**
   * Chromium stops and starts the output when a context gets its first worklet (space.js prepare). So the reverb
   * gets ready while nothing plays; first asked for in the middle of a song, it does so in a dip of the sound, once.
   */
  function makeRoom() {
    // What the output still has in store plays out first.
    if (!room && places?.prepare) room = dip(() => places.prepare(), { drain: Math.min(.25, ctx.outputLatency || ctx.baseLatency || 0) * 1000 }).then(() => { roomy = true; });
    return room;
  }
  /** Deck `i`'s place hears what is set for it (`spaces`), once there is room for a reverb. */
  function tellSpace(i, ms) {
    const say = () => nodes.decks[i].space.set(spaces[i], ms);
    if (!places.prepare || roomy || !(spaces[i].amount > 0)) say(); else makeRoom().then(say);
  }

  /** The clip guard is in while a deck has reverb, and out again once the last one has glided to 0. */
  function wetWire(ms) {
    cancel(dryTimer);
    const on = spaces.some((s) => s?.amount > 0);
    if (on === wet) return;
    // Rewired only when that changes something: the sound is playing.
    const go = () => { const was = guarded(); wet = on; if (guarded() !== was) wire(); };
    if (on) go(); else dryTimer = later(go, ms + 100);
  }
  /** Deck `i` begins something new: whatever rang there before is gone, and its reverb is simply where it is set. */
  function freshSpace(i) {
    const d = nodes.decks[i];
    if (!d.space) return;
    d.space.clear();
    if (spaces[i]) tellSpace(i, 0);
    wetWire(0);
  }
  /** Deck `i` was left: its reverb goes with it instead of ringing into what comes. */
  function dropSpace(i, ms) {
    if (!nodes.decks[i].space || !spaces[i]) return;
    spaces[i] = { ...spaces[i], amount: 0 };
    wetWire(ms);
    tellSpace(i, ms);
  }
  /** How much of a blend's own reverb a song gets that has the listener's already. */
  const sparse = (i) => (nodes.decks[i].space ? 1 - (spaces[i]?.amount || 0) : 1);

  /**
   * Ends a crossfade now: the old deck stops, the new one plays at full.
   * `quick` is an interruption (pause, skip, another handover): a reverb
   * still ringing then fades over `tail` seconds instead of ringing out.
   */
  function endCross(quick, tail = .08) {
    if (quick) dropVerbs(tail);
    if (!xf) return;
    cancel(xf.timer);
    const { from } = xf;
    xf = null;
    if (quick) dropSpace(from, tail * 1000);
    const now = ctx.currentTime, gf = nodes.decks[from].mix.gain, gt = nodes.decks[cur].mix.gain;
    gt.cancelScheduledValues(now); gt.setValueAtTime(gt.value, now); gt.linearRampToValueAtTime(1, now + (quick ? .04 : .01));
    gf.cancelScheduledValues(now); gf.setValueAtTime(gf.value, now); gf.linearRampToValueAtTime(0, now + (quick ? .04 : .01));
    // Unless a new handover has made that deck the incoming one meanwhile.
    later(() => { if (from === cur) return; decks[from].pause(); openCut(from); dryDeck(from); }, quick ? 60 : 20);
    openCut(cur, .05);
  }

  /* ---- transition effects (see TRANSITIONS) */
  function deckFx(d) {
    if (d.fx) return d.fx;
    const lp = ctx.createBiquadFilter();
    lp.type = 'lowpass'; lp.frequency.value = LP_OPEN; lp.Q.value = FLAT_Q;
    const wet = ctx.createGain(), send = ctx.createGain();
    wet.gain.value = 0; send.gain.value = 0;
    return (d.fx = { lp, wet, send, links: [], echo: false });
  }
  const link = (f, a, b) => { a.connect(b); f.links.push([a, b]); };
  /** Back to low cut, dry at exactly 1, mix: the deck's effects unplugged (run once it is silent). */
  function dryDeck(i) {
    const d = nodes.decks[i], f = d.fx, now = ctx.currentTime;
    d.dry.gain.cancelScheduledValues(now); d.dry.gain.setValueAtTime(1, now);
    if (!f) return;
    f.echo = false;
    if (!f.links.length) return;
    for (const [a, b] of f.links.splice(0)) { try { a.disconnect(b); } catch {} }
    for (const p of [f.lp.frequency, f.lp.Q, f.wet.gain, f.send.gain]) p.cancelScheduledValues(now);
    f.lp.frequency.setValueAtTime(LP_OPEN, now); f.lp.Q.setValueAtTime(FLAT_Q, now);
    f.wet.gain.setValueAtTime(0, now); f.send.gain.setValueAtTime(0, now);
  }
  function plate(decay) {
    if (!irs.has(decay)) irs.set(decay, plateResponse(ctx, decay));
    return irs.get(decay);
  }
  /** A fresh reverb (convolver, high cut, low cut, return), not yet plugged in. */
  function makeVerb(p) {
    const conv = ctx.createConvolver();
    conv.normalize = false;
    conv.buffer = plate(p.decay);
    const hc = ctx.createBiquadFilter(), lc = ctx.createBiquadFilter(), ret = ctx.createGain();
    hc.type = 'lowpass'; hc.frequency.value = p.highCut; hc.Q.value = .5;
    lc.type = 'highpass'; lc.frequency.value = VERB_LOW; lc.Q.value = .5;
    conv.connect(hc); hc.connect(lc); lc.connect(ret);
    return { conv, ret, decay: p.decay, highCut: p.highCut, timer: 0 };
  }
  /**
   * Every transition gets its own reverb, plugged into the bus for its fade
   * and tail and dropped after. One that was unplugged mid-tail would keep
   * that tail inside and play it the next time, so none is ever reused.
   */
  function takeVerb(p) {
    let v = spareVerb;
    spareVerb = null;
    if (!v || v.decay !== p.decay || v.highCut !== p.highCut) v = makeVerb(p);
    v.ret.connect(nodes.bus);
    verbs.add(v);
    return v;
  }
  function unplug(v) {
    cancel(v.timer);
    verbs.delete(v);
    try { v.ret.disconnect(); } catch {}
  }
  /** Lets a reverb ring out for `after` seconds plus its tail, then unplugs it: nothing left to compute. */
  function restVerb(v, after) {
    cancel(v.timer);
    v.timer = later(() => unplug(v), (after + VERB_PRE + v.decay * 1.1 + .25) * 1000);
  }
  /** Fades every ringing reverb out over `t` seconds, then unplugs it. */
  function dropVerbs(t = .08) {
    if (!verbs.size) return;
    const now = ctx.currentTime;
    for (const v of verbs) {
      const g = v.ret.gain;
      g.cancelScheduledValues(now); g.setValueAtTime(g.value, now); g.linearRampToValueAtTime(0, now + t);
      cancel(v.timer);
      v.timer = later(() => unplug(v), t * 1000 + 40);
    }
  }
  /**
   * The effects of one transition, on top of the plain blend scheduled in
   * cross(): the outgoing deck `from` closes through its low pass and sends
   * into a reverb. The bass moves on the decks’ own low cuts. Times as
   * in cross(): the fade starts at `t0` and lasts `dur`; `hold` is the share
   * it stays at full.
   */
  function transitionFx(from, { style, amount, t0, dur, hold }) {
    const p = FX[amount] || FX.subtle;
    const filt = style === 'filter' || style === 'both', rev = style === 'reverb' || style === 'both';
    const d = nodes.decks[from], f = deckFx(d), now = ctx.currentTime;
    // The sweeps start a little before the fade leaves its hold.
    const lead = Math.max(0, hold - .1);
    if (filt) {
      // In through the open low pass (20 kHz: no audible change) over 30 ms, then it closes.
      link(f, d.cut, f.lp); link(f, f.lp, f.wet); link(f, f.wet, d.mix);
      const w = f.wet.gain, g = d.dry.gain;
      w.cancelScheduledValues(now); w.setValueAtTime(0, now); w.setValueAtTime(0, t0); w.linearRampToValueAtTime(1, t0 + .03);
      g.cancelScheduledValues(now); g.setValueAtTime(1, now); g.setValueAtTime(1, t0); g.linearRampToValueAtTime(0, t0 + .03);
      f.lp.frequency.cancelScheduledValues(now); f.lp.Q.cancelScheduledValues(now);
      f.lp.frequency.setValueAtTime(LP_OPEN, now); f.lp.Q.setValueAtTime(FLAT_Q, now);
      f.lp.frequency.setValueCurveAtTime(sweep(LP_OPEN, p.lpEnd, 128, 1.15, lead), t0 + .03, dur - .03);
      f.lp.Q.setValueCurveAtTime(curveN(64, x => FLAT_Q + (p.lpQ - FLAT_Q) * ease(Math.max(0, (x - lead) / (1 - lead)))), t0 + .03, dur - .03);
    }
    if (rev) {
      const v = takeVerb(p);
      link(f, filt ? f.lp : d.cut, f.send); link(f, f.send, v.conv);
      // Pre-fader: the send rises as the song fades, so at the end only its space is left.
      const peak = db(p.verb) * sparse(from), s = f.send.gain;
      s.cancelScheduledValues(now); s.setValueAtTime(0, now);
      s.setValueCurveAtTime(curveN(64, (x) => peak * Math.sin(Math.max(0, (x - lead) / (1 - lead)) * Math.PI / 2)), t0, dur);
      s.linearRampToValueAtTime(0, t0 + dur + .08);
      restVerb(v, t0 - now + dur + .1);
    }
  }
  function openCut(i, t = 0) {
    const f = nodes.decks[i].cut.frequency, now = ctx.currentTime;
    f.cancelScheduledValues(now);
    if (t) f.setTargetAtTime(CUT_OPEN, now, t); else f.setValueAtTime(CUT_OPEN, now);
  }

  return {
    get ready() { return !!ctx; },
    /** True while a soft pause fades out: the buttons already show paused. */
    get pausing() { return pausing; },
    /** True while one song fades into the next. */
    get crossing() { return !!xf; },
    get analyser() { return nodes?.an || null; },
    /** How many reverbs are plugged in (ringing or about to): 0 between transitions. */
    get ringing() { return verbs.size; },
    /** Makes the next transition's reverb ahead of time (the impulse response takes a few ms). */
    prepare({ style, amount } = {}) {
      if (!ctx || (style !== 'reverb' && style !== 'both')) return;
      const p = FX[amount] || FX.subtle;
      if (!spareVerb || spareVerb.decay !== p.decay || spareVerb.highCut !== p.highCut) spareVerb = makeVerb(p);
    },
    get context() { return ctx; },
    /** The deck that plays the current song, and the one free for the next. */
    get deck() { return deck(); },
    get spare() { return decks[1 - cur]; },
    /** Builds the chain on the first play (it needs a click to start). */
    start() {
      try {
        if (!ctx) build();
        if (ctx.state !== 'running' && !env.context) ctx.resume();
      } catch (err) { console.warn('sound chain', err); }
    },
    /** `glide` is how slowly a change of the song's level lands (0 = at once). */
    set(key, value, glide = .25) {
      if (key === 'trackDb') { dbs[cur] = value; return applyLevel(glide, cur); }
      if (key === 'trackPeak') { pks[cur] = value; return applyLevel(glide, cur); }
      st[key] = value;
      if (!nodes) return;
      if (key === 'gains' || key === 'guard') applyGains();
      if (key === 'level' || key === 'target' || key === 'eq' || key === 'head' || key === 'crest') applyLevel(glide);
      if (key !== 'gains') wire();
    },
    levelDb: () => levelOf(cur),
    /**
     * A song's own sound settings (adjust.js) on the deck `el` plays it from.
     * `glide` 0 sets them at once (a song just loaded there); otherwise they
     * ramp over `glide` seconds, so a slider dragged while it plays never clicks.
     */
    adjust(el, a, glide = .05) {
      const i = decks.indexOf(el);
      if (i < 0) return;
      adj[i] = a || null;
      applyAdjust(i, glide);
      applyLevel(glide, i);
      const b = adj.some(boostsAdjust);
      if (b !== boosted) { boosted = b; if (nodes) wire(); }
    },
    /**
     * The listener's reverb on the deck `el` plays from: `v` is { amount (0 to 1), speed, keepPitch }, as the
     * plate rings with the speed (space.js). It glides there over `ms`. On the deck still waiting it only
     * waits too, so the song that played there last rings out as it was; it comes in with its song.
     */
    space(el, v, ms = 80) {
      const i = decks.indexOf(el);
      if (i < 0) return;
      const waits = i !== cur && xf?.from !== i;
      spaces[i] = v;
      if (!nodes?.decks[i].space || waits) return;
      wetWire(ms);
      tellSpace(i, ms);
    },
    /** The reverb may be asked for soon: it gets ready now if nothing plays (makeRoom). */
    makeRoom() { if (nodes && (deck().paused || room)) makeRoom(); },
    /** Runs `fn` in a short dip of the sound if something sounds, else at once (see above). */
    dip,
    /** A seek: what rang before it is gone. */
    clearSpace() { nodes?.decks[cur].space?.clear(); },
    adjustOf: (el) => adj[decks.indexOf(el)] || null,
    /**
     * Hands over to the spare deck, already loaded and cued: it fades in
     * over `inDur` while the playing deck fades out over `outDur` and stops.
     * `hold` (0 to 1) keeps the old song at full for that share of its fade.
     * `swap` (seconds in) is the bass swap, as DJs do it: the new song comes
     * in without its bass. Both cuts finish moving by the beat, so the
     * new kick gets its full attack.
     * `style` and `amount` add a transition's effects (see TRANSITIONS); a
     * blend shorter than 1.5 s stays plain. `curves` ({ out, in }, from
     * blend.js) replace the equal power curves; both then span `outDur`. `cut`
     * is a skip: the old song's reverb goes with it instead of ringing out.
     */
    cross({ inDur, outDur, trackDb, trackPeak = null, hold = 0, swap = null, style = 'smooth', amount = 'subtle', curves = null, cut = false }) {
      this.start();
      // Interrupting a blend cuts its reverb short; one ringing out after its blend may finish.
      if (xf) endCross(true);
      cancel(fadeTimer);
      pausing = false;
      const from = cur;
      cur = 1 - cur;
      dbs[cur] = trackDb;
      pks[cur] = trackPeak;
      applyLevel(0, cur);
      if (cut) dropSpace(from, 80);
      freshSpace(cur);
      const now = ctx.currentTime, t0 = now + .02;
      const gf = nodes.decks[from].mix.gain, gt = nodes.decks[cur].mix.gain;
      gf.cancelScheduledValues(now); gf.setValueAtTime(1, now); gf.setValueCurveAtTime(curves?.out || curve(false, hold), t0, Math.max(.02, outDur));
      gt.cancelScheduledValues(now); gt.setValueAtTime(0, now); gt.setValueCurveAtTime(curves?.in || curve(true), t0, Math.max(.02, curves ? outDur : inDur));
      const g = nodes.fade.gain;
      g.cancelScheduledValues(now); g.setValueAtTime(1, now);
      const cf = nodes.decks[from].cut.frequency, ct = nodes.decks[cur].cut.frequency;
      cf.cancelScheduledValues(now); ct.cancelScheduledValues(now);
      const effects = style !== 'smooth' && TRANSITIONS.includes(style) && outDur >= FX_MIN;
      const filter = effects && (style === 'filter' || style === 'both');
      const swaps = swap != null && swap > .2 && swap < outDur;
      const startHz = filter ? (FX[amount] || FX.subtle).hpFrom : swaps ? CUT_BASS : CUT_OPEN;
      ct.setValueAtTime(startHz, now);
      cf.setValueAtTime(CUT_OPEN, now);
      // One high pass per deck. Stacking the style and swap filters used
      // to rotate the incoming bass twice and swallow its first attack.
      if (swaps) {
        const before = swap - TRADE, held = filter ? FILTER_BASS : CUT_BASS;
        if (filter) ct.setValueCurveAtTime(sweep(startHz, held, 64), t0, before - .001);
        ct.setValueCurveAtTime(sweep(held, CUT_OPEN, 64), t0 + before, TRADE);
        cf.setValueCurveAtTime(sweep(CUT_OPEN, CUT_BASS, 64), t0 + before, TRADE);
      } else if (filter) ct.setValueCurveAtTime(sweep(startHz, CUT_OPEN), t0, outDur * .85);
      // Whatever an interrupted transition left on these decks goes first
      // (an echo already sending the old song's last hit carries on).
      if (!nodes.decks[from].fx?.echo) dryDeck(from);
      dryDeck(cur);
      if (effects) transitionFx(from, { style, amount, t0, dur: outDur, hold });
      xf = { from, timer: later(() => endCross(false), (outDur + .1) * 1000) };
      return deck().play();
    },
    /**
     * An echo out for a song that ends on a hit: the playing song is sent
     * into a fresh reverb, rising from now to `peak` seconds (its last loud
     * moment), held there and closed at `stop` (where its curve reaches 0),
     * so the last hit rings on into space after the song is gone. The
     * handover itself (cross) follows separately and leaves the send be.
     */
    echo({ amount = 'subtle', peak, stop }) {
      if (!ctx || xf || pausing || deck().paused) return;
      const p = FX[amount] || FX.subtle, d = nodes.decks[cur], f = deckFx(d), now = ctx.currentTime;
      dryDeck(cur);
      const v = takeVerb(p);
      link(f, d.cut, f.send); link(f, f.send, v.conv);
      f.echo = true;
      // 4 dB under a fade's send: here the song is still at full while it is sent.
      const s = f.send.gain, top = db(p.verb - 4) * sparse(cur), rise = Math.max(.05, peak);
      s.cancelScheduledValues(now); s.setValueAtTime(0, now);
      s.setValueCurveAtTime(curveN(32, (x) => top * Math.sin(x * Math.PI / 2)), now, rise);
      s.setValueAtTime(top, now + Math.max(rise, stop));
      s.linearRampToValueAtTime(0, now + Math.max(rise, stop) + .08);
      restVerb(v, Math.max(rise, stop) + .1);
    },
    /** A seek: an echo waiting for its handover is called off (a blend under way keeps its own). */
    calm() {
      if (!ctx || xf) return;
      dropVerbs(.08);
      dryDeck(cur);
    },
    /**
     * Play and pause with a short fade when soft pause is on. `hold`: starts muted for a
     * timed handover (handIn brings it in); any other play brings the handover gain back up.
     */
    play({ hold = false } = {}) {
      cancel(fadeTimer);
      pausing = false;
      held = hold || (held && !deck().paused);
      this.start();
      const audio = deck(), was = audio.paused;
      const p = audio.play();
      dipped = false;
      if (nodes) {
        const h = nodes.hand.gain;
        h.cancelScheduledValues(ctx.currentTime);
        h.setValueAtTime(held ? 0 : 1, ctx.currentTime);
      }
      // Muted, the start needs no ramp: the handover's own curve is the fade in.
      if (nodes && hold) { const g = nodes.fade.gain; g.cancelScheduledValues(ctx.currentTime); g.setValueAtTime(1, ctx.currentTime); }
      else if (nodes && st.soft) {
        const g = nodes.fade.gain;
        const from = was ? 0 : g.value;
        g.cancelScheduledValues(ctx.currentTime);
        if (from >= .999) g.setValueAtTime(1, ctx.currentTime);
        // From where a pause left it (pressed again mid-fade), or from -18 dB.
        else g.setValueCurveAtTime(riseCurve(from), ctx.currentTime, FADE_IN * Math.min(1, -Math.max(IN_FROM, toDb(from)) / -IN_FROM));
      } else if (nodes) nodes.fade.gain.value = 1;
      return p;
    },
    /** fade: seconds, to fade out over whatever soft pause says (the music moving to another device). */
    pause({ fade } = {}) {
      cancel(fadeTimer);
      pausing = false;
      const soft = fade != null ? fade > 0 : st.soft;
      // A reverb still ringing sinks with the pause, or it would sound on while paused.
      endCross(true, soft ? (fade ?? FADE_OUT) : .08);
      if (nodes?.decks[cur].fx?.echo) dryDeck(cur);
      if (nodes && !soft) for (const d of nodes.decks) d.space?.clear();
      const audio = deck();
      if (!nodes || !soft || audio.paused || ctx.state !== 'running') return audio.pause();
      const g = nodes.fade.gain;
      const from = g.value, dur = Math.max(.05, (fade ?? FADE_OUT) * Math.min(1, (toDb(from) - OUT_TO) / -OUT_TO));
      g.cancelScheduledValues(ctx.currentTime);
      g.setValueCurveAtTime(fallCurve(from), ctx.currentTime, dur);
      pausing = true;
      // The fade stays down once paused: the element still hands over a few buffered samples after pause(),
      // and lifting the gain back to full right then let them through as a click (December 2026).
      // play(), reset() and cross() bring it up again.
      fadeTimer = later(() => { pausing = false; audio.pause(); g.cancelScheduledValues(ctx.currentTime); g.setValueAtTime(0, ctx.currentTime); }, dur * 1000 + 30);
    },
    /**
     * The handover curve (docs/connect-handoff.md): `dir` 'in' or 'out', starting at context
     * time `at` (see heardAt) and lasting `dur` s, sin or cos of k * PI / 2, so the two
     * devices together keep one level. Holds where it is until `at`; a late start begins at
     * the fraction already gone. Scheduled on the audio clock, so a background window keeps it.
     */
    hand(dir, at, dur = 1.2) {
      if (!nodes) return;
      const g = nodes.hand.gain, now = ctx.currentTime, start = Math.max(at, now + .005);
      const f = (k) => (dir === 'in' ? Math.sin(k * Math.PI / 2) : Math.cos(k * Math.PI / 2));
      const k0 = Math.max(0, Math.min(1, (start - at) / dur));
      held = dipped = false;
      g.cancelScheduledValues(now);
      g.setValueAtTime(dir === 'in' ? 0 : g.value, now);
      if (k0 >= 1) return g.setValueAtTime(f(1), start);
      g.setValueAtTime(f(k0), start);
      g.setValueCurveAtTime(curveN(129, (x) => f(k0 + (1 - k0) * x)), start + 1e-4, dur * (1 - k0));
    },
    /** A handover that did not happen: its gain is back at full (the next play starts as usual). */
    handFree() {
      held = dipped = false;
      if (!nodes) return;
      const g = nodes.hand.gain;
      g.cancelScheduledValues(ctx.currentTime);
      g.setValueAtTime(1, ctx.currentTime);
    },
    get held() { return held; },
    /**
     * Opens the output and keeps it open and settled while a timed handover may soon start here
     * (docs/connect-handoff.md, the cold desktop). A new output's delay grows for its first seconds
     * (about 1 %, 40 ms in all) and takes 15 to 20 s to settle, and Chromium closes an output after
     * 30 s of silence, so the next sound would open it new. A constant of KEEP (below the last bit of a
     * 24-bit output, so it never reaches the speakers) is not silence to it. Straight to the output:
     * the analyser and every gain stay as they were. Off, the output is as after any play.
     */
    warm(on) {
      if (!on) {
        if (keep) { keep.stop(); keep.disconnect(); keep = null; }
        return;
      }
      this.start();
      if (keep || !ctx) return;
      keep = ctx.createConstantSource();
      keep.offset.value = KEEP;
      keep.connect(ctx.destination);
      keep.start();
    },
    get warming() { return !!keep; },
    /**
     * Paused a while: the context stops working. A running context renders its whole graph all the time,
     * silence included (about 1 % of a core, and the system's audio service with it), and Chromium has
     * closed the output after 30 s of silence anyway. Only when nothing could still sound or be timed: no
     * deck playing, no fade, dip, crossfade or reverb tail, no output kept warm for a handover. play()
     * and start() wake it before anything is scheduled, so a start and its fade sound as always.
     */
    rest() {
      if (!ctx || env.context || ctx.state !== 'running' || keep || held || pausing || xf || dips || verbs.size || decks.some((d) => !d.paused)) return false;
      ctx.suspend().catch(() => {});
      return true;
    },
    /**
     * The context time whose sound is heard at `perf` (performance.now() ms), from the output's
     * own timestamp; without one, the reported output delay is taken off once.
     */
    heardAt(perf) {
      if (!ctx) return 0;
      const ts = ctx.getOutputTimestamp?.();
      if (ts && ts.contextTime > 0 && ts.performanceTime > 0) return ts.contextTime + (perf - ts.performanceTime) / 1000;
      return ctx.currentTime + (perf - performance.now()) / 1000 - (ctx.outputLatency || ctx.baseLatency || 0);
    },
    /** How far the sound being made now is ahead of the sound heard now (s). */
    outDelay() {
      if (!ctx || ctx.state !== 'running') return 0;
      return Math.max(0, ctx.currentTime - this.heardAt(performance.now()));
    },
    /** A new song starts at full level, never inside a fade. */
    reset() {
      cancel(fadeTimer);
      pausing = false;
      if (!nodes) { decks[1 - cur].pause(); return; }
      endCross(true);
      decks[1 - cur].pause();
      dryDeck(1 - cur);
      if (nodes.decks[cur].fx?.echo) dryDeck(cur);
      const now = ctx.currentTime;
      const g = nodes.fade.gain, gm = nodes.decks[cur].mix.gain;
      g.cancelScheduledValues(now); g.setValueAtTime(1, now);
      gm.cancelScheduledValues(now); gm.setValueAtTime(1, now);
      openCut(0); openCut(1);
      nodes.decks[1 - cur].space?.clear();
      freshSpace(cur);
    },
  };
}
