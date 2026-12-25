// Still Music: covers drawn from a song's own sound.
//
// paint(features, size) draws one square cover into an OffscreenCanvas. It needs no DOM, so it
// runs in a Web Worker (Chromium, Electron, Firefox). Same features, same pixels.
//
// How a cover is chosen
//   1. The sound vector (any length, normalized here) is read through 48 fixed random
//      projections. Each projection z[k] is about N(0, 1) across songs, and nearby vectors give
//      nearby z, so similar songs get related shapes, angles and offsets. Without a vector, a
//      pseudo vector is made from the seed (the song's id, never its title).
//   2. The drawing itself lives in app/art (read app/art/index.js first): the song's words and
//      measures become a vibe (art/vibe.js, a readable table), the vibe picks one of the cover
//      families (art/families/, one file each), a palette (from the real covers of similar songs
//      when the features carry them, art/inspire.js and art/palette.js), a composition, sometimes a
//      second family's texture over the first, and a finish.
//
// Styles: see art/families/index.js for the list and art/vibe.js FAMILY_VIBE for what suits each.
// The renderer version only affects new songs and dynamic collections.
//
// Same picture everywhere
//   A song's cover is read from the song alone: its own two sound vectors, loudness, peaks and
//   measured feel (tempo, punch, brightness, kept with the song at home), measured against fixed
//   numbers (soundart-basis.js, made once from a big library by scripts/soundart-basis.mjs), never
//   against the library around it. The library ID seeds the drawing. Neighbour colours and
//   available measurements only shape the first rendering. The exact WebP is then kept, so
//   the artwork stays put when more data arrives or a later engine draws things differently.
//   Android runs these same files in SoundArtWeb. The first upload to home wins.
//
// Changing the drawing (a new family, form, texture, palette, any change to what paint() makes):
// add it to app/art (a module in art/materials, art/scenes or art/textures, registered in that
// folder's index.js, and a row in art/vibe.js), keep it a pure function of the features and the
// seed (randomness only from the seeded generators in art/kit.js, never Math.random, the time or
// the library), and bump VERSION in art/index.js and ART_V in app.js together.
//
// Porting notes (Android): only standard 2D canvas calls are used (paths, arcs, ellipses,
// linear and radial gradients, shadowBlur, globalAlpha, 'lighter' and 'multiply' compositing,
// drawImage scaling for blur and upscaling) plus direct pixel math into ImageData. All
// randomness comes from mulberry32 with fixed seeds, value noise from a fixed permutation.

import { WORDS, BASIS } from './soundart-basis.js';
import { inspireFrom } from './art/inspire.js';

const TAU = Math.PI * 2;
const clamp = (x, a = 0, b = 1) => (x < a ? a : x > b ? b : x);
const mix = (a, b, t) => a + (b - a) * t;
const smooth = (a, b, x) => { const t = clamp((x - a) / (b - a)); return t * t * (3 - 2 * t); };
const sig = (x) => 1 / (1 + Math.exp(-1.7 * x)); // soft 0..1 for an N(0,1) input

