// How one song hands over to the next: where the blend starts, how long it
// lasts and the shape of both curves, from what was measured of the two songs
// (edgesOf and feelOf in chain.js). Pure functions, so they can be tested and
// ported (Android) as they are.
//
// Every ending is one of two kinds, read from the last 12 s of its level:
//  - fade: it sinks from full (-6 dB) to almost gone (-18 dB) over 2.5 s or
//    more (a fade-out, a long quiet outro). The next song comes in under the
//    fade and its first strong beat lands where the old one has dropped 12 dB
//    for good; the old one keeps its own fade (gain 1) until then, so it is
//    not faded twice. At most 12 s together.
//  - hit: it ends on a cut or a last hit that rings. The hit is never faded:
//    the old song stays at full through it, the next song's first beat lands
//    on the old one's grid right after (on the cut itself, or a beat after the
//    last hit, at most 1.2 s), with up to 6 s for a soft lead-in. With an effect
//    style the last hit rings into the reverb (an echo out).
// Silence at the end of the old song and the start of the new one is always
// skipped. The new song's curve is worked out so the two together keep the
// loudness (both envelopes, in power, as uncorrelated sound adds) within 1 dB
// of a line from the old song's level to the new one's, never rising
// back down; where the new song cannot fill it (a quiet intro) the old one is
// held up longer.

import { EDGE_STEP, TARGET, levelGain } from './chain.js';

/** One beat in seconds, when the song has a clear one. */
export const beatOf = (t) => (t?.feel?.bpm > 0 && Number.isFinite(t.feel.bpm) && t.feel.pulse >= .3 ? 60 / t.feel.bpm : null);
/** The first beat of a song's grid at or after `x` seconds (`x` itself without a clear beat). */
export function nextBeat(t, x) {
  const p = beatOf(t);
  const beat = t.feel?.beat ?? 0;
  return p ? beat + Math.ceil((x - beat) / p - 1e-3) * p : x;
}

const FULL = -6, QUIET = -12, GONE = -18; // dB against the song's loudness
const DT = .01; // curve resolution, s
const LIMIT = 1; // dB the new song may add over the level line (on 0.25 s levels)
const MAX_FADE = 12, MAX_HIT = 1.5;

/** The song's level (dB against its loudness) `x` seconds into it, near its end. */
function tailAt(t, x) {
  const e = t.edges;
  if (x >= e.end) return -70;
  if (e.tail?.length) {
    const k = Math.floor((x - (e.end - e.tail.length * EDGE_STEP)) / EDGE_STEP);
    return e.tail[Math.min(e.tail.length - 1, Math.max(0, k))];
  }
  // Measured before the envelopes were: full until `out`, then down to -30 dB at the end.
  return x < e.out ? 0 : -30 * (x - e.out) / Math.max(.05, e.end - e.out);
}
/** The song's level `y` seconds after its sound starts. */
function headAt(t, y) {
  const e = t.edges;
  if (y < 0) return -70;
  if (!e) return 0;
  if (e.head?.length) return e.head[Math.min(e.head.length - 1, Math.floor(y / EDGE_STEP))];
  return y < e.rise ? -10 : 0;
}
/** The end of the last moment the old song is at or above `db`, scanning back from its end. */
function lastAbove(t, db) {
  const e = t.edges, n = e.tail?.length ? e.end - e.tail.length * EDGE_STEP : e.out - 1;
  for (let x = e.end - EDGE_STEP; x >= n; x -= EDGE_STEP) if (tailAt(t, x + EDGE_STEP / 2) >= db) return Math.min(e.end, x + EDGE_STEP);
  return n;
}
/** The middle level of a song's loud parts in an envelope (dB against its loudness), 0 if none. */
function bodyOf(env) {
  const loud = (env || []).filter((v) => v >= FULL).sort((x, y) => x - y);
  return loud.length ? loud[Math.floor(loud.length / 2)] : 0;
}
/** When the new song first reaches full, seconds after its sound starts (its rise if not measured). */
function arrivalOf(t) {
  const e = t.edges;
  if (!e) return 0;
  if (e.head?.length) { const k = e.head.findIndex((v) => v >= FULL); return k < 0 ? e.rise : k * EDGE_STEP; }
  return e.rise;
}
/** Level change in dB that Even out loudness gives the song (as in chain.js). */
// The same level the chain gives the song (`level` is on/off, `target` its Quiet/Normal/Loud level).
const gainOf = (t, level, target = TARGET, room) => (level ? levelGain(t.loud, target, t.peakDb, room) : 0);
const pw = (db) => 10 ** (db / 10);

