// Still Music cover art: from a song's data to its vibe, and from the vibe to a cover plan.
//
// 1. Words. The song's top sounds-like words (z scores against fixed numbers) become weights,
//    w = max(0, score - .3) * .78^rank, and each word feeds the vibe axes through WORD_AXES.
// 2. Measures. Loudness (energy E), tempo (T), how clear the beat is (Pu), how hard it hits (Pn)
//    and how bright it sounds (Br) push the axes too (see readVibe): a loud, punchy song gets
//    more aggression, a quiet slow one more calm, a fast punchy irregular one more chaos.
// 3. Family. Each family's score is its row in FAMILY_VIBE (a dot product with the axes) plus
//    its prior. The pick is a seeded draw among the best six, weighted by exp(score / 0.07), so a
//    song always lands on a family that fits it, similar songs often share one, and a library of
//    one genre still spreads over several families (no family above about a tenth of a library).
// 4. Texture (a second family's surface over the first), composition and light or dark ground
//    follow the same way from their own small tables. Palette: palette.js.

import { clamp, sig, rng, hashStr } from './kit.js';

export const AXES = ['calm', 'aggr', 'dark', 'happy', 'sad', 'dreamy', 'retro', 'digital', 'organic', 'urban', 'chaos', 'grit', 'lux', 'warm'];

// How each sounds-like word leans the axes (warm is signed: below zero is cold).
export const WORD_AXES = {
  'dark synthwave':      { dark: 0.8, retro: 1, digital: 0.5, warm: -0.3 },
  'retro synth':         { retro: 1, digital: 0.4, happy: 0.2, warm: 0.1 },
  'hard trap beat':      { urban: 1, aggr: 0.6, dark: 0.5, grit: 0.4 },
  'boom bap hip hop':    { urban: 1, grit: 0.8, organic: 0.3, warm: 0.4, retro: 0.3 },
  'lo-fi chill beat':    { calm: 0.8, grit: 0.5, warm: 0.5, dreamy: 0.4, retro: 0.3, organic: 0.3 },
  'drill':               { urban: 1, aggr: 0.8, dark: 0.8, warm: -0.4, grit: 0.3 },
  'phonk':               { dark: 0.9, aggr: 0.7, urban: 0.7, grit: 1, retro: 0.4, warm: 0.2 },
  'brazilian funk':      { urban: 0.7, happy: 0.4, aggr: 0.4, grit: 0.7, warm: 0.7, chaos: 0.2 },
  'house':               { digital: 0.7, happy: 0.4, lux: 0.3, warm: 0.1 },
  'techno':              { digital: 1, dark: 0.5, warm: -0.5, aggr: 0.3 },
  'drum and bass':       { digital: 0.6, chaos: 0.8, aggr: 0.5, warm: -0.3 },
  'dubstep':             { digital: 0.7, aggr: 0.9, chaos: 0.6, dark: 0.4 },
  'hyperpop':            { digital: 0.8, chaos: 0.8, happy: 0.6, lux: 0.3 },
  'k-pop':               { happy: 0.8, lux: 0.7, digital: 0.4 },
  'pop vocals':          { happy: 0.5, lux: 0.6 },
  'female vocals':       { dreamy: 0.4, lux: 0.3 },
  'male vocals':         { warm: 0.2, urban: 0.2 },
  'rap vocals':          { urban: 1, grit: 0.3 },
  'r&b':                 { lux: 0.8, dreamy: 0.4, dark: 0.3, warm: 0.4 },
  'reggaeton':           { urban: 0.5, happy: 0.6, warm: 0.9, lux: 0.3 },
  'afrobeats':           { happy: 0.6, warm: 1, organic: 0.5 },
  'rock':                { aggr: 0.6, grit: 0.7, organic: 0.4, warm: 0.2 },
  'metal':               { aggr: 1, dark: 0.8, grit: 0.8, chaos: 0.3 },
  'jazz':                { organic: 0.9, warm: 0.6, lux: 0.4, retro: 0.4 },
  'acoustic guitar':     { organic: 1, calm: 0.6, warm: 0.5 },
  'piano':               { organic: 0.8, calm: 0.7, sad: 0.4 },
  'orchestral cinematic': { organic: 0.7, calm: 0.3, dark: 0.3, dreamy: 0.4 },
  'ambient pad':         { calm: 1, dreamy: 0.9, warm: -0.3, digital: 0.2 },
  'video game chiptune': { retro: 1, digital: 0.8, happy: 0.5, chaos: 0.2 },
  'spoken voice':        { organic: 0.3, calm: 0.3, sad: 0.2 },
  'drum loop':           { urban: 0.3, digital: 0.3, grit: 0.3 },
  'energetic':           { aggr: 0.4, happy: 0.3, chaos: 0.3 },
  'melancholic':         { sad: 1, calm: 0.4, warm: -0.4, dreamy: 0.3 },
  'dreamy':              { dreamy: 1, calm: 0.5 },
  'aggressive':          { aggr: 1, dark: 0.4, grit: 0.4 },
  'happy upbeat':        { happy: 1, warm: 0.4 },
  'late night':          { dark: 0.8, dreamy: 0.4, lux: 0.4, warm: -0.2 },
  'calm':                { calm: 1 },
};

