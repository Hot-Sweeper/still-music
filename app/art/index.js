// Still Music cover art: the engine. plan() reads a song into a cover plan; render() draws it.
//
// A cover is built in layers, each picked from the song's vibe (vibe.js) with a seeded draw:
//   1. family     the main form and its own ground (families/*.js, one file each)
//   2. palette    from the real covers of similar songs when known, else a fitting family (palette.js)
//   3. composition centred, thirds, bleed, horizon, scattered (read by the family) or framed and
//                 symmetric (done here around the family)
//   4. optic      most covers: depth of field, a lens, heat, a glass pane, a lens ball, motion,
//                 a light leak (optics/*.js), the signature finish
//   5. texture    sometimes a second family's surface over the first (riso, halftone, CRT, glitch,
//                 dither, reeded glass, mosaic, paper, moire), as strong as the song's grit asks
//   6. devices    on framed and printed covers: crop marks, a colour strip, a rule
//   7. finish     vignette and grain (more grain for gritty songs)
// Same features and z in, same plan and same pixels out: no Date, no Math.random, nothing read
// from the library at drawing time (the inspiration colours arrive in the features, stored).

import { clamp, mix, rng, hashStr, canvasOf, unit, finish, rgba, mixc, sig, TAU } from './kit.js';
import { FAMILIES as PALETTES, FAMILY_NAMES as PALETTE_NAMES, familyPalette, inspiredPalette, themePalette } from './palette.js';
import { STYLES } from './styles.js';
import { readVibe, familyScores, draw, score, TEXTURE_VIBE, COMP_VIBE, FORM_VIBE, BACKDROP_VIBE, LIGHT_VIBE } from './vibe.js';
import { FAMILY, TEXTURES } from './registry.js';
import { OPTICS } from './optics/index.js';
import { lightOf } from './objects.js';

// Pairs that looked wrong when seen (curated from the contact sheets): 'a+b' never happens.
// a and b may be a family, a form, a backdrop, a texture or a composition.
export const BLOCK = new Set([
  'wave+tile', // three bands repeated in tiles turn into scribbles
  'crescent+symmetric', // folded, a crescent often leaves the left half nearly empty
  // folded in two, a big smooth form is one empty plateau; these need structure to fold
  'blob+symmetric', 'pill+symmetric', 'drop+symmetric', 'planet+symmetric', 'arch+symmetric',
  // neon is an outline: one form bigger than the frame leaves two lines in an empty dark
  'neon+bleed', 'neon+symmetric',
  // a field of petals or splashes is a sheet of small glints: too busy
  'flower+field', 'splash+field',
  // a halftone screen over fine detail reads as noise
  ...['galaxy', 'milkyway', 'blocks', 'risegrid', 'origami', 'painting', 'pixelscape'].map((f) => f + '+screen'),
  // fluted glass over fine lines or star fields is a jumble of strips
  'risegrid+glass', 'galaxy+glass', 'milkyway+glass', 'blocks+glass',
  // a painting is already soft: only light and air over it, never a blurring lens
  'painting+dof', 'painting+lens', 'painting+motion', 'painting+lensball',
  // one smooth surface bigger than the frame reads as a flat colour with an edge: these materials
  // live in tiles and fields
  'clay+bleed', 'gel+bleed', 'riso+bleed',
  // a lens ball needs the whole frame behind it; over a small framed print or a dark trace it is
  // one more object on a ground
  'lensball+framed', 'scope+lensball', 'cells+lensball', 'risegrid+lensball',
  'glass+bleed', // one clear slab bigger than the frame shows only what lies behind it: a lone disc
]);
// Families whose look is clean edges, fine light or real pixels: no texture over them (a scanline,
// a glitch or a dot screen only buries them). Optics still may.
const CLEAN = new Set(['galaxy', 'milkyway', 'blocks', 'risegrid', 'origami', 'painting', 'pixelscape']);
const blocked = (...xs) => { for (let i = 0; i < xs.length; i++) for (let j = 0; j < xs.length; j++) if (i !== j && xs[i] && xs[j] && BLOCK.has(xs[i] + '+' + xs[j])) return true; return false; };