/** Closest non-decreasing sequence (pool adjacent violators). */
function rising(y) {
  const v = [], n = [];
  for (const x of y) {
    v.push(x); n.push(1);
    while (v.length > 1 && v.at(-2) > v.at(-1)) {
      const b = v.pop(), nb = n.pop(), a = v.pop(), na = n.pop();
      v.push((a * na + b * nb) / (na + nb)); n.push(na + nb);
    }
  }
  return v.flatMap((x, i) => Array(n[i]).fill(x));
}
/** Moving average over `w` points (a monotone curve stays monotone). */
function soften(y, w) {
  if (w < 2) return y;
  const out = new Float32Array(y.length), h = Math.floor(w / 2);
  for (let i = 0; i < y.length; i++) {
    let s = 0, c = 0;
    for (let k = Math.max(0, i - h); k <= Math.min(y.length - 1, i + h); k++) { s += y[k]; c++; }
    out[i] = s / c;
  }
  return out;
}

/**
 * Both gain curves over [s, s + span] (old song time): the old one at 1 until
 * `land`, then a quarter cosine to 0 at `stop`; the new one solved from both
 * envelopes so the sum follows the level line.
 */
function curves(a, b, { s, land, stop, span, offset, level, target, room, ramp }) {
  const n = Math.max(3, Math.round(span / DT) + 1), dt = span / (n - 1);
  const la = a.loud ?? TARGET, lb = b.loud ?? TARGET;
  const A = la + gainOf(a, level, target, room), B = lb + gainOf(b, level, target, room);
  // Envelope bins already include the difference from the track's mean.
  const RA = A + bodyOf(a.edges?.tail), RB = B + bodyOf(b.edges?.head);
  const ga = new Float32Array(n), gb = new Float32Array(n), Pa = [], Pb = [], R = [];
  const startB = b.edges?.in ?? 0;
  for (let i = 0; i < n; i++) {
    const x = s + i * dt;
    ga[i] = x <= land ? 1 : x >= stop ? 0 : Math.cos(((x - land) / (stop - land)) * Math.PI / 2);
    Pa.push(pw(A + tailAt(a, x)));
    Pb.push(pw(B + headAt(b, offset - startB + (x - s))));
    R.push(RA + (RB - RA) * Math.min(1, (x - s) / Math.max(DT, stop - s)));
  }
  // As loud as the old one leaves room for, up to LIMIT over the line (so a
  // quiet intro can be heard under the old song's last moment), never down again.
  // Only the old song's presence holds it back: from `land` on it is at full, its own dynamics untouched.
  const want = Pb.map((p, i) => (s + i * dt >= land ? 1 : Math.sqrt(Math.max(0, Math.min(1, (pw(R[i] + LIMIT) - ga[i] ** 2 * Pa[i]) / p)))));
  const w = Math.round(Math.min(.15, span / 8) / dt);
  const g = soften(Float32Array.from(rising(want)), w);
  // In no faster than `ramp` seconds (20 ms at least: no click as it starts), at 1 by the end.
  const rn = Math.max(2, Math.round(Math.max(.02, ramp) / dt));
  for (let i = 0; i < n; i++) gb[i] = i < rn ? Math.min(g[i], Math.sin((i / rn) * Math.PI / 2)) : g[i];
  // Ease a sudden release of the incoming gain limit over the preceding
  // 80 ms. Keep the attack on time, without a step at the landing.
  for (let i = n - 2; i > 0; i--) gb[i] = Math.max(gb[i], gb[i+1] - dt / .08);
  gb[n - 1] = 1;
  return { out: ga, in: gb };
}

// Compare possible overlaps in the measured head and tail. A quiet opening
// gets room under a fade. Two strong, unrelated rhythms share less time.
// Score the level hole that remains even at full gain, not the song's genre.
function fadeStart(a, b, land, earliest, preferred, toBeat, period, locked) {
  const available = land - earliest;
  const step = Math.max(.05, period || .125);
  let best = Math.min(available, preferred), cost = Infinity;
  for (let lead = Math.max(0, toBeat); lead <= available + 1e-6; lead += step) {
    if (lead < .45) continue;
    let loss = .35 * Math.abs(lead - preferred);
    for (let x = -.875; x <= .375; x += EDGE_STEP) {
      const old = tailAt(a, land + x), incoming = headAt(b, lead + x);
      loss += Math.max(0, -9 - Math.max(old, incoming));
    }
    if (!locked) loss += 1.8 * Math.max(0, lead - toBeat - .5);
    if (loss < cost) { cost = loss; best = lead; }
  }
  return Math.max(earliest, land - best);
}

