// Shared helpers for the optics: float pictures in linear light, area downsampling, gaussian blur
// (three box passes at a resolution picked from the blur radius, so every size shows the same
// blur), bilinear sampling and a dithered write back (at most half a code value, no banding).
import { clamp, canvasOf } from '../kit.js';

const TOLIN = new Float32Array(256);
for (let i = 0; i < 256; i++) { const c = i / 255; TOLIN[i] = c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4); }
const OUT = 16384;
const TOSRGB = new Float32Array(OUT + 1);
for (let i = 0; i <= OUT; i++) { const c = i / OUT; TOSRGB[i] = 255 * (c <= 0.0031308 ? c * 12.92 : 1.055 * Math.pow(c, 1 / 2.4) - 0.055); }
const BAYER = [0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5].map((v) => (v + 0.5) / 16 - 0.5);

export const toLin = (v) => TOLIN[v | 0];
/** sRGB 0..255 colour to linear 0..1. */
export const linOf = (c) => [Math.pow(clamp(c[0] / 255), 2.2), Math.pow(clamp(c[1] / 255), 2.2), Math.pow(clamp(c[2] / 255), 2.2)];

/** The picture as linear RGB floats (N*N*3) plus its ImageData for the write back. */
export function load(ctx, N) {
  const img = ctx.getImageData(0, 0, N, N), d = img.data, f = new Float32Array(N * N * 3);
  for (let i = 0, j = 0; i < d.length; i += 4, j += 3) { f[j] = TOLIN[d[i]]; f[j + 1] = TOLIN[d[i + 1]]; f[j + 2] = TOLIN[d[i + 2]]; }
  return { img, f };
}
/** Linear floats back into the picture, ordered dither of half a code value against banding. */
export function store(ctx, N, img, f) {
  const d = img.data;
  for (let y = 0, j = 0, i = 0; y < N; y++) {
    const row = (y & 3) * 4;
    for (let x = 0; x < N; x++, i += 4, j += 3) {
      const t = BAYER[row + (x & 3)];
      for (let c = 0; c < 3; c++) {
        let v = f[j + c];
        v = v <= 0 ? 0 : v >= 1 ? 1 : v;
        d[i + c] = TOSRGB[(v * OUT + 0.5) | 0] + t + 0.5;
      }
      d[i + 3] = 255;
    }
  }
  ctx.putImageData(img, 0, 0);
}

/** Area average of an N*N*3 float picture down to R*R*3. */
export function down(f, N, R) {
  if (R >= N) return Float32Array.from(f);
  const o = new Float32Array(R * R * 3), cnt = new Float32Array(R * R);
  const mx = new Int32Array(N);
  for (let x = 0; x < N; x++) mx[x] = Math.min(R - 1, ((x * R) / N) | 0);
  for (let y = 0, j = 0; y < N; y++) {
    const ry = mx[y] * R;
    for (let x = 0; x < N; x++, j += 3) {
      const k = ry + mx[x], q = k * 3;
      o[q] += f[j]; o[q + 1] += f[j + 1]; o[q + 2] += f[j + 2]; cnt[k]++;
    }
  }
  for (let k = 0; k < R * R; k++) { const s = 1 / (cnt[k] || 1), q = k * 3; o[q] *= s; o[q + 1] *= s; o[q + 2] *= s; }
  return o;
}