// The families (object materials and scenes) and what suits them. Columns are the axes, then
// E (energy), T (tempo), Pn (punch), Br (brightness), each centred on .5 before the dot product.
// prior: a bias that keeps a whole library spread (tuned on a real 1,600 song library).
const COLS = [...AXES, 'E', 'T', 'Pn', 'Br', 'prior'];
const T_ = (s) => Object.fromEntries(s.trim().split(/\s+/).map((v, i) => [COLS[i], +v]));
//                       calm aggr dark happy sad dreamy retro digi organ urban chaos grit lux warm |  E    T    Pn   Br | prior
export const FAMILY_VIBE = {
  // object materials (drawn over a form)
  chrome:    T_('  0   .3   .3   .4    0    .2   .2   .7    0    .5    .1   0   1     0     .2   .1   .2   .2    0'),
  iris:      T_(' .1    0   .1   .7    0    .6   .2   .6    0    .1    .2   0   .9    0     .1   .1    0   .3    0'),
  glass:     T_(' .4    0   .1   .3   .1    .9    0   .4    0     0     0   0   .8    0      0    0  -.1   .2    0'),
  clay:      T_(' .5    0    0   .9   .1    .4    0    0   .4     0     0   0   .3   .4    -.2    0  -.1   .1    0'),
  gel:       T_(' .3    0    0   .9    0    .6    0   .3    0     0    .1   0   .6   .2      0   .1    0   .3    0'),
  neon:      T_('  0   .4   .9   .2    0    .2   .6   .3    0    .7     0  .3   .5    0     .2   .1   .2    0    0'),
  facets:    T_('  0    1   .7    0    0     0    0   .4    0    .5    .3  .3   .2  -.3     .3   .2   .3   .1    0'),
  halftone:  T_('  0   .3   .2   .2    0     0   .5    0   .3     1     0  .8    0   .3     .1    0   .2    0    0'),
  riso:      T_(' .2   .1    0   .5   .2     0   .4    0   .4    .5     0  .9    0   .4      0    0   .1    0    0'),
  papercut:  T_(' .6    0    0   .6   .3    .4    0    0   .6     0     0  .2   .2   .4    -.2  -.1  -.2    0    0'),
  contour:   T_(' .7    0   .2    0   .6    .3    0   .1   .6     0     0   0    0  -.2    -.3  -.2  -.3    0    0'),
  stained:   T_(' .2    0   .3   .4   .2    .5    0    0   .5     0     0   0   .5   .3      0    0    0   .2    0'),
  pixel:     T_('  0    0    0   .7    0     0    1   .8    0     0    .5   0    0    0     .1   .2   .1   .2    0'),
  wire:      T_(' .2   .2   .7    0   .4    .2   .5   .7    0     0    .2   0    0  -.3      0   .1    0    0    0'),
  emboss:    T_(' .8    0    0   .2   .4    .3    0    0   .7     0     0   0   .5   .2    -.4  -.2  -.3    0    0'),
  // scenes
  aurora:    T_(' .7    0   .6    0   .3     1    0   .2    0     0     0   0   .3  -.6    -.2  -.1  -.2   .2    0'),
  galaxy:    T_(' .4    0   .8    0   .3    .8   .1   .4    0     0    .1   0   .2  -.3      0    0    0    0    0'),
  synthwave: T_('  0   .2   .6   .2    0    .2    1   .6    0     0     0   0   .3  -.1     .2   .2   .1    0    0'),
  dunes:     T_(' .6    0    0   .3   .2    .3    0    0   .5     0     0   0   .2   .9    -.2  -.1  -.1   .2    0'),
  ridges:    T_(' .9    0   .2    0   .6    .5    0    0   .6     0     0   0    0  -.1    -.4  -.3  -.3    0    0'),
  smoke:     T_(' .3   .2   .9    0   .5    .7    0    0   .2    .4     0  .2   .6    0    -.1  -.1    0    0    0'),
  flow:      T_('  0   .4   .3    0    0    .2    0   .6    0     0    .7   0   .2  -.2     .4   .4   .3   .2    0'),
  spiro:     T_(' .4    0   .3   .2   .1    .6   .3   .3   .3     0     0   0   .4    0      0    0  -.1   .2    0'),
  orbits:    T_(' .2    0   .4   .2    0    .3   .4   .3   .3     0     0   0   .6   .2      0    0    0    0    0'),
  marble:    T_(' .5    0    0   .2   .3    .6    0    0   .9     0     0  .2   .4   .3    -.2  -.2  -.2    0    0'),
  turing:    T_(' .1   .2   .3    0    0     0    0   .6   .6     0    .4  .3    0    0     .1   .1    0    0    0'),
  moire:     T_('  0   .2   .2   .1    0    .2   .2   .9    0     0    .4   0   .1  -.2     .1   .2   .1   .2    0'),
  bauhaus:   T_('  0   .1    0   .6    0     0   .3   .4   .3    .2     0  .2   .2   .3     .2   .3   .3    0    0'),
  mosh:      T_('  0   .6   .4    0    0     0   .2   .8    0    .3     1  .6    0    0     .3   .4   .3   .2    0'),
  scope:     T_('  0   .1   .6    0   .2     0   .6   .8    0     0    .3  .2    0  -.4      0    0    0   .2    0'),
  blocks:    T_('  0   .5   .4    0   .1     0   .2   .5    0    .8     0  .5    0    0     .3   .1   .4    0    0'),
  cells:     T_(' .3    0    0   .3   .1    .4    0    0   .9     0    .2  .1   .2   .3      0    0    0    0    0'),
  silk:      T_(' .4    0   .5    0   .4    .8    0    0    0    .1     0   0   .9   .1    -.2  -.1  -.2    0    0'),
  topo:      T_(' .6    0   .3    0   .5    .2    0   .2   .5     0     0  .1    0  -.2    -.2  -.1  -.2    0    0'),
  // the liked ones (December 2026): a small lift in the prior column
  origami:   T_(' .5    0    0   .6   .3    .3    0   .2   .5     0     0   0   .4   .3    -.1    0    0   .2   .1'),
  painting:  T_(' .4    0   .2   .3   .5    .6    0    0   .9     0    .1  .2   .3   .4    -.1    0  -.1    0   .1'),
  pixelscape:T_(' .2    0   .2   .5   .2    .3    1   .6    0    .2    .1   0    0   .2      0   .1    0   .1   .1'),
  milkyway:  T_(' .6    0   .7    0   .4    .9    0   .2   .2     0     0   0   .3  -.2    -.2  -.1  -.2    0   .1'),
  risegrid:  T_('  0   .3   .3   .1    0     0   .3   .9    0    .6    .1   0   .3  -.2     .3   .3   .4    0   .1'),
};
export const FAMILY_NAMES = Object.keys(FAMILY_VIBE);
// Priors tuned by tools/art-calibrate.mjs on a real 1,349 song library plus synthetic songs, so no
// family takes more than about 6 % of a library and the favourites (origami, painting, blocks,
// risegrid, pixelscape, pixel, galaxy, milkyway) get at least 4.5 % each (paste its output here when
// families change).
export const FAMILY_PRIOR = {
  chrome: 0,
  iris: 0,
  glass: 0.29,
  clay: 0.23,
  gel: 0.03,
  neon: -0.04,
  facets: -0.24,
  halftone: -0.17,
  riso: 0.02,
  papercut: 0.27,
  contour: 0.23,
  stained: 0.38,
  pixel: 0.05,
  wire: 0.24,
  emboss: 0.14,
  aurora: 0.12,
  galaxy: 0.47,
  synthwave: 0.05,
  dunes: 0.17,
  ridges: 0,
  smoke: 0.23,
  flow: 0.06,
  spiro: 0.44,
  orbits: 0.44,
  marble: 0.14,
  turing: 0.33,
  moire: 0.3,
  bauhaus: 0.18,
  mosh: -0.29,
  scope: 0.2,
  blocks: -0.03,
  cells: 0.3,
  silk: 0.24,
  topo: 0.42,
  origami: 0.35,
  painting: 0.17,
  pixelscape: 0.17,
  milkyway: 0.23,
  risegrid: 0.11,
};

