// Depth of field: one plane in focus, the rest falls off in a smooth gaussian blur, and in the
// blurred zone the brightest points open into soft discs (bokeh). Two modes by seed: a tilt shift
// band, or a focal plane at one edge that recedes. (A sharp spot in the middle of a blurred frame
// was a mode too: it turned every cover into a subject on a soft ground, so it is gone.)
// Blur levels are computed small in linear light and laid over the sharp picture through smooth
// masks (sharp, light, medium, full), so the falloff is continuous and costs little.
import { clamp, smooth, rgba } from '../kit.js';
import { snap, small, blurGrid, putSmall, maskOf, over, luma, PIXEL, PRINT } from './_optics.js';

const num = (v, d) => (Number.isFinite(v) ? v : d);

function focusField(S) {
  const R = S.rnd, c = S.comp || {};
  const cx = clamp(num(c.x, 0.5), 0.25, 0.75), cy = clamp(num(c.y, 0.5), 0.25, 0.75);
  const r0 = R();
  if (r0 < 0.6) {
    // tilt shift: a sharp band through the subject (or the horizon), slightly tilted
    const y0 = clamp(Number.isFinite(c.horizon) && R() < 0.5 ? c.horizon : cy + (R() - 0.5) * 0.12, 0.3, 0.7);
    const a = (R() - 0.5) * 0.3, ca = Math.cos(a), sa = Math.sin(a), h = 0.06 + 0.07 * R(), ramp = 0.3 + 0.12 * R();
    return (x, y) => smooth(h, h + ramp, Math.abs(-(x - 0.5) * sa + (y - y0) * ca));
  }
  // a plane in focus at one edge, receding into blur
  const top = R() < 0.5, e = 0.12 + 0.12 * R();
  return (x, y) => smooth(e, 0.95, top ? y : 1 - y);
}

function apply(ctx, N, S, amount) {
  const field = focusField(S);
  const src = snap(ctx.canvas, N);
  const s3 = 0.012 + 0.014 * amount, sig = [s3 * 0.18, s3 * 0.45, s3];
  // the three blur levels share one small copy where they can
  const base = small(src, N, Math.min(N, 256));
  for (let k = 0; k < 3; k++) {
    const R = Math.max(8, Math.min(base.R, Math.round(3 / sig[k])));
    const o = R === base.R ? { ...base, f: Float32Array.from(base.f) } : small(src, N, R);
    blurGrid(o.f, o.R, sig[k] * o.R);
    const level = putSmall(o);
    const mask = maskOf(64, (x, y) => clamp(field(x, y) * 3 - k));
    over(ctx, N, level, { mask });
  }

  // bokeh: points that stand out from their surroundings, in the blurred zone, open into discs
  const B = Math.min(N, 96), g = small(src, N, B).f, m = blurGrid(Float32Array.from(g), B, 2.5);
  const spots = [];
  for (let y = 1; y < B - 1; y++) for (let x = 1; x < B - 1; x++) {
    const q = (y * B + x) * 3, l = luma(g, q), lm = luma(m, q);
    if (!(l > 0.25) || l - lm < 0.12) continue;
    let peak = true;
    for (let dy = -1; dy <= 1 && peak; dy++) for (let dx = -1; dx <= 1; dx++) if ((dx || dy) && luma(g, q + (dy * B + dx) * 3) > l) { peak = false; break; }
    if (!peak) continue;
    const bz = field((x + 0.5) / B, (y + 0.5) / B);
    if (!(bz >= 0.35)) continue;
    spots.push({ x: (x + 0.5) / B, y: (y + 0.5) / B, l, bz, c: [g[q], g[q + 1], g[q + 2]], s: (l - lm) * bz });
  }
  spots.sort((a, b) => b.s - a.s);
  const keep = [];
  for (const s of spots) {
    if (keep.length >= 28) break;
    if (keep.some((k) => Math.hypot(k.x - s.x, k.y - s.y) < 0.035)) continue;
    keep.push(s);
  }
  if (!keep.length) return;
  ctx.save();
  ctx.setTransform(N, 0, 0, N, 0, 0);
  ctx.globalCompositeOperation = 'screen';
  for (const s of keep) {
    const r = (0.012 + 0.03 * amount) * (0.55 + 0.45 * s.bz);
    const k = Math.max(s.c[0], s.c[1], s.c[2], 1e-3);
    const col = s.c.map((v) => 255 * Math.pow(clamp((v / k) * (0.55 + 0.45 * Math.min(1, s.l * 1.4))), 1 / 2.2));
    const a = clamp((0.12 + 0.24 * amount) * s.bz * Math.min(1, (s.l - 0.2) * 2.5), 0, 0.45) * (S.light ? 0.6 : 1);
    if (!col.every(Number.isFinite) || !Number.isFinite(a) || !Number.isFinite(r) || a <= 0) continue;
    const gr = ctx.createRadialGradient(s.x, s.y, 0, s.x, s.y, r);
    gr.addColorStop(0, rgba(col, a * 0.75));
    gr.addColorStop(0.8, rgba(col, a * 0.9));
    gr.addColorStop(0.92, rgba(col, a));
    gr.addColorStop(1, rgba(col, 0));
    ctx.fillStyle = gr;
    ctx.beginPath(); ctx.arc(s.x, s.y, r, 0, Math.PI * 2); ctx.fill();
  }
  ctx.restore();
}

export default {
  name: 'dof',
  on: 'any',
  vibe: { dreamy: 0.8, lux: 0.6, calm: 0.5, sad: 0.2, prior: 0.05 },
  // pixel art and print stay crisp
  fits: (info) => !PIXEL.has(info.family) && !PRINT.has(info.family),
  apply,
};