/**
 * The plan for handing over from `a` (playing) to `b` (next), in `a`'s time:
 * `at` when `b` starts (from `offset`, past its silence), `end` where `a`'s
 * sound stops, `stop` where its curve reaches 0, `land` where `b`'s first
 * strong beat lands, `outDur` the length of both curves (`out`, `in`),
 * `hold` the share `a` stays at full, `swap` the bass swap (seconds after
 * `at`) or null, `kind` 'fade', 'cut' or 'ring', and for a hit ending with
 * an effect style `echoAt`/`last`: where to start sending the last hit into
 * the reverb. `level` is Even out loudness (both songs at the same level).
 */
export function planBlend(a, b, { level = true, target = TARGET, room, duration } = {}) {
  const o = a.edges, end = o?.end || a.duration || duration;
  if (!(end > 0) || !Number.isFinite(end)) return null;
  const offset = b.edges?.in || 0;
  if (!o) {
    // Not measured (a found song): a plain 6 s blend, as before.
    const at = Math.max(0, end - 6);
    return { kind: 'plain', at, end, stop: end, land: end, offset, outDur: end - at, inDur: (end - at) * .5, hold: .3, swap: null };
  }
  const pa = beatOf(a), pb = beatOf(b), both = pa && pb;
  // Half-time and double-time share a grid. Unrelated tempos still get
  // one aligned landing, but no forced exchange of their bass lines.
  const ratio = both ? Math.max(pa,pb) / Math.min(pa,pb) : 0;
  const locked = both && (ratio <= 1.045 || Math.abs(ratio - 2) <= .09);
  // An entire quiet passage can sit below the main song's reference.
  // Use its own strongest bin before deciding that twelve seconds are gone.
  const strongest = o.tail?.length ? Math.max(...o.tail) : 0;
  const reference = strongest < FULL ? strongest : 0;
  const tFull = Math.max(o.in, lastAbove(a, FULL + reference)), tGone = lastAbove(a, GONE + reference);
  const fade = tGone - tFull >= 2.5;
  // How long the new song takes from its first sound to its first strong beat.
  const arrive = arrivalOf(b);
  const toBeat = pb ? nextBeat(b, offset + arrive) - offset : arrive;
  let kind, land, s, stop;
  if (fade) {
    kind = 'fade';
    land = Math.min(end, lastAbove(a, QUIET + reference));
    if (pa) { const g = nextBeat(a, land - pa / 2); if (g <= end) land = g; }
    const earliest = Math.max(end - MAX_FADE, o.in);
    land = Math.max(land, earliest);
    const preferred = Math.max(.5, toBeat, Math.min(land - tFull, locked ? 8 : 2));
    s = fadeStart(a, b, land, earliest, preferred, toBeat, pb, locked);
    stop = Math.min(end, land + 4);
  } else {
    const ring = end - tFull;
    kind = ring < .4 ? 'cut' : 'ring';
    if (kind === 'cut') {
      land = end;
      // On the grid when a beat of the old song is that close.
      if (pa) { const g = nextBeat(a, end - .08); if (g <= end) land = g; }
    } else {
      land = Math.min(end, tFull + .5);
      if (pa) { const g = nextBeat(a, tFull + .25); if (g <= tFull + 1.2) land = Math.min(end, g); }
    }
    // A grid beat after a near-instant decay would leave an audible hole.
    // Bring a strong opening up against the hit, keeping the ring beneath it.
    if (kind === 'ring' && tailAt(a, tFull + .125) < -16 + reference && headAt(b, 0) >= FULL)
      land = Math.min(land, tFull + .04);
    // A genuinely soft lead-in can unfold beneath the last phrase without
    // deleting the intro. Never layer two loud attacks for that long.
    const soft = b.edges?.head?.length && arrive > MAX_HIT;
    const pre = Math.max(0, Math.min(soft ? 6 : MAX_HIT, toBeat));
    land = Math.max(o.in, land);
    s = Math.max(o.in, land - pre);
    stop = kind === 'cut' ? Math.max(end, land) + .02 : Math.min(end, land + 1);
  }
  stop = Math.max(stop, land + .02);
  const span = Math.max(stop, land + .05) - s;
  // A fade brings the new song up over most of the way to `land`; a hit joins at once.
  const ramp = kind === 'fade' ? Math.min(4, Math.max(.5, (land - s) * .6))
    : Math.max(.02, Math.min(1.2, (land - s) * .65));
  const c = curves(a, b, { s, land, stop, span, offset, level, target, room, ramp });
  const hold = Math.max(0, c.out.findIndex((v) => v < .97)) / c.out.length;
  const swap = locked && land - s >= .3 ? land - s : null;
  const plan = { kind, at: s, end, stop, land, offset, outDur: span, inDur: span, hold, swap, out: c.out, in: c.in };
  // A hit's last moment rings on into the reverb: send it from a beat before.
  if (kind !== 'fade') plan.echoAt = Math.max(o.in, Math.min(s, tFull - Math.max(.5, pa || .5) - .25));
  plan.last = tFull;
  return plan;
}