/** One box pass (radius r, edges extended) along rows (dir 0) or columns (dir 1), channels ch. */
function boxPass(src, dst, R, r, dir, ch) {
  const inv = 1 / (2 * r + 1);
  const step = dir ? R * ch : ch, line = dir ? ch : R * ch;
  for (let l = 0; l < R; l++) {
    const base = l * line;
    for (let c = 0; c < ch; c++) {
      const o = base + c;
      let s = src[o] * (r + 1);
      for (let k = 1; k <= r; k++) s += src[o + Math.min(k, R - 1) * step];
      for (let k = 0; k < R; k++) {
        dst[o + k * step] = s * inv;
        const add = Math.min(k + r + 1, R - 1), sub = Math.max(k - r, 0);
        s += src[o + add * step] - src[o + sub * step];
      }
    }
  }
}
/** Gaussian-like blur in place: three box passes each way, sigma in pixels of this grid. */
export function blurGrid(f, R, sigma, ch = 3) {
  if (sigma < 0.3) return f;
  const r = Math.max(1, Math.round(Math.sqrt((12 * sigma * sigma) / 3 + 1) / 2 - 0.5));
  const t = new Float32Array(f.length);
  for (let p = 0; p < 3; p++) { boxPass(f, t, R, r, 0, ch); boxPass(t, f, R, r, 1, ch); }
  return f;
}
/** The grid size for a blur of `s` cover units: about three cells per sigma, never above N. */
export const gridFor = (s, N, min = 12) => Math.max(Math.min(N, min), Math.min(N, Math.round(3 / Math.max(1e-4, s))));
/** A blurred copy at its own grid: { R, f }. s is sigma in cover units. */
export function blurLevel(f, N, s) {
  const R = gridFor(s, N);
  const g = down(f, N, R);
  blurGrid(g, R, s * R);
  return { R, f: g };
}

/** Precomputed bilinear lookups from an R grid to N output pixels (pixel centres aligned). */
export function axis(R, N) {
  const i0 = new Int32Array(N), w = new Float32Array(N);
  for (let x = 0; x < N; x++) {
    let u = ((x + 0.5) * R) / N - 0.5;
    if (u < 0) u = 0;
    if (u > R - 1) u = R - 1;
    const i = Math.min(R - 2, Math.floor(u));
    i0[x] = Math.max(0, i); w[x] = R > 1 ? u - Math.max(0, i) : 0;
  }
  return { i0, w };
}
/** A whole grid scaled up to N*N*3 (bilinear, separable). */
export function up(L, N) {
  const { R, f } = L;
  if (R === N) return f;
  const A = axis(R, N), rows = new Float32Array(R * N * 3), o = new Float32Array(N * N * 3);
  const R1 = R > 1 ? 1 : 0;
  for (let y = 0; y < R; y++) {
    for (let x = 0; x < N; x++) {
      const a = (y * R + A.i0[x]) * 3, b = a + R1 * 3, w = A.w[x], q = (y * N + x) * 3;
      rows[q] = f[a] + (f[b] - f[a]) * w; rows[q + 1] = f[a + 1] + (f[b + 1] - f[a + 1]) * w; rows[q + 2] = f[a + 2] + (f[b + 2] - f[a + 2]) * w;
    }
  }
  for (let y = 0; y < N; y++) {
    const a0 = A.i0[y] * N * 3, b0 = a0 + R1 * N * 3, w = A.w[y], q0 = y * N * 3;
    for (let k = 0; k < N * 3; k++) o[q0 + k] = rows[a0 + k] + (rows[b0 + k] - rows[a0 + k]) * w;
  }
  return o;
}