/** Bump when any drawing changes: kept covers from before are drawn again. */
export const VERSION = 4;

/** The palette mood from the vibe: scheme, light, chroma, lean, and a small turn from the sound. */
function moodOf(V, z) {
  const schemes = {
    analogous: V.calm + V.dreamy * 0.8 + V.organic * 0.3,
    split: V.happy * 1.1 + V.lux * 0.3,
    complement: V.aggr + (V.E - 0.5) * 0.6 + V.urban * 0.3,
    mono: V.dark * 0.8 + V.sad * 0.6 - V.happy * 0.5,
    triad: V.chaos + V.digital * 0.4 + V.retro * 0.3,
  };
  let scheme = 'analogous', best = -Infinity;
  for (const k in schemes) if (schemes[k] > best) { best = schemes[k]; scheme = k; }
  return {
    scheme,
    bright: clamp(V.happy * 0.5 + V.calm * 0.2 - V.dark * 0.6 - V.sad * 0.2 + (V.Br - 0.5) * 0.3, -1, 1),
    sat: clamp(0.85 + 0.3 * V.aggr + 0.3 * V.happy + 0.25 * V.chaos + 0.2 * V.urban - 0.25 * V.calm - 0.35 * V.sad, 0.55, 1.35),
    warm: V.warm,
    shift: clamp(z[5] * 6, -12, 12),
  };
}

/**
 * Read a song into a cover plan.
 * features: { seed, words, energy, pulse, bpm, feel, inspire }; z: 48 sound projections.
 * options.family / texture / comp / palette force a choice (the gallery uses them).
 * options.style (styles.js) narrows what is picked from, options.colours (themePalette) are a pack's own.
 * Without both the plan is the song's alone, the same on every device.
 */
