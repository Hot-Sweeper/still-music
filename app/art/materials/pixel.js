// pixel: pixel art. The form on a real grid of square cells (about 20 cells across for a bleed, up
// to 46 for a field of small copies), each cell a whole number of screen pixels at every size.
// Clean sprite rules: a four tone hue shifted ramp (cool shadow, base, light, warm highlight)
// lit from the one key light in flat bands, a one cell dark outline, a one cell drop shadow away
// from the light. No dither and no noise anywhere: the backdrop is read at the cell centres and
// rounded into flat bands. In a field or tiles the copies alternate between two hues.
import { clamp, oklch, fromOklch, mixLab, canvasOf, mulberry } from '../kit.js';
import { sampleForm } from '../forms.js';
import { keyLight, groundIsLight } from './_g3.js';

const toward = (H, T, a) => { const d = ((T - H + 540) % 360) - 180; return (H + clamp(d, -a, a) + 360) % 360; };
const tone = (c, L, sh = 0, cm = 1) => { const [, C, H] = oklch(c); return fromOklch(L, Math.max(C, 0.04) * cm, sh < 0 ? toward(H, 262, -sh) : toward(H, 72, sh)); };

/** Four tones from one colour: shadow (cooler), base, light, highlight (warmer). */
const ramp4 = (c, light) => (light ? [0.3, 0.45, 0.62, 0.82] : [0.36, 0.52, 0.7, 0.9]).map((L, i) => tone(c, L, [-22, -6, 8, 18][i], i === 3 ? 0.6 : 1));

