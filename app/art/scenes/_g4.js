// Shared bits of the sky, landscape and line scenes (aurora, galaxy, synthwave, dunes, ridges,
// smoke, flow, spiro, orbits, silk).
import { clamp, rgba, mixc, rng, blurred } from '../kit.js';

/** A fixed number of stars in the box [0, 1] x [y0, y1], brightness weighted to few bright ones. */
export function stars(ctx, N, S, n = 180, y0 = 0, y1 = 1, salt = 1, tint = null) {
  const R = rng(S.seed ^ (0x5a7 * salt));
  const px = 1 / Math.max(N, 1);
  const col = tint || mixc(S.pal.c[4], [255, 255, 255], 0.5);
  for (let i = 0; i < n; i++) {
    const x = R(), y = y0 + (y1 - y0) * R(), b = Math.pow(R(), 5);
    const r = Math.max(px * 0.8, (0.0012 + 0.0035 * b));
    ctx.fillStyle = rgba(mixc(col, S.pal.acc2, R() * 0.35), clamp(0.2 + 0.8 * b) * (N < 96 ? 0.6 : 1));
    ctx.fillRect(x - r / 2, y - r / 2, r, r);
  }
}

/** A float RGB buffer for additive points (galaxies, trails), tone mapped into ImageData. */
export function accum(R) {
  const n = R * R;
  const A = { R, r: new Float32Array(n), g: new Float32Array(n), b: new Float32Array(n) };
  // Area normalised: the same points give the same brightness at any resolution.
  const k = (R * R) / (256 * 256);
  A.splat = (x, y, c, w) => {
    const fx = x * R - 0.5, fy = y * R - 0.5;
    const i = Math.floor(fx), j = Math.floor(fy);
    if (i < 0 || j < 0 || i >= R - 1 || j >= R - 1) return;
    const u = fx - i, v = fy - j, ww = w * k;
    const o = j * R + i;
    const a = (1 - u) * (1 - v) * ww, b = u * (1 - v) * ww, cc = (1 - u) * v * ww, d = u * v * ww;
    A.r[o] += c[0] * a; A.g[o] += c[1] * a; A.b[o] += c[2] * a;
    A.r[o + 1] += c[0] * b; A.g[o + 1] += c[1] * b; A.b[o + 1] += c[2] * b;
    A.r[o + R] += c[0] * cc; A.g[o + R] += c[1] * cc; A.b[o + R] += c[2] * cc;
    A.r[o + R + 1] += c[0] * d; A.g[o + R + 1] += c[1] * d; A.b[o + R + 1] += c[2] * d;
  };
  return A;
}

/** Draw the accumulated light over ctx (additive), with a soft exposure curve; haze adds a blurred copy. */
export function drawAccum(ctx, N, A, exposure = 1, haze = 0) {
  const [c, x] = canvasOfLocal(A.R);
  const img = x.createImageData(A.R, A.R), d = img.data;
  for (let i = 0; i < A.r.length; i++) {
    const o = i * 4;
    d[o] = 255 * (1 - Math.exp(-A.r[i] * exposure / 255));
    d[o + 1] = 255 * (1 - Math.exp(-A.g[i] * exposure / 255));
    d[o + 2] = 255 * (1 - Math.exp(-A.b[i] * exposure / 255));
    d[o + 3] = 255;
  }
  x.putImageData(img, 0, 0);
  ctx.save();
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.globalCompositeOperation = 'lighter';
  ctx.imageSmoothingQuality = 'high';
  ctx.drawImage(c, 0, 0, N, N);
  if (haze > 0) {
    ctx.globalAlpha = haze;
    ctx.drawImage(blurred(c, N, 0.02), 0, 0, N, N);
    ctx.drawImage(blurred(c, N, 0.06), 0, 0, N, N);
  }
  ctx.restore();
}
function canvasOfLocal(n) {
  const c = new OffscreenCanvas(n, n);
  return [c, c.getContext('2d')];
}

/** Read the backdrop at full size, for pixel passes that paint over it. */
export const readBack = (ctx, N) => ctx.getImageData(0, 0, N, N).data;