export function plan(features, z, options = {}) {
  const seed = String(features.seed ?? 'still');
  const h = hashStr(seed);
  const V = readVibe(features, z);
  const roll = rng(h ^ 0x51ed);
  const names = Object.keys(FAMILY);
  const fs = familyScores(V, z);
  for (const k of Object.keys(fs)) if (!FAMILY[k]) delete fs[k];
  const Y = STYLES[options.style] || null;
  if (Y) for (const k of Object.keys(fs)) { if (k in Y.families) fs[k] = fs[k] * 0.5 + Y.families[k]; else delete fs[k]; }
  const family = options.family && FAMILY[options.family] ? options.family : draw(fs, roll, Y ? 0.2 : 0.07, 6);
  const F = FAMILY[family];

  // Ground: some families live on paper, some in the dark, the rest follow the mood.
  const lightScore = 0.3 + 0.4 * V.calm + 0.25 * V.organic + 0.35 * V.happy - 0.6 * V.dark - 0.3 * V.aggr - 0.25 * (V.E - 0.5) + 0.25 * (roll() - 0.5);
  const light = options.light ?? (Y && 'light' in Y && F.ground !== 'light' && F.ground !== 'dark' ? Y.light : F.ground === 'light' ? true : F.ground === 'dark' ? false : lightScore > 0.5);

  // Palette.
  const mood = moodOf(V, z);
  let pal;
  if (options.colours) pal = themePalette(options.colours, mood, rng(h ^ 0xa1e));
  else if (options.palette) pal = familyPalette(options.palette, mood.shift, mood.sat);
  else if (features.inspire?.length) pal = inspiredPalette(features.inspire, mood);
  else {
    const ps = {};
    PALETTE_NAMES.forEach((p, i) => { ps[p] = score(PALETTES[p].v, V) * 0.6 + 0.12 * z[(i * 5 + 3) % 48]; });
    // its own roll, so the inspiration colours arriving later change the palette only
    pal = familyPalette(draw(ps, rng(h ^ 0xa1e), 0.08, 4), mood.shift, clamp(0.85 + (mood.sat - 0.85) * 0.6, 0.6, 1.25));
  }

  // Composition.
  const comps = F.comps || ['centre'];
  const cs = {};
  for (const c of comps) if (!blocked(family, c)) cs[c] = score(COMP_VIBE[c] || {}, V);
  if (!Object.keys(cs).length) cs.centre = 0;
  const kind = options.comp && comps.includes(options.comp) && !blocked(family, options.comp) ? options.comp : draw(cs, roll, 0.12, 10);
  const corner = roll.int(0, 3);
  const comp = {
    kind,
    x: kind === 'thirds' ? (corner & 1 ? 2 / 3 : 1 / 3) : 0.5 + 0.04 * Math.tanh(z[0]),
    y: kind === 'thirds' ? (corner & 2 ? 0.62 : 0.38) : 0.5 + 0.04 * Math.tanh(z[1]),
    s: kind === 'bleed' ? 1.35 + 0.25 * sig(z[2]) : kind === 'scattered' ? 0.55 : 1,
    horizon: 0.5 + 0.18 * Math.tanh(z[3]),
    flip: roll() < 0.5,
    margin: 0.1 + 0.03 * sig(z[4]),
  };

  // Objects: a form, a backdrop and a light mood, each from its own table.
  let form = null, backdrop = null, lightInfo = null;
  if (F.object) {
    const fsc = {};
    for (const f in FORM_VIBE) if ((!F.forms || F.forms.includes(f)) && !blocked(family, f, kind)) fsc[f] = score(FORM_VIBE[f], V) + 0.06 * z[(f.length * 11) % 48];
    // a forced composition may block every form: then the blocks give way, never the cover
    if (!Object.keys(fsc).length) for (const f in FORM_VIBE) if (!F.forms || F.forms.includes(f)) fsc[f] = score(FORM_VIBE[f], V);
    form = options.form && FORM_VIBE[options.form] ? options.form : draw(fsc, roll, 0.12, 8);
    const bsc = {};
    for (const b of F.backdrops) if (BACKDROP_VIBE[b] && !blocked(family, b, form) && !(b === 'stars' && light)) bsc[b] = score(BACKDROP_VIBE[b], V);
    backdrop = options.backdrop || (Object.keys(bsc).length ? draw(bsc, roll, 0.12, 5) : 'studio');
    const lsc = {};
    for (const l in LIGHT_VIBE) if (!blocked(family, l)) lsc[l] = score(LIGHT_VIBE[l], V);
    lightInfo = lightOf(options.lightMood || draw(lsc, roll, 0.12, 5), { seed: h, comp: { flip: comp.flip } });
  }

  // Texture: another style's surface, when the song's grit, chaos or retro asks for it.
  let texture = null, texAmt = 0;
  const pTex = clamp(0.02 + 0.3 * V.grit + 0.2 * V.chaos + 0.2 * V.retro, 0, 0.4); // secondary now: optics lead
  const want = options.texture !== undefined ? !!options.texture : roll() < pTex;
  if (want && F.texture !== false && !CLEAN.has(family)) {
    const ts = {};
    for (const t in TEXTURE_VIBE) {
      const T = TEXTURE_VIBE[t];
      if (Y?.textures && !Y.textures.includes(t)) continue;
      if (!TEXTURES[t] || (F.avoid || []).includes(t) || blocked(family, t, form, kind, backdrop)) continue;
      if (T.on === 'dark' && light) continue;
      if (T.on === 'light' && !light) continue;
      ts[t] = score(T, V);
    }
    if (options.texture && ts[options.texture] != null) texture = options.texture;
    else if (Object.keys(ts).length) texture = draw(ts, roll, 0.1, 4);
    texAmt = clamp(0.35 + 0.3 * Math.max(V.grit, V.chaos, V.retro) + 0.1 * (roll() - 0.5), 0.25, 0.75);
  }

  // Optic: the signature finish, on most covers (its own roll: adding optics moves nothing else).
  let optic = null, opticAmt = 0;
  const oroll = rng(h ^ 0x0971c);
  const pOpt = F.optics === false ? 0 : clamp(0.62 + 0.2 * V.dreamy + 0.15 * V.lux + 0.1 * V.calm - 0.2 * V.grit, 0.4, 0.85);
  if (options.optic !== undefined ? !!options.optic : oroll() < pOpt) {
    const os = {}, info = { family, object: !!F.object, form, comp: kind, backdrop, light };
    for (const o in OPTICS) {
      const O = OPTICS[o];
      if (Y?.optics && !Y.optics.includes(o)) continue;
      if ((O.on === 'dark' && light) || (O.on === 'light' && !light)) continue;
      if ((F.avoid || []).includes(o) || blocked(family, o, form, kind, backdrop, texture)) continue;
      if (O.fits && !O.fits(info)) continue;
      os[o] = score(O.vibe || {}, V);
    }
    if (options.optic && os[options.optic] != null) optic = options.optic;
    else if (Object.keys(os).length) optic = draw(os, oroll, 0.1, 5);
    opticAmt = clamp(0.55 + 0.3 * (V.dreamy + V.chaos) * 0.5 + 0.2 * (oroll() - 0.5), 0.4, 1);
  }

  const devices = (kind === 'framed' || F.print) && roll() < (kind === 'framed' ? 0.85 : 0.35);
  return {
    v: VERSION, seed, h, z, V, family, light, pal, comp, texture, texAmt, optic, opticAmt, devices, form, backdrop, lightInfo,
    grain: clamp(0.3 + 0.5 * V.grit + 0.2 * V.chaos, 0.25, 0.8),
    vignette: light ? 0.25 : clamp(0.3 + 0.3 * V.dark, 0.25, 0.6),
    mood,
  };
}

