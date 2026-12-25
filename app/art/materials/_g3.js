// Helpers shared by the contour, stained, pixel and wire materials.
import { clamp, lightFrom } from '../kit.js';

/** The form's signed distance on an R x R grid (cell centres), and how deep its inside goes. */
export function distGrid(form, R) {
  const D = new Float32Array(R * R);
  let maxIn = 0;
  for (let j = 0; j < R; j++) for (let i = 0; i < R; i++) {
    const d = form.d((i + 0.5) / R, (j + 0.5) / R);
    D[j * R + i] = d;
    if (-d > maxIn) maxIn = -d;
  }
  return { D, R, maxIn: Math.max(maxIn, 1e-3) };
}

/** Bilinear read of a grid at cover position (x, y), cell centres at (i + .5) / R. */
export function bilerp(A, R, x, y) {
  const fx = clamp(x * R - 0.5, 0, R - 1.001), fy = clamp(y * R - 0.5, 0, R - 1.001);
  const i = fx | 0, j = fy | 0, u = fx - i, v = fy - j, k = j * R + i;
  const a = A[k], b = A[k + 1], c = A[k + R], d = A[k + R + 1];
  return a + (b - a) * u + (c - a) * v + (a - b - c + d) * u * v;
}

/** The light of the cover (a soft key from the upper left when none is given). */
export const keyLight = (S) => S.lightInfo || { mood: 'soft', L: lightFrom(-Math.PI * 0.75, 0.6), rim: 0.25, soft: 0.8, fill: 0.3 };

/** Whether the ground already drawn is light (a few samples of its luminance), whatever S.light says. */
export function groundIsLight(ctx, N) {
  let s = 0, n = 0;
  for (const [x, y] of [[0.08, 0.08], [0.92, 0.08], [0.08, 0.92], [0.92, 0.92], [0.5, 0.04], [0.5, 0.96], [0.04, 0.5], [0.96, 0.5]]) {
    const p = ctx.getImageData(Math.min(N - 1, Math.floor(x * N)), Math.min(N - 1, Math.floor(y * N)), 1, 1).data;
    s += (0.2126 * p[0] + 0.7152 * p[1] + 0.0722 * p[2]) / 255; n++;
  }
  return s / n > 0.5;
}