function render(ctx, N, S, form) {
  const { pal, comp } = S;
  const light = groundIsLight(ctx, N);
  const kind = comp.kind;
  const Gn = kind === 'field' ? 46 + Math.floor(S.rnd() * 8) : kind === 'tile' ? 28 + Math.floor(S.rnd() * 6) : 18 + Math.floor(S.rnd() * 7);
  const k = Math.max(1, Math.round(N / Gn)), G = Math.ceil(N / k), o = Math.floor((G * k - N) / 2);
  // The backdrop at the cell centres (no averaging, so edges stay hard), rounded into flat bands.
  const [bc, bx] = canvasOf(G, true);
  const stars = S.backdrop === 'stars';
  let img;
  if (stars) {
    // the stars are averaged away; a few clean twinkles replace them
    bx.imageSmoothingEnabled = true; bx.imageSmoothingQuality = 'high';
    bx.drawImage(ctx.canvas, 0, 0, G, G);
    img = bx.getImageData(0, 0, G, G);
  } else {
    const src = ctx.getImageData(0, 0, N, N).data;
    img = bx.createImageData(G, G);
    for (let j = 0; j < G; j++) for (let i = 0; i < G; i++) {
      const x = clamp(i * k - o + (k >> 1), 0, N - 1), y = clamp(j * k - o + (k >> 1), 0, N - 1), p = (y * N + x) * 4, q = (j * G + i) * 4;
      img.data[q] = src[p]; img.data[q + 1] = src[p + 1]; img.data[q + 2] = src[p + 2]; img.data[q + 3] = 255;
    }
  }
  const d = img.data;
  const step = 12;
  for (let i = 0; i < d.length; i += 4) for (let ch = 0; ch < 3; ch++) d[i + ch] = Math.min(255, Math.round(d[i + ch] / step) * step);
  const F = sampleForm(form, G, 2);
  const In = (i, j) => i >= 0 && j >= 0 && i < G && j < G && F.D[j * G + i] < 0.3 / G;
  // One pillow over each shape (not the narrow bevel): the bands then sweep across the whole form.
  let maxIn = 0;
  for (let q = 0; q < G * G; q++) if (-F.D[q] > maxIn) maxIn = -F.D[q];
  const sc = clamp(maxIn * 0.9, 2.5 / G, 0.3);
  const Hh = new Float32Array(G * G);
  for (let q = 0; q < G * G; q++) { const t = clamp(-F.D[q] / sc + 0.15); Hh[q] = Math.sqrt(1 - (1 - t) * (1 - t)); }
  { // a 3 x 3 smoothing, so a form whose distance is only a bound does not flicker between bands
    const T = Hh.slice();
    for (let j = 1; j < G - 1; j++) for (let i = 1; i < G - 1; i++) { let a = 0; for (let b = -1; b <= 1; b++) for (let c = -1; c <= 1; c++) a += T[(j + b) * G + i + c]; Hh[j * G + i] = a / 9; }
  }
  const hs = sc * G * 0.9;
  const Lt = keyLight(S).L;
  const sx = Lt[0] > 0.2 ? -1 : Lt[0] < -0.2 ? 1 : 0, sy = Lt[1] > 0.2 ? -1 : 1; // the shadow falls away from the light
  const base = light ? mixLab(pal.c[2], pal.acc, 0.6) : mixLab(pal.c[3], pal.acc, 0.6);
  const RA = ramp4(base, light), RB = ramp4(mixLab(base, pal.acc2, 0.75), light);
  const two = kind === 'field' || kind === 'tile';
  const outline = light ? tone(pal.ink, 0.17, -20) : tone(pal.c[0], 0.1, -24);
  const put = (i, j, c) => { const q = (j * G + i) * 4; d[q] = c[0]; d[q + 1] = c[1]; d[q + 2] = c[2]; };
  const ground = (i, j) => { const q = (j * G + i) * 4; return [d[q], d[q + 1], d[q + 2]]; };
  if (stars) {
    const r = mulberry((S.seed ^ 0x9e11) >>> 0), n = 3 + Math.floor(r() * 4);
    for (let t = 0; t < n; t++) {
      const i = Math.floor(r() * G), j = Math.floor(r() * G);
      put(i, j, tone(pal.c[4], 0.9, 18, 0.4));
    }
  }
  // drop shadow: one cell, the ground darkened (in OKLab, so it keeps its hue)
  const sh = [];
  for (let j = 0; j < G; j++) for (let i = 0; i < G; i++) if (!In(i, j) && In(i - sx, j - sy)) sh.push([i, j]);
  for (const [i, j] of sh) { const g = ground(i, j); put(i, j, mixLab(g, outline, light ? 0.35 : 0.5)); }
  // body in four flat bands: band per cell, then lone cells (a band no neighbour shares) are
  // folded into their neighbours, so no stray pixel is left; then the outline
  const BAND = new Int8Array(G * G).fill(-1);
  for (let j = 0; j < G; j++) for (let i = 0; i < G; i++) {
    if (!In(i, j)) continue;
    const hl = Hh[j * G + Math.max(0, i - 1)], hr = Hh[j * G + Math.min(G - 1, i + 1)], hu = Hh[Math.max(0, j - 1) * G + i], hd = Hh[Math.min(G - 1, j + 1) * G + i];
    const nx = -(hr - hl) * 0.5 * hs, ny = -(hd - hu) * 0.5 * hs, nm = Math.hypot(nx, ny, 1);
    const ndl = (nx * Lt[0] + ny * Lt[1] + Lt[2]) / nm;
    BAND[j * G + i] = ndl < 0.35 ? 0 : ndl < 0.7 ? 1 : ndl < 0.92 ? 2 : 3;
  }
  for (let pass = 0; pass < 2; pass++) for (let j = 1; j < G - 1; j++) for (let i = 1; i < G - 1; i++) {
    const q = j * G + i, b = BAND[q];
    if (b < 0) continue;
    const nb = [BAND[q - 1], BAND[q + 1], BAND[q - G], BAND[q + G]].filter((x) => x >= 0);
    if (nb.length && !nb.includes(b)) { const cnt = [0, 0, 0, 0]; nb.forEach((x) => cnt[x]++); BAND[q] = cnt.indexOf(Math.max(...cnt)); }
  }
  for (let j = 0; j < G; j++) for (let i = 0; i < G; i++) {
    const q = j * G + i;
    if (BAND[q] >= 0) put(i, j, (two && F.P[q] & 1 ? RB : RA)[BAND[q]]);
    else if (In(i + 1, j) || In(i - 1, j) || In(i, j + 1) || In(i, j - 1)) put(i, j, outline);
  }
  bx.putImageData(img, 0, 0);
  ctx.save();
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.imageSmoothingEnabled = false;
  ctx.drawImage(bc, -o, -o, G * k, G * k);
  ctx.restore();
}

export default {
  name: 'pixel', relief: 2, noReflect: true,
  comps: ['bleed', 'tile', 'field', 'symmetric'],
  backdrops: ['flat', 'paper', 'rays', 'stripes', 'stars'],
  forms: ['blob', 'ring', 'pill', 'arch', 'flower', 'crescent', 'shard', 'stack', 'drop', 'planet'],
  avoid: ['dither', 'screen', 'mosaic', 'reeded', 'paper', 'film', 'print', 'lines', 'glitch', 'vhs', 'crt', 'dof', 'glass', 'heat', 'lens', 'lensball', 'motion'],
  render,
};
