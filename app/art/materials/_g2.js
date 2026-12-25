// Helpers shared by the printed and cut materials (facets, halftone, riso, papercut, emboss).
import { clamp } from '../kit.js';

/** The form's signed distance on an R x R grid (cell centres), with its piece index. */
export function distGrid(form, R) {
  const D = new Float32Array(R * R), P = new Uint8Array(R * R);
  for (let j = 0; j < R; j++) for (let i = 0; i < R; i++) {
    const [d, p] = form.dp((i + 0.5) / R, (j + 0.5) / R);
    D[j * R + i] = d; P[j * R + i] = p;
  }
  return { R, D, P };
}

/** Bilinear read of a grid at (x, y) in cover units (clamped at the edges). */
export function sample(A, R, x, y) {
  const fx = clamp(x * R - 0.5, 0, R - 1.001), fy = clamp(y * R - 0.5, 0, R - 1.001);
  const i = fx | 0, j = fy | 0, u = fx - i, v = fy - j, k = j * R + i;
  const a = A[k], b = A[k + 1], c = A[k + R], d = A[k + R + 1];
  return a + (b - a) * u + (c - a) * v + (a - b - c + d) * u * v;
}

/** Light intensity 0..1 for a normal under the cover's light mood (wrapped, with fill and rim). */
export function shade(nx, ny, nz, Li, hard = 0.5) {
  const L = Li?.L || [-0.45, -0.55, 0.7];
  const ndl = nx * L[0] + ny * L[1] + nz * L[2];
  const wrap = (Li?.soft ?? 0.5) * (1 - hard);
  let I = clamp((ndl + wrap) / (1 + wrap));
  I = (Li?.fill ?? 0.25) + (1 - (Li?.fill ?? 0.25)) * I;
  if (Li?.L2) I = Math.max(I, 0.8 * clamp(nx * Li.L2[0] + ny * Li.L2[1] + nz * Li.L2[2]));
  return clamp(I);
}

/** A small integer hash of two ints, 0..1 (grain that does not depend on drawing order). */
export function hash2(x, y) {
  let h = Math.imul(x | 0, 374761393) + Math.imul(y | 0, 668265263);
  h = Math.imul(h ^ (h >>> 13), 1274126177);
  return ((h ^ (h >>> 16)) >>> 0) / 4294967296;
}

/** Light direction in the picture plane, normalised (where shadows fall away from). */
export function lightXY(Li) {
  const L = Li?.L || [-0.45, -0.55, 0.7];
  const n = Math.hypot(L[0], L[1]) || 1;
  return [L[0] / n, L[1] / n];
}