/**
 * planBlend() with each song at its own speed (speed.js): `a` plays at `speedA`, `b` at `speedB`. Both songs
 * are first turned into real time (every edge divided by its speed, the beat grid scaled, the envelopes
 * resampled), the plan is made there, and its times are given back where the player needs them: `at`, `end`,
 * `stop`, `land`, `echoAt` and `last` in `a`'s song time, `offset` in `b`'s, `outDur`, `inDur`, `swap` and
 * the curves in real seconds. `duration` is `a`'s length in its song time. At speed 1 for both it is
 * planBlend() exactly. A landing on both songs' beats lands on both in what is heard too, as both grids were
 * scaled. As on the phone (Blend.kt).
 */
export function planAt(a, b, speedA, speedB, { duration, ...o } = {}) {
  const p = planBlend(wall(a, speedA), wall(b, speedB), { ...o, duration: duration / speedA });
  if (!p || (speedA === 1 && speedB === 1)) return p;
  for (const k of ['at', 'end', 'stop', 'land', 'echoAt', 'last']) if (p[k] != null) p[k] *= speedA;
  p.offset *= speedB;
  return p;
}
/** A song as heard at `speed`: its times in real seconds. */
export function wall(t, speed) {
  if (speed === 1) return t;
  const e = t.edges, f = t.feel;
  const over = (o, ks) => Object.fromEntries(ks.filter((k) => o[k] != null).map((k) => [k, o[k] / speed]));
  return {
    ...t, ...over(t, ['duration']),
    ...(e && { edges: { ...e, ...over(e, ['in', 'end', 'out', 'rise', 'last']), ...(e.head && { head: resample(e.head, speed) }), ...(e.tail && { tail: resample([...e.tail].reverse(), speed).reverse() }) } }),
    ...(f && { feel: { ...f, ...over(f, ['beat']), ...(f.bpm != null && { bpm: f.bpm * speed }) } }),
  };
}
/**
 * An envelope in 0.25 s steps of song time, counted from its anchor (`in` for the head; the tail comes
 * reversed, counted back from `end`), as 0.25 s steps of real time at `speed`: each step reads the song's
 * level at its middle, between the two nearest steps' middles.
 */
function resample(v, speed) {
  if (!v.length) return v;
  return Array.from({ length: Math.max(1, Math.round(v.length / speed)) }, (_, j) => {
    const u = Math.min(v.length - 1, Math.max(0, (j + .5) * speed - .5)), k = Math.floor(u), f = u - k;
    return f === 0 || k + 1 >= v.length ? v[k] : v[k] * (1 - f) + v[k + 1] * f;
  });
}

/**
 * A plan made with both songs at `from`, played while both glide to `to` over `glide` seconds from its start
 * (speed.js, the half cosine): the curves and the bass swap run in real time here, so they are laid along the
 * songs again. Without this, songs that speed up would reach the old one's end before its curve is down.
 */
export function planGlided(plan, from, to, glide) {
  if (!plan || !(glide > 0) || Math.abs(to - from) < .001) return plan;
  // How far the songs have come `t` seconds into the glide, in seconds of the plan.
  const far = (t) => {
    const x = Math.min(t, glide), e = x / 2 - glide / (2 * Math.PI) * Math.sin(Math.PI * x / glide);
    return t + (to / from - 1) * (e + t - x);
  };
  const when = (x) => { let lo = 0, hi = x * Math.max(1, from / to) + 1e-9; for (let i = 0; i < 48; i++) { const m = (lo + hi) / 2; if (far(m) < x) lo = m; else hi = m; } return (lo + hi) / 2; };
  const outDur = when(plan.outDur);
  const n = Math.max(3, Math.round(outDur / DT) + 1);
  const lay = (c) => Float32Array.from({ length: n }, (_, i) => {
    const u = Math.min(1, far(i / (n - 1) * outDur) / plan.outDur) * (c.length - 1), k = Math.min(c.length - 2, Math.floor(u));
    return c[k] + (c[k + 1] - c[k]) * (u - k);
  });
  return {
    ...plan, outDur, inDur: when(plan.inDur), hold: when(plan.hold * plan.outDur) / outDur,
    swap: plan.swap == null ? null : when(plan.swap), ...(plan.out && { out: lay(plan.out), in: lay(plan.in) }),
  };
}
