// marble: paper marbling, ink floated on water and pulled. Bands of three to five palette colours
// with crisp, anti-aliased edges and thin veins, bent by a swirl around the composition's point,
// a comb pulled through them and a slow domain warp. Calm songs get few wide bands and a gentle
// swirl, busy ones many thin bands and a fine comb.
import { clamp, mix, sig, TAU, fbm, pixelPass, mixc, mixLab } from '../kit.js';
import { inks, put, pass } from './_g5.js';

function draw(ctx, N, S) {
  const { z, V, pal, light, comp, rnd } = S;
  const I = inks(S);
  const cx = comp.kind === 'centre' || comp.kind === 'thirds' ? comp.x : 0.5 + 0.15 * Math.tanh(z[0]);
  const cy = comp.kind === 'centre' || comp.kind === 'thirds' ? comp.y : 0.5 + 0.15 * Math.tanh(z[1]);
  const zoom = comp.kind === 'bleed' ? 0.6 : 1;
  const theta = z[2] * 0.8 + (comp.flip ? Math.PI / 2 : 0);
  const ct = Math.cos(theta), st = Math.sin(theta);
  const bands = Math.round(clamp(2.2 + 1.8 * V.T + 2 * V.chaos + 1 * V.Pu - 1.5 * V.calm, 2, 5.2) * 10) / 10;
  const swirl = (comp.kind === 'centre' || comp.kind === 'thirds' ? 2.2 : 1) * (0.6 + 2.6 * V.dreamy + 1.2 * sig(z[3])) * (z[4] > 0 ? 1 : -1);
  const sigma = 0.05 + 0.06 * sig(z[5]);
  const combA = rnd() < 0.12 + 0.2 * V.grit + 0.1 * V.retro ? 0.04 + 0.05 * rnd() : 0;
  const combF = (2 + Math.round(2 * rnd())) * TAU;
  const wAmt = 0.25 + 0.5 * V.organic + 0.3 * sig(z[6]);
  const ox = z[7] * 3 + 11, oy = z[8] * 3 + 5;
  // One period: a wide ground, colour, a thin vein, colour, a hair line.
  const cols = light
    ? [pal.paper, pal.c[2], pal.ink, pal.acc, mixLab(pal.paper, pal.c[3], 0.5), pal.acc2]
    : [pal.c[0], pal.c[2], pal.c[4], pal.acc, pal.c[1], pal.c[3]];
  const w = [0.3 + 0.2 * rnd(), 0.14 + 0.12 * rnd(), 0.015 + 0.02 * rnd(), 0.12 + 0.14 * rnd(), 0.1 + 0.1 * rnd(), 0.01 + 0.015 * rnd()];
  const tot = w.reduce((a, b) => a + b, 0);
  const edges = [0];
  for (const x of w) edges.push(edges[edges.length - 1] + x / tot);
  const colourOf = (k, s) => cols[(k & 1) && (s === 1 || s === 3) ? 4 - s : s];
  const T = (x, y) => {
    let dx = x - cx, dy = y - cy;
    const r2 = dx * dx + dy * dy;
    const a = swirl * Math.exp(-r2 / sigma) + swirl * 0.25 * Math.exp(-r2 / (sigma * 6));
    const ca = Math.cos(a), sa = Math.sin(a);
    const rx = dx * ca - dy * sa, ry = dx * sa + dy * ca;
    let u = rx * ct + ry * st, v = -rx * st + ry * ct;
    u += combA * Math.sin(v * combF) / bands;
    const wv = fbm(x * 2.2 + ox, y * 2.2 + oy, 3) - 0.5;
    return u * zoom * bands + wv * wAmt * 2.2;
  };
  pass(ctx, N, (d, R) => {
    const W = R + 1, G = new Float32Array(W * W);
    for (let j = 0; j < W; j++) for (let i = 0; i < W; i++) G[j * W + i] = T(i / R, j / R);
    for (let j = 0; j < R; j++) for (let i = 0; i < R; i++) {
      const a = G[j * W + i], b = G[j * W + i + 1], c = G[(j + 1) * W + i], e = G[(j + 1) * W + i + 1];
      const t = (a + b + c + e) / 4;
      const g = Math.hypot((b + e - a - c) / 2, (c + e - a - b) / 2) + 1e-6; // t units per pixel
      const k = Math.floor(t), f = t - k;
      let s = 0;
      while (s < 5 && f >= edges[s + 1]) s++;
      let col = colourOf(k, s);
      const lo = (f - edges[s]) / g, hi = (edges[s + 1] - f) / g;
      if (lo < 0.5) col = mixc(s === 0 ? colourOf(k - 1, 5) : colourOf(k, s - 1), col, 0.5 + lo);
      else if (hi < 0.5) col = mixc(s === 5 ? colourOf(k + 1, 0) : colourOf(k, s + 1), col, 0.5 + hi);
      put(d, (j * R + i) * 4, col);
    }
  }, 1, 128);
}

export default { name: 'marble', ground: 'any', comps: ['centre', 'thirds', 'bleed', 'framed', 'symmetric'], print: true, draw };
