// papercut: layered paper. The form is cut as a stack of sheets, each an inset outline of the one
// below (a little uneven, as if cut by hand), each a paper colour from the palette, each casting
// a soft shadow away from the light onto the sheet under it. Sometimes the cut goes the other
// way, a tunnel: the sheets frame the form as a hole that steps down into the cover. A fine
// fibre and a lit edge on every sheet make it tactile. Calm, warm, acoustic, pop.
import { clamp, mix, perlin, mixLab, mixc } from '../kit.js';
import { distGrid, sample, lightXY } from './_g2.js';

function render(ctx, N, S, form) {
  const { V, pal, light, rnd, lightInfo } = S;
  // a field or tiles of the form: always a tunnel (one sheet over the whole cover, the forms cut
  // as windows stepping down into it); a bleed: always a stack, so the frame is the paper
  rnd();
  const tunnel = S.comp.kind === 'field' || S.comp.kind === 'tile';
  const L = 4 + Math.floor(rnd() * 3 + V.calm * 1.5); // sheets
  let step = tunnel ? 0.03 + 0.012 * rnd() : 0;
  const wob = 0.0025 + 0.0025 * rnd();
  const [lx, ly] = lightXY(lightInfo);
  let off = 0.011 + 0.008 * (1 - (lightInfo?.L?.[2] ?? 0.6)); // lower light, longer shadow
  let blur = 0.013;
  // sheet colours: from the ground up, light papers to the deeper tones (or the reverse), the top an accent now and then
  const up = rnd() < 0.5 || !light; // in the dark the top sheet is always the lightest: it must leave the ground
  const cols = [];
  for (let k = 0; k <= L; k++) {
    const t = k / L;
    let c = light ? pal.ptone(up ? 0.06 + 0.7 * t : 0.76 - 0.7 * t) : pal.tone(up ? 0.14 + 0.78 * t : 0.92 - 0.72 * t);
    cols.push(c);
  }
  if (rnd() < 0.55) cols[L] = mixLab(pal.acc, cols[L], 0.15);
  // the ground sheet (k = 0) keeps the backdrop in a stack; in a tunnel the bottom is the deepest paper
  const R = Math.round(clamp(N * 0.6, 120, 380));
  const G = distGrid(form, R);
  const field = (x, y) => (tunnel ? -sample(G.D, R, x, y) : sample(G.D, R, x, y));
  // terraces spread over the depth there is (inside the form for a stack, the paper between the
  // windows for a tunnel), so every sheet shows
  let deep = 0;
  for (let k = 0; k < G.D.length; k++) { const v = tunnel ? G.D[k] : -G.D[k]; if (v > deep) deep = v; }
  step = tunnel ? clamp(((deep + 0.02) * 0.8) / L, 0.006, 0.042) : clamp((deep * 0.82) / L, 0.005, 0.045);
  // thin sheets close together throw short, crisp shadows (never a blur wider than the terrace)
  blur = Math.min(blur, step * 0.55); off = Math.min(off, step * 0.7);
  // height: how many sheets lie over a point (a sheet k covers where -field > k * step + edge wobble)
  const wobble = (x, y, k) => wob * perlin(x * 14 + k * 3.1, y * 14 - k * 1.7);
  const base = ctx.getImageData(0, 0, N, N), bd = base.data;
  pixelLoop(ctx, N, R, (x, y, o, px) => {
    const f = field(x, y);
    let h = 0, edgeD = 1;
    const lim = tunnel ? L : L;
    for (let k = 0; k < lim; k++) {
      const t = -f - (tunnel ? (k - 0.5) * step - 0.02 : k * step) - wobble(x, y, k);
      if (t > 0) { h = k + 1; edgeD = t; } else break;
    }
    // shadow from the sheet above this one: is that sheet over the point seen from the light?
    const fs = field(x - lx * off, y - ly * off);
    let sh = 0;
    if (h < L) {
      const k = h;
      const t = -fs - (tunnel ? (k - 0.5) * step - 0.02 : k * step) - wobble(x, y, k);
      sh = clamp(0.5 + t / blur) * 0.85;
      // the shadow is softer the farther it falls
      sh *= clamp(1 - Math.max(0, -t) / (blur * 1.4));
    }
    let c;
    if (h === 0 && !tunnel) c = [bd[o], bd[o + 1], bd[o + 2]];
    else c = cols[tunnel ? L - h : h];
    // lit sheet edge: a thin bright rim on the side facing the light
    if (h > 0 && edgeD < px * 1.6) {
      const e = 0.002;
      const gx = field(x + e, y) - field(x - e, y), gy = field(x, y + e) - field(x, y - e);
      const gn = Math.hypot(gx, gy) || 1;
      const facing = clamp(-(gx * lx + gy * ly) / gn); // the outline's normal points out (towards +field)
      c = mixc(c, [255, 255, 255], 0.35 * facing * (1 - edgeD / (px * 1.6)));
    }
    // paper fibre
    const fib = perlin(x * 160, y * 160 + h * 9) * 0.5 + perlin(x * 40 + h, y * 400) * 0.5;
    const k = (1 - sh * (light ? 0.5 : 0.7)) * (1 + fib * 0.035);
    return [c[0] * k, c[1] * k, c[2] * k];
  });
}

/** Write every pixel at full size from fn(x, y, o, px) -> rgb. */
function pixelLoop(ctx, N, R, fn) {
  const img = ctx.getImageData(0, 0, N, N), d = img.data, px = 1 / N;
  for (let j = 0; j < N; j++) for (let i = 0; i < N; i++) {
    const o = (j * N + i) * 4;
    const c = fn((i + 0.5) / N, (j + 0.5) / N, o, px);
    d[o] = c[0]; d[o + 1] = c[1]; d[o + 2] = c[2]; d[o + 3] = 255;
  }
  ctx.save();
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.putImageData(img, 0, 0);
  ctx.restore();
}

export default {
  name: 'papercut', relief: 1, render,
  backdrops: ['paper', 'flat'],
  forms: ['blob', 'ring', 'pill', 'arch', 'flower', 'crescent', 'shard', 'stack', 'geo', 'wave', 'splash', 'drop', 'planet', 'links'],
  avoid: ['glitch', 'crt', 'dither', 'screen', 'lines', 'reeded', 'vhs', 'print', 'mosaic', 'motion'],
};