// Forms (the object a material draws) and what suits them.
export const FORM_VIBE = {
  blob:     { happy: 0.5, lux: 0.4, dreamy: 0.2 },
  ring:     { retro: 0.4, lux: 0.3, calm: 0.2, digital: 0.2 },
  pill:     { digital: 0.5, happy: 0.4, lux: 0.2, urban: 0.2 },
  arch:     { calm: 0.5, organic: 0.4, warm: 0.3, retro: 0.3 },
  flower:   { happy: 0.6, organic: 0.4, dreamy: 0.3 },
  squiggle: { chaos: 0.5, happy: 0.3, urban: 0.2 },
  spiral:   { dreamy: 0.4, chaos: 0.3, retro: 0.2, dark: 0.2 },
  crescent: { dark: 0.6, sad: 0.4, dreamy: 0.4, calm: 0.2 },
  shard:    { aggr: 0.8, dark: 0.3, urban: 0.3 },
  stack:    { calm: 0.6, organic: 0.4, sad: 0.2 },
  geo:      { retro: 0.4, organic: 0.2, happy: 0.3, urban: 0.2 },
  wave:     { dreamy: 0.4, calm: 0.3, lux: 0.2 },
  splash:   { chaos: 0.4, aggr: 0.3, happy: 0.2, grit: 0.2 },
  links:    { urban: 0.5, lux: 0.3, grit: 0.2 },
  drop:     { sad: 0.4, calm: 0.3, dreamy: 0.3, lux: 0.2 },
  planet:   { dreamy: 0.4, retro: 0.3, dark: 0.3, digital: 0.2 },
};
// Backdrops behind an object (floor only comes with the horizon composition).
export const BACKDROP_VIBE = {
  studio:  { lux: 0.4, calm: 0.2, prior: 0.1 },
  flat:    { calm: 0.3, organic: 0.2, sad: 0.2 },
  paper:   { organic: 0.4, grit: 0.3, calm: 0.2 },
  split:   { urban: 0.3, happy: 0.2, retro: 0.2 },
  rays:    { happy: 0.4, retro: 0.3, warm: 0.2 },
  grid:    { digital: 0.4, retro: 0.3 },
  stripes: { happy: 0.3, retro: 0.4, lux: 0.2 },
  stars:   { dark: 0.5, dreamy: 0.4 },
  mesh:    { dreamy: 0.5, happy: 0.2, lux: 0.3 },
};
// Light moods for objects.
export const LIGHT_VIBE = {
  soft: { calm: 0.5, happy: 0.3, dreamy: 0.3 },
  side: { aggr: 0.5, urban: 0.3, sad: 0.2 },
  rim:  { dark: 0.6, lux: 0.3 },
  sun:  { warm: 0.6, organic: 0.3, happy: 0.2 },
  neon: { dark: 0.4, digital: 0.4, retro: 0.3, urban: 0.2 },
};

