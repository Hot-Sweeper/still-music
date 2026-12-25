// vhs: the cover played from a worn tape. Colour bleeds to the right of every edge (chroma is
// blurred and late against the brightness), rows wobble sideways a little, a tracking band near
// the bottom tears the rows apart with noise, a few bright noise lines streak across, and the
// blacks lift to the tape's grey blue. Dark covers only.
import { clamp, mix, perlin } from '../kit.js';
import { grab, put, hash2 } from './_g6.js';

function apply(ctx, N, S, amt) {
  const R = S.rnd;
  const seed = S.seed | 0;
  const img = grab(ctx, N), d = img.data;
  const src = new Uint8ClampedArray(d);
  // Split into luma and chroma (YIQ), chroma blurred along the row and shifted right.
  const Y = new Float32Array(N * N), I = new Float32Array(N * N), Q = new Float32Array(N * N);
  for (let k = 0, o = 0; k < N * N; k++, o += 4) {
    const r = src[o], g = src[o + 1], b = src[o + 2];
    Y[k] = 0.299 * r + 0.587 * g + 0.114 * b;
    I[k] = 0.596 * r - 0.274 * g - 0.322 * b;
    Q[k] = 0.211 * r - 0.523 * g + 0.312 * b;
  }
  const lag = Math.max(1, Math.round((0.008 + 0.01 * amt) * N)), span = Math.max(1, Math.round(0.018 * N));
  const band = 0.8 + 0.12 * R(), bandH = 0.035 + 0.04 * amt; // tracking band, cover units
  const streaks = [];
  for (let s = 0; s < 3 + Math.round(4 * amt); s++) streaks.push([R(), 0.002 + 0.004 * R(), 0.2 + 0.6 * R()]);
  const wob = 0.004 + 0.006 * amt, ph = R() * 10;
  const ci = new Float32Array(N), cq = new Float32Array(N);
  for (let j = 0; j < N; j++) {
    const y = (j + 0.5) / N;
    // row offset: slow wobble, plus a tear inside the tracking band
    const inBand = clamp(1 - Math.abs(y - band) / bandH);
    let off = perlin(y * 6 + ph, 1.3) * wob * N + inBand * inBand * (hash2(Math.floor(y * 240), 3, seed) - 0.3) * 0.08 * N;
    off = Math.round(off);
    // running mean of chroma for this row (box blur), sampled `lag` pixels to the left
    let si = 0, sq = 0;
    const row = j * N;
    for (let i = 0; i < N; i++) {
      si += I[row + i]; sq += Q[row + i];
      if (i >= span) { si -= I[row + i - span]; sq -= Q[row + i - span]; }
      const n = Math.min(i + 1, span);
      ci[i] = si / n; cq[i] = sq / n;
    }
    for (let i = 0; i < N; i++) {
      const sx = clamp(i - off, 0, N - 1);
      const cx = clamp(sx - lag, 0, N - 1);
      let yy = Y[row + sx], ii = ci[cx] * 1.15, qq = cq[cx] * 1.15;
      // noise in the band and along a few streaks
      const n = hash2(Math.floor((i + 0.5) / N * 360), Math.floor(y * 360), seed + 5);
      yy += inBand * (n - 0.5) * 90 * amt;
      for (const [sy, sh, st] of streaks) { const dy = Math.abs(y - sy); if (dy < sh && n > 1 - st) yy += 120 * (1 - dy / sh) * n; }
      yy = 14 + yy * (1 - 14 / 255); // lifted blacks
      const o = (row + i) * 4;
      d[o] = yy + 0.956 * ii + 0.621 * qq;
      d[o + 1] = yy - 0.272 * ii - 0.647 * qq;
      d[o + 2] = yy - 1.106 * ii + 1.703 * qq + 6;
    }
  }
  put(ctx, img);
}

export default { name: 'vhs', on: 'dark', apply };