/** The state a family draws from. */
function stateOf(P, comp, salt = 0) {
  return { z: P.z, M: P.V, V: P.V, pal: P.pal, light: P.light, comp, rnd: rng(P.h ^ 0x9e3779b9 ^ salt), seed: P.h, plan: P, form: P.form, backdrop: P.backdrop, lightInfo: P.lightInfo };
}

/** Draw a family full size onto ctx (unit transform set around it). */
function drawFamily(ctx, N, P, comp) {
  ctx.save();
  unit(ctx, N);
  FAMILY[P.family].draw(ctx, N, stateOf(P, comp));
  ctx.restore();
}

/** Typography free graphic devices for framed and printed covers. */
function devices(ctx, N, P, frame) {
  const R = rng(P.h ^ 0xde7);
  const ink = P.light ? P.pal.ink : P.pal.c[4];
  const line = Math.max(1, N / 360) / N;
  ctx.save();
  unit(ctx, N);
  ctx.strokeStyle = rgba(ink, P.light ? 0.75 : 0.6);
  ctx.fillStyle = rgba(ink, 0.8);
  ctx.lineWidth = line;
  const m = frame ? frame.m : 0.045;
  const pick = R.int(0, 3);
  if (pick === 0 || !frame) {
    // crop marks at the corners of the picture
    const a = frame ? frame.m : 0.06, L = 0.025, g = 0.008;
    for (const [x, y, sx, sy] of [[a, a, -1, -1], [1 - a, a, 1, -1], [a, frame ? frame.b : 1 - a, -1, 1], [1 - a, frame ? frame.b : 1 - a, 1, 1]]) {
      ctx.beginPath();
      ctx.moveTo(x + sx * g, y); ctx.lineTo(x + sx * (g + L), y);
      ctx.moveTo(x, y + sy * g); ctx.lineTo(x, y + sy * (g + L));
      ctx.stroke();
    }
  }
  if (frame && (pick === 1 || pick === 3)) {
    // a colour strip in the bottom margin, the palette as swatches
    const cols = [P.pal.c[1], P.pal.c[2], P.pal.c[3], P.pal.acc, P.pal.acc2];
    const y = frame.b + (1 - frame.b) * 0.42, hgt = (1 - frame.b) * 0.22, w = 0.032;
    cols.forEach((c, i) => { ctx.fillStyle = rgba(c); ctx.fillRect(frame.m + i * (w + 0.006), y, w, hgt); });
  }
  if (frame && pick === 2) {
    // a rule under the picture, with a short heavy part
    const y = frame.b + (1 - frame.b) * 0.5;
    ctx.beginPath(); ctx.moveTo(frame.m, y); ctx.lineTo(1 - frame.m, y); ctx.stroke();
    ctx.fillStyle = rgba(P.pal.acc);
    ctx.fillRect(1 - frame.m - 0.08, y - line * 1.5, 0.08, line * 3);
  }
  ctx.restore();
  return m;
}