/** Bilinear read of an R*R*3 grid at grid coordinates (x, y), edges mirrored, into out[0..2]. */
export function bil(f, R, x, y, out) {
  // mirror outside the frame (a lens that sees past the edge sees the picture folded back)
  const P = 2 * R;
  x = ((x % P) + P) % P; if (x > R - 0.5) x = P - 1 - x;
  y = ((y % P) + P) % P; if (y > R - 0.5) y = P - 1 - y;
  x = x < 0 ? 0 : x > R - 1 ? R - 1 : x;
  y = y < 0 ? 0 : y > R - 1 ? R - 1 : y;
  const i = Math.min(R - 2, x | 0), j = Math.min(R - 2, y | 0), u = x - i, v = y - j;
  const a = (j * R + i) * 3, b = a + 3, c = a + R * 3, d = c + 3;
  for (let k = 0; k < 3; k++) {
    const t = f[a + k] + (f[b + k] - f[a + k]) * u, s = f[c + k] + (f[d + k] - f[c + k]) * u;
    out[k] = t + (s - t) * v;
  }
  return out;
}
/** One channel of the same read. */
export function bil1(f, R, x, y, k) {
  const P = 2 * R;
  x = ((x % P) + P) % P; if (x > R - 0.5) x = P - 1 - x;
  y = ((y % P) + P) % P; if (y > R - 0.5) y = P - 1 - y;
  x = x < 0 ? 0 : x > R - 1 ? R - 1 : x;
  y = y < 0 ? 0 : y > R - 1 ? R - 1 : y;
  const i = Math.min(R - 2, x | 0), j = Math.min(R - 2, y | 0), u = x - i, v = y - j;
  const a = (j * R + i) * 3 + k, b = a + 3, c = a + R * 3, d = c + 3;
  const t = f[a] + (f[b] - f[a]) * u, s = f[c] + (f[d] - f[c]) * u;
  return t + (s - t) * v;
}

export const luma = (f, j) => 0.2126 * f[j] + 0.7152 * f[j + 1] + 0.0722 * f[j + 2];
/** Screen direction the key light comes from (unit vector, y down), top left when unknown. */
export function lightDir(S) {
  const L = S.lightInfo && S.lightInfo.L;
  if (L && Math.hypot(L[0], L[1]) > 0.05) { const n = Math.hypot(L[0], L[1]); return [L[0] / n, L[1] / n]; }
  return [-0.6, -0.8];
}
/** Families drawn as pixel art, as print, or as fine line work. */
export const PIXEL = new Set(['pixel', 'pixelscape']);
export const PRINT = new Set(['halftone', 'riso']);
export const PAPER = new Set(['papercut', 'emboss', 'contour']);
export const LINEWORK = new Set(['wire', 'contour', 'spiro', 'moire', 'topo', 'scope', 'turing']);

// ---------------------------------------------------------------- canvas side (native, fast)
/** A copy of a canvas. */
export function snap(src, N) { const [c, x] = canvasOf(N); x.drawImage(src, 0, 0); return c; }
/** A small grid of a canvas as linear floats: { R, c, x, img, f }. */
export function small(src, N, R) {
  R = Math.max(2, Math.min(N, Math.round(R)));
  const [c, x] = canvasOf(R, true);
  x.imageSmoothingEnabled = true; x.imageSmoothingQuality = 'high';
  x.drawImage(src, 0, 0, R, R);
  const img = x.getImageData(0, 0, R, R), d = img.data, f = new Float32Array(R * R * 3);
  for (let i = 0, j = 0; i < d.length; i += 4, j += 3) { f[j] = TOLIN[d[i]]; f[j + 1] = TOLIN[d[i + 1]]; f[j + 2] = TOLIN[d[i + 2]]; }
  return { R, c, x, img, f };
}
/** Write linear floats f (R*R*3, or a given array) back into a small grid's canvas, alpha a (array or 255).
 *  raw: the values are already display values 0..1 (overlays meant for screen or multiply). */
