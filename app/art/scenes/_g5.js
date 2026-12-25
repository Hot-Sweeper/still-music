// Shared helpers for the pattern scenes (marble, turing, moire, bauhaus, mosh, scope, blocks, cells, topo).
import { clamp, mixc, mixLab, lum } from '../kit.js';

/** Ground, ink and the colours a flat pattern scene prints with, for a light or dark cover. */
export function inks(S) {
  const { pal, light } = S;
  if (light) return { bg: pal.paper, ink: pal.ink, a: pal.c[2], b: pal.acc, c: pal.c[3], d: pal.acc2, soft: mixLab(pal.paper, pal.c[3], 0.35) };
  return { bg: pal.c[0], ink: pal.c[4], a: pal.c[2], b: pal.acc, c: pal.c[3], d: pal.acc2, soft: mixc(pal.c[1], pal.c[0], 0.3) };
}

/** Write a colour into RGBA data at byte offset o. */
export const put = (d, o, c) => { d[o] = c[0]; d[o + 1] = c[1]; d[o + 2] = c[2]; d[o + 3] = 255; };

/** Bilinear read of an (R+1) x (R+1) grid at unit coordinates. */
export function bilinear(G, W, x, y) {
  const fx = clamp(x) * (W - 1), fy = clamp(y) * (W - 1);
  const i = Math.min(W - 2, fx | 0), j = Math.min(W - 2, fy | 0), u = fx - i, v = fy - j;
  const a = G[j * W + i], b = G[j * W + i + 1], c = G[(j + 1) * W + i], e = G[(j + 1) * W + i + 1];
  return a + (b - a) * u + (c - a) * v + (a - b - c + e) * u * v;
}

/** A grid of f(x, y) over the unit square with W samples per side (corners included). */
export function grid(W, f) {
  const G = new Float32Array(W * W);
  for (let j = 0; j < W; j++) for (let i = 0; i < W; i++) G[j * W + i] = f(i / (W - 1), j / (W - 1));
  return G;
}

/** The most contrasting of two colours against a ground. */
export const contrast = (bg, a, b) => (Math.abs(lum(a) - lum(bg)) >= Math.abs(lum(b) - lum(bg)) ? a : b);

/**
 * Pixel math at R = max(min, N * k) (above N for small covers, so fine patterns average out
 * instead of aliasing), smoothly scaled onto ctx. fn(data, R) writes RGBA.
 */
export function pass(ctx, N, fn, k = 1, min = 128) {
  const R = Math.max(min, Math.round(N * k));
  const c = new OffscreenCanvas(R, R), x = c.getContext('2d');
  const img = x.createImageData(R, R);
  fn(img.data, R);
  x.putImageData(img, 0, 0);
  let src = c;
  // step down by halves for a clean thumbnail
  while (src.width > N * 2) {
    const h = Math.round(src.width / 2), t = new OffscreenCanvas(h, h), tx = t.getContext('2d');
    tx.imageSmoothingQuality = 'high'; tx.drawImage(src, 0, 0, h, h); src = t;
  }
  ctx.save();
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.imageSmoothingEnabled = true;
  ctx.imageSmoothingQuality = 'high';
  ctx.drawImage(src, 0, 0, N, N);
  ctx.restore();
}