/** The plan's optic over a drawn picture (pixels, identity transform). */
function applyOptic(ctx, N, P) {
  const O = P.optic && OPTICS[P.optic];
  if (!O) return;
  ctx.save();
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  // an optic that fails leaves the picture as drawn: a cover is never lost to its finish
  try { O.apply(ctx, N, stateOf(P, P.comp, 0x0971c), P.opticAmt); } catch (err) { console.warn('optic', P.optic, err); }
  ctx.restore();
}

/** Draw a plan at size px. Returns the OffscreenCanvas. */
export function render(P, size = 256) {
  const N = Math.max(16, Math.round(size));
  const [canvas, ctx] = canvasOf(N, true);
  const kind = P.comp.kind;
  if (kind === 'framed') {
    // The picture on a mat: equal sides and top, a deeper bottom, like a print.
    const m = P.comp.margin, b = 1 - m * 1.55, w = 1 - 2 * m;
    const Ni = Math.round(N * w), Nh = Math.round(N * (b - m));
    const [ic, ix] = canvasOf(Ni);
    drawFamily(ix, Ni, P, { ...P.comp, kind: 'centre', x: 0.5, y: 0.5, s: 1 });
    applyOptic(ix, Ni, P); // the lens sees the print, the mat stays clean
    ctx.fillStyle = rgba(P.light ? P.pal.paper : mixc(P.pal.c[0], P.pal.c[1], 0.35));
    ctx.fillRect(0, 0, N, N);
    // the picture is a little wider than tall: crop its middle
    ctx.drawImage(ic, 0, Math.round((Ni - Nh) / 2), Ni, Nh, Math.round(N * m), Math.round(N * m), Ni, Nh);
    if (P.devices) devices(ctx, N, P, { m, b: m + Nh / N });
  } else if (kind === 'symmetric') {
    // objects fold a bleeding form (never a lone one), scenes fold their whole picture
    drawFamily(ctx, N, P, FAMILY[P.family].object ? { ...P.comp, kind: 'bleed', s: 1.35, sym: true } : { ...P.comp, kind: 'centre' });
    // Mirror the left half onto the right (a print folded in two).
    const half = Math.ceil(N / 2);
    const [hc, hx] = canvasOf(half, false, N);
    hx.drawImage(canvas, 0, 0, half, N, 0, 0, half, N);
    ctx.save();
    ctx.translate(N, 0);
    ctx.scale(-1, 1);
    ctx.drawImage(hc, 0, 0, half, N, 0, 0, half, N);
    ctx.restore();
    applyOptic(ctx, N, P);
  } else {
    drawFamily(ctx, N, P, P.comp);
    applyOptic(ctx, N, P);
    if (P.devices) devices(ctx, N, P, null);
  }
  if (P.texture) {
    ctx.save();
    unit(ctx, N);
    TEXTURES[P.texture].apply(ctx, N, stateOf(P, P.comp, 0x7e7), P.texAmt);
    ctx.restore();
  }
  finish(ctx, N, { seed: P.h, vignette: P.vignette, grain: P.grain, light: P.light });
  return canvas;
}

/** A short description of a plan. */
export function explain(P) {
  const f = (x) => (x == null ? '-' : (+x).toFixed(2));
  const top = Object.entries(P.V).filter(([k, v]) => typeof v === 'number' && !['E', 'T', 'Pu', 'Pn', 'Br', 'bpm', 'warm'].includes(k) && v > 0.25).sort((a, b) => b[1] - a[1]).slice(0, 3).map(([k]) => k).join(' ');
  return `${P.family}${P.form ? ' ' + P.form : ''}${P.backdrop ? ' on ' + P.backdrop : ''}${P.lightInfo ? ' ' + P.lightInfo.mood + ' light' : ''}${P.optic ? ' through ' + P.optic : ''}${P.texture ? ' + ' + P.texture : ''} / ${P.comp.kind} / ${P.pal.name}${P.light ? ' light' : ''} / ${top || 'quiet'} / E ${f(P.V.E)} T ${f(P.V.T)} Pn ${f(P.V.Pn)} Br ${f(P.V.Br)}`;
}
