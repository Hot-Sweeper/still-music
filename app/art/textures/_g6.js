// Small helpers shared by the textures (pixel access, cell noise, colour sampling).
import { canvasOf, clamp, mix } from '../kit.js';

/** Integer hash of a lattice point and a seed, 0..1. */
export function hash2(i, j, s = 0) {
  let h = (Math.imul(i | 0, 374761393) + Math.imul(j | 0, 668265263) + Math.imul(s | 0, 1442695041)) | 0;
  h = Math.imul(h ^ (h >>> 13), 1274126177);
  h ^= h >>> 16;
  return (h >>> 0) / 4294967296;
}
/** Smooth value noise on a lattice `cells` across the cover, read at cover coordinates. 0..1. */
export function cellNoise(x, y, cells, s = 0) {
  const fx = x * cells, fy = y * cells, i = Math.floor(fx), j = Math.floor(fy), u = fx - i, v = fy - j;
  const a = hash2(i, j, s), b = hash2(i + 1, j, s), c = hash2(i, j + 1, s), d = hash2(i + 1, j + 1, s);
  const su = u * u * (3 - 2 * u), sv = v * v * (3 - 2 * v);
  return a + (b - a) * su + (c - a) * sv + (a - b - c + d) * su * sv;
}
/** The picture's pixels (device space). */
export function grab(ctx, N) {
  return ctx.getImageData(0, 0, N, N);
}
export function put(ctx, img) {
  ctx.putImageData(img, 0, 0);
}
/** A copy of the current picture as its own canvas. */
export function snapshot(ctx, N) {
  const [c, x] = canvasOf(N);
  x.drawImage(ctx.canvas, 0, 0);
  return c;
}
/** The picture scaled to G x G (smoothed), as pixel data: a cheap area average. */
export function shrink(ctx, N, G) {
  const [c, x] = canvasOf(G, true);
  x.imageSmoothingEnabled = true;
  x.imageSmoothingQuality = 'high';
  x.drawImage(ctx.canvas, 0, 0, G, G);
  return { canvas: c, ctx: x, data: x.getImageData(0, 0, G, G).data };
}
export const lumAt = (d, o) => (0.2126 * d[o] + 0.7152 * d[o + 1] + 0.0722 * d[o + 2]) / 255;
/** Bilinear sample of RGBA data (size N) at pixel coordinates; writes into out[0..2]. */
export function sample(d, N, x, y, out) {
  x = clamp(x, 0, N - 1.001); y = clamp(y, 0, N - 1.001);
  const i = Math.floor(x), j = Math.floor(y), u = x - i, v = y - j;
  const o00 = (j * N + i) * 4, o10 = o00 + 4, o01 = o00 + N * 4, o11 = o01 + 4;
  for (let c = 0; c < 3; c++) out[c] = mix(mix(d[o00 + c], d[o10 + c], u), mix(d[o01 + c], d[o11 + c], u), v);
  return out;
}
/** Device space drawing for the length of fn. */
export function device(ctx, fn) {
  ctx.save();
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  try { fn(); } finally { ctx.restore(); }
}