/** mulberry32: small deterministic PRNG. */
function mulberry(a) {
  return () => {
    a = (a + 0x6d2b79f5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}
/** FNV-1a hash of a string. */
function hashStr(s) {
  let h = 2166136261;
  for (let i = 0; i < s.length; i++) h = Math.imul(h ^ s.charCodeAt(i), 16777619);
  return h >>> 0;
}

// ---------------------------------------------------------------- vector to parameters
const NPROJ = 48;
const DIRS = (() => {
  const r = mulberry(7);
  return Array.from({ length: NPROJ }, () => Float32Array.from({ length: 512 }, () => r() * 2 - 1));
})();

/** A unit pseudo vector from the seed, for songs not heard yet. */
function seedVec(seed) {
  const r = mulberry(hashStr(String(seed)));
  const v = new Float32Array(512);
  let n = 0;
  for (let i = 0; i < 512; i++) {
    const g = Math.sqrt(-2 * Math.log(r() + 1e-12)) * Math.cos(TAU * r());
    v[i] = g; n += g * g;
  }
  n = Math.sqrt(n);
  for (let i = 0; i < 512; i++) v[i] /= n;
  return v;
}

/** z[k] = projection of the unit vector on fixed direction k, scaled to about N(0,1). */
function project(vec) {
  const dim = vec.length;
  let vn = 0;
  for (let i = 0; i < dim; i++) vn += vec[i] * vec[i];
  vn = Math.sqrt(vn) || 1;
  const z = new Float32Array(NPROJ);
  for (let k = 0; k < NPROJ; k++) {
    const d = DIRS[k];
    let s = 0, n = 0;
    for (let i = 0; i < dim; i++) { const di = d[i & 511]; s += vec[i] * di; n += di * di; }
    z[k] = (s / vn / Math.sqrt(n)) * Math.sqrt(dim);
  }
  return z;
}

// ---------------------------------------------------------------- a song, read on its own
let FIXED = null;
/** The fixed numbers: mean vectors, the mood words as vectors, each word's mean and spread. */
function fixed() {
  if (FIXED) return FIXED;
  const bin = atob(BASIS);
  const u = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) u[i] = bin.charCodeAt(i);
  const f = new Float32Array(u.buffer);
  let o = 0;
  const take = (n) => f.subarray(o, (o += n));
  const nw = WORDS.length;
  FIXED = { mc: take(512), me: take(768), wc: Array.from({ length: nw }, () => take(512)), we: Array.from({ length: nw }, () => take(768)), mu: take(nw), sd: take(nw) };
  return FIXED;
}
const dot = (a, b) => { let s = 0; for (let i = 0; i < a.length; i++) s += a[i] * b[i]; return s; };
/** v minus the fixed mean, as a unit vector. */
function centredUnit(v, m) {
  const out = new Float64Array(v.length);
  let n = 0;
  for (let i = 0; i < v.length; i++) { const x = v[i] - m[i]; out[i] = x; n += x * x; }
  n = Math.sqrt(n) || 1;
  for (let i = 0; i < v.length; i++) out[i] /= n;
  return out;
}
/**
 * The neighbours' covers, read small, and their dominant colours: [{ url, sim }] in, the colours
 * (art/inspire.js) out, or null when any of them could not be read (all neighbours or none: a
 * cover drawn from a part of them would differ from the one drawn from all).
 */
export async function inspiration(list) {
  const got = await Promise.all(list.map(async ({ url, sim }) => {
    try {
      const r = await fetch(url);
      if (!r.ok) return null;
      const bm = await createImageBitmap(await r.blob(), { resizeWidth: 48, resizeHeight: 48, resizeQuality: 'medium' });
      const c = new OffscreenCanvas(48, 48), x = c.getContext('2d', { willReadFrequently: true });
      x.drawImage(bm, 0, 0);
      bm.close();
      return { px: x.getImageData(0, 0, 48, 48).data, stride: 4, sim };
    } catch { return null; }
  }));
  const ok = got.filter(Boolean);
  return ok.length === list.length ? inspireFrom(ok) : null;
}
/** A song's own sound: its vector (both models joined, as sound.js does) and each word's score. */
function soundOf(clap, eg) {
  const F = fixed();
  clap = clap?.length === 512 ? clap : null;
  eg = eg?.length === 768 ? eg : null;
  if (!clap) return { vec: null, scores: null };
  if (!eg) return { vec: centredUnit(clap, F.mc), scores: null };
  const c = centredUnit(clap, F.mc), e = centredUnit(eg, F.me);
  const vec = new Float64Array(1280);
  for (let i = 0; i < 512; i++) vec[i] = c[i] * Math.SQRT1_2;
  for (let i = 0; i < 768; i++) vec[512 + i] = e[i] * Math.SQRT1_2;
  const scores = WORDS.map((_, j) => (0.5 * dot(clap, F.wc[j]) + 0.5 * dot(eg, F.we[j]) - F.mu[j]) / F.sd[j]);
  return { vec, scores };
}
const topWords = (scores) => (scores ? WORDS.map((w, j) => [w, scores[j]]).sort((a, b) => b[1] - a[1]).slice(0, 8) : []);
const energyOf = (loud) => (loud != null && Number.isFinite(+loud) ? clamp((+loud + 30) / 20) : null);
/** How much the peaks move against their mean: a busy song pulses. */
function pulseOf(peaks) {
  if (!(peaks?.length > 4)) return null;
  let sum = 0;
  for (let i = 0; i < peaks.length; i++) sum += peaks[i];
  const mean = sum / peaks.length || 1;
  let d = 0;
  for (let i = 1; i < peaks.length; i++) d += Math.abs(peaks[i] - peaks[i - 1]);
  return clamp((d / (peaks.length - 1)) / mean * 2.2);
}
/** The song's own measured feel (chain.js feelOf, stored with the song at home): tempo, beat, punch, brightness. */
const feelOf = (f) => (f && f.bpm > 0 ? { bpm: +f.bpm, pulse: +f.pulse || 0, punch: +f.punch || 0, bright: +f.bright || 0 } : null);
/**
 * A song as features, from what it carries itself (what every device gets the same through
 * home): { id, clap, eg, loud, peaks, bpm, title }.
 */
export function songFeatures(song) {
  const { vec, scores } = soundOf(song.clap, song.eg);
  return {
    seed: song.id, vec, words: topWords(scores), energy: energyOf(song.loud), pulse: pulseOf(song.peaks),
    bpm: song.bpm > 0 ? +song.bpm : null, feel: feelOf(song.feel),
    // Colours from the real covers of the songs nearest to it (inspireNeighbours, art/inspire.js),
    // found once from what every device has the same and kept with the song from then on.
    inspire: Array.isArray(song.inspire) ? song.inspire : null,
  };
}
/** Many songs as one sound (a mix, a playlist): their joined vector, their shared words, their loudness. */
export function blendFeatures(seed, songs, title = '') {
  let vec = null, scores = null, nw = 0;
  for (const s of songs) {
    const one = soundOf(s.clap, s.eg);
    if (!one.vec) continue;
    vec ??= new Float64Array(one.vec.length);
    if (one.vec.length === vec.length) for (let i = 0; i < vec.length; i++) vec[i] += one.vec[i];
    if (one.scores) { scores ??= new Float64Array(WORDS.length); for (let j = 0; j < scores.length; j++) scores[j] += one.scores[j]; nw++; }
  }
  if (scores) for (let j = 0; j < scores.length; j++) scores[j] /= nw;
  const loud = songs.filter((s) => s.loud != null);
  return {
    seed, vec, words: topWords(scores),
    energy: loud.length ? energyOf(loud.reduce((a, s) => a + s.loud, 0) / loud.length) : null,
    pulse: null, bpm: null, title,
  };
}

// ---------------------------------------------------------------- noise
// (moved to art/kit.js with the rest of the drawing)

// ---------------------------------------------------------------- drawing (app/art)
import { plan as planCover, render as renderCover, explain as explainCover, VERSION as ART_VERSION } from './art/index.js';

/** The drawing's version: covers kept from an older one are drawn again. */
export const VERSION = ART_VERSION;

/** A song's cover plan: z from its vector (or its seed), then the art engine's choices. */
export function planOf(features = {}, options = {}) {
  const seed = String(features.seed ?? 'still');
  const hasVec = features.vec && features.vec.length >= 16;
  const z = project(hasVec ? features.vec : seedVec(seed));
  return planCover({ ...features, seed }, z, options);
}

/**
 * Draw a cover for a song from its sound.
 * features: { seed, vec, words, energy, pulse, bpm, feel, inspire } (see the header).
 * Returns { canvas: OffscreenCanvas (size x size), style, palette: hex colours }.
 */
export function paint(features, size = 256, options = {}) {
  const P = planOf(features, options);
  return { canvas: renderCover(P, size), style: P.family, palette: P.pal.hex, plan: P };
}

/** The same inputs in, a short description out (family, texture, composition, palette, vibe). */
export function describe(features) {
  return explainCover(planOf(features));
}