// Textures: a surface laid over a finished cover. on: which ground it reads on.
export const TEXTURE_VIBE = {
  film:   { sad: 0.3, retro: 0.4, organic: 0.2, dreamy: 0.2, grit: 0.3, on: 'any' },
  print:  { grit: 0.9, organic: 0.3, happy: 0.2, urban: 0.3, on: 'light' },
  screen: { urban: 0.7, grit: 0.7, retro: 0.4, on: 'light' },
  crt:    { retro: 1, digital: 0.6, dark: 0.3, on: 'dark' },
  glitch: { chaos: 1, digital: 0.6, aggr: 0.4, on: 'any' },
  dither: { retro: 0.8, digital: 0.6, happy: 0.3, on: 'any' },
  reeded: { dreamy: 0.7, lux: 0.6, calm: 0.3, on: 'any' },
  mosaic: { organic: 0.4, dreamy: 0.3, happy: 0.2, on: 'any' },
  paper:  { organic: 0.6, calm: 0.4, grit: 0.3, on: 'light' },
  lines:  { digital: 0.5, chaos: 0.3, retro: 0.3, on: 'any' },
  vhs:    { retro: 0.7, sad: 0.3, dark: 0.3, grit: 0.4, on: 'dark' },
};

// Compositions: how the main form sits in the square. framed and symmetric are done by the
// engine around any family; the rest are read by the family (or by forms.js for objects).
export const COMP_VIBE = {
  centre:    { calm: 0.3, lux: 0.4, dreamy: 0.2, happy: 0.2 },
  thirds:    { organic: 0.3, sad: 0.3, urban: 0.2, grit: 0.1 },
  bleed:     { aggr: 0.3, chaos: 0.2, E: 0.2, dark: 0.1, lux: 0.2, calm: 0.1 },
  field:     { T: 0.3, Pu: 0.3, happy: 0.2, digital: 0.2, organic: 0.2, chaos: 0.1 },
  framed:    { organic: 0.3, retro: 0.3, calm: 0.2, grit: 0.3 },
  symmetric: { dreamy: 0.3, dark: 0.2, lux: 0.2, digital: 0.1 },
  scattered: { chaos: 0.3, happy: 0.4, T: 0.2 },
  horizon:   { calm: 0.4, sad: 0.3, dreamy: 0.2 },
  radial:    { happy: 0.3, dreamy: 0.2, retro: 0.2, T: 0.2 },
  tile:      { digital: 0.3, retro: 0.3, Pu: 0.4 },
  diagonal:  { aggr: 0.3, chaos: 0.2, E: 0.2, urban: 0.2 },
};