export function putSmall(o, f = o.f, a = null, raw = false) {
  const d = o.img.data, R = o.R;
  for (let y = 0, i = 0, j = 0; y < R; y++) {
    const row = (y & 3) * 4;
    for (let x = 0; x < R; x++, i += 4, j += 3) {
      const t = BAYER[row + (x & 3)] * 0.5 + 0.5;
      for (let c = 0; c < 3; c++) { let v = f[j + c]; v = v <= 0 ? 0 : v >= 1 ? 1 : v; d[i + c] = (raw ? v * 255 : TOSRGB[(v * OUT + 0.5) | 0]) + t; }
      d[i + 3] = a ? a[j / 3] : 255;
    }
  }
  o.x.putImageData(o.img, 0, 0);
  return o.c;
}
/** A small blurred copy of a canvas (gaussian sigma s in cover units, in linear light). */
export function blurSmall(src, N, s, maxR = 256) {
  const o = small(src, N, Math.max(8, Math.min(maxR, 3 / Math.max(1e-4, s))));
  blurGrid(o.f, o.R, s * o.R);
  return putSmall(o);
}
/** A G*G mask canvas: white with alpha fn(x, y) 0..1 at cover coordinates (cell centres on the edges). */
export function maskOf(G, fn) {
  const [c, x] = canvasOf(G);
  const img = x.createImageData(G, G), d = img.data;
  for (let j = 0, i = 0; j < G; j++) for (let k = 0; k < G; k++, i += 4) {
    d[i] = d[i + 1] = d[i + 2] = 255;
    d[i + 3] = clamp(fn(k / (G - 1), j / (G - 1))) * 255 + 0.5;
  }
  x.putImageData(img, 0, 0);
  return c;
}
/** Draw a small canvas over ctx scaled to N, optionally through a mask (also scaled to N). */
export function over(ctx, N, src, { mask = null, alpha = 1, op = 'source-over' } = {}) {
  let layer = src;
  if (mask) {
    const [c, x] = canvasOf(N);
    x.imageSmoothingEnabled = true; x.imageSmoothingQuality = 'low'; // bilinear: the layers are smooth
    x.drawImage(src, 0, 0, N, N);
    x.globalCompositeOperation = 'destination-in';
    x.drawImage(mask, 0, 0, N, N);
    layer = c;
  }
  ctx.save();
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.imageSmoothingEnabled = true; ctx.imageSmoothingQuality = 'low';
  ctx.globalAlpha = alpha; ctx.globalCompositeOperation = op;
  ctx.drawImage(layer, 0, 0, N, N);
  ctx.restore();
}
/** Bilinear RGB read of RGBA bytes at pixel coordinates, edges clamped, into o[k..k+2]. */
export function rgbAt(d, N, x, y, o, k) {
  const M = N - 1.001;
  x = x < 0 ? 0 : x > M ? M : x; y = y < 0 ? 0 : y > M ? M : y;
  const i = x | 0, j = y | 0, u = x - i, v = y - j;
  const a = (j * N + i) * 4, b = a + 4, c = a + N * 4, e = c + 4;
  const w0 = (1 - u) * (1 - v), w1 = u * (1 - v), w2 = (1 - u) * v, w3 = u * v;
  o[k] = d[a] * w0 + d[b] * w1 + d[c] * w2 + d[e] * w3;
  o[k + 1] = d[a + 1] * w0 + d[b + 1] * w1 + d[c + 1] * w2 + d[e + 1] * w3;
  o[k + 2] = d[a + 2] * w0 + d[b + 2] * w1 + d[c + 2] * w2 + d[e + 2] * w3;
}
/** One channel of the same read. */
export function chAt(d, N, x, y, c) {
  const M = N - 1.001;
  x = x < 0 ? 0 : x > M ? M : x; y = y < 0 ? 0 : y > M ? M : y;
  const i = x | 0, j = y | 0, u = x - i, v = y - j;
  const a = (j * N + i) * 4 + c, b = a + 4, cc = a + N * 4, e = cc + 4;
  const t = d[a] + (d[b] - d[a]) * u, s = d[cc] + (d[e] - d[cc]) * u;
  return t + (s - t) * v;
}
/** Fold a coordinate back into 0..N-1 (a mirror at the frame edge). */
export const fold = (x, N) => { const M = N - 1; if (x < 0) x = -x; if (x > M) x = 2 * M - x; if (x < 0) x = -x; return x > M ? M : x; };
/** A smooth field on a (G+1)^2 grid for bilinear lookups: { G, F } and read(F, x, y) at cover coords. */
export function field(G, fn) {
  const F = new Float32Array((G + 1) * (G + 1));
  for (let j = 0; j <= G; j++) for (let i = 0; i <= G; i++) F[j * (G + 1) + i] = fn(i / G, j / G);
  return F;
}