/** Top words as weights: max(0, score - .3), fading with rank. */
export function wordWeights(words) {
  const w = new Map();
  (words || []).slice(0, 8).forEach(([word, s], i) => {
    const v = Math.max(0, (+s || 0) - 0.3) * Math.pow(0.78, i);
    if (v > 0) w.set(String(word).toLowerCase(), v);
  });
  return w;
}

/**
 * The vibe of a song: axes (about 0..1, warm -1..1) and measures E, T, Pu, Pn, Br (0..1).
 * features: { words, energy, pulse, bpm, feel: { bpm, pulse, punch, bright } }; z: the sound
 * projections (about N(0, 1)), used for small, stable nudges only.
 */
export function readVibe(features, z) {
  const w = wordWeights(features.words);
  let total = 0;
  for (const v of w.values()) total += v;
  const V = Object.fromEntries(AXES.map((a) => [a, 0]));
  if (total > 0) {
    const k = 1 / Math.max(total, 0.6);
    for (const [word, v] of w) {
      const row = WORD_AXES[word];
      if (row) for (const a in row) V[a] += row[a] * v * k;
    }
  }
  const feel = features.feel || {};
  const bpm = feel.bpm > 0 ? feel.bpm : features.bpm > 0 ? features.bpm : null;
  const E = features.energy == null ? clamp(0.5 + 0.35 * (V.aggr - V.calm) + 0.08 * z[30]) : clamp(features.energy);
  const T = bpm ? clamp((bpm - 70) / 110) : clamp(0.45 + 0.2 * (V.chaos - V.calm));
  const Pu = feel.pulse != null ? clamp(feel.pulse) : features.pulse != null ? clamp(features.pulse) : 0.5;
  const Pn = feel.punch != null ? clamp((feel.punch - 0.07) / 0.25) : clamp(0.45 + 0.3 * (V.aggr - V.calm));
  const Br = feel.bright != null ? clamp(Math.log(Math.max(feel.bright, 0.005) / 0.02) / Math.log(15)) : 0.5;
  // Measures lean the axes: loud and punchy is harder, quiet and slow is calmer.
  V.aggr = clamp(V.aggr + 0.3 * (Pn - 0.5) + 0.2 * (E - 0.5));
  V.calm = clamp(V.calm - 0.25 * (E - 0.5) - 0.25 * (Pn - 0.5) - 0.15 * (T - 0.5));
  V.chaos = clamp(V.chaos + 0.5 * Math.max(0, T - 0.7) * Pn + 0.3 * Math.max(0, 0.45 - Pu) * Pn);
  V.dark = clamp(V.dark + 0.2 * (0.5 - Br) + 0.04 * z[33]);
  V.happy = clamp(V.happy + 0.1 * (Br - 0.5));
  V.warm = clamp(V.warm + 0.08 * z[34], -1, 1);
  const known = total > 0;
  return { ...V, E, T, Pu, Pn, Br, bpm, known, words: [...w.keys()].slice(0, 3) };
}

const centred = new Set(['E', 'T', 'Pn', 'Br', 'Pu']);
/** Score of a row of a table against the vibe. */
export function score(row, V) {
  let s = row.prior || 0;
  for (const k in row) {
    if (k === 'prior' || k === 'on') continue;
    const v = centred.has(k) ? V[k] - 0.5 : V[k];
    if (v != null) s += row[k] * v;
  }
  return s;
}

/** Seeded softmax draw among the best `top` entries of { name: score }. */
export function draw(scores, roll, temp = 0.07, top = 6) {
  const list = Object.entries(scores).sort((a, b) => b[1] - a[1]).slice(0, top);
  const m = list[0][1];
  const w = list.map(([, s]) => Math.exp((s - m) / temp));
  return list[roll.weighted(w)][0];
}

/** Family scores for a vibe, with a small stable nudge from the sound so ties break by sound. */
export function familyScores(V, z) {
  const out = {};
  FAMILY_NAMES.forEach((f, i) => { out[f] = score(FAMILY_VIBE[f], V) + (FAMILY_PRIOR[f] || 0) + 0.04 * z[(i * 7) % 48]; });
  return out;
}

export { sig, rng, hashStr };
