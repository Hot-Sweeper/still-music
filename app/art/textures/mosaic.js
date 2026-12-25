// mosaic: the cover laid in tiles. Voronoi tiles on a jittered grid (a fixed number across), each
// the mean colour of the picture under it with a little glaze variation and a soft bevel, set in
// thin grout (dark on dark covers, pale on light ones).
import { clamp, mix, mixc } from '../kit.js';
import { grab, put, hash2 } from './_g6.js';

function apply(ctx, N, S, amt) {
  const { pal, light } = S;
  const G = Math.round(34 - 12 * amt); // tiles across
  const seed = S.seed | 0, jit = 0.75;
  const px = (i, j) => [(i + 0.5 + (hash2(i, j, seed) - 0.5) * jit) / G, (j + 0.5 + (hash2(i, j, seed + 1) - 0.5) * jit) / G];
  const img = grab(ctx, N), d = img.data;
  const T = G + 2, sum = new Float64Array(T * T * 4);
  const SX = new Float32Array(T * T), SY = new Float32Array(T * T);
  for (let b = 0; b < T; b++) for (let a = 0; a < T; a++) { const [sx, sy] = px(a - 1, b - 1); SX[b * T + a] = sx; SY[b * T + a] = sy; }
  const id = new Int32Array(N * N), edge = new Float32Array(N * N), cdist = new Float32Array(N * N);
  // pass 1: nearest two sites, tile id, accumulate the mean colour
  for (let j = 0; j < N; j++) {
    const y = (j + 0.5) / N, cj = Math.floor(y * G);
    for (let i = 0; i < N; i++) {
      const x = (i + 0.5) / N, ci = Math.floor(x * G);
      let d1 = Infinity, d2 = Infinity, best = 0;
      for (let b = -1; b <= 1; b++) for (let a = -1; a <= 1; a++) {
        const t = (cj + b + 1) * T + (ci + a + 1);
        const dx = x - SX[t], dy = y - SY[t], dd = dx * dx + dy * dy;
        if (dd < d1) { d2 = d1; d1 = dd; best = t; } else if (dd < d2) d2 = dd;
      }
      const k = j * N + i;
      id[k] = best;
      edge[k] = (Math.sqrt(d2) - Math.sqrt(d1)) * G; // 0 on the border, in tile units
      cdist[k] = Math.sqrt(d1) * G;
      const o = k * 4, s = best * 4;
      sum[s] += d[o]; sum[s + 1] += d[o + 1]; sum[s + 2] += d[o + 2]; sum[s + 3]++;
    }
  }
  const grout = light ? mixc(pal.paper, pal.c[3], 0.25) : mixc(pal.c[0], [0, 0, 0], 0.4);
  const gw = 0.07, aa = G / N * 1.2; // grout half width and edge softness, tile units
  for (let k = 0; k < N * N; k++) {
    const s = id[k] * 4, n = sum[s + 3] || 1, o = k * 4;
    const glaze = 1 + (hash2(id[k], 7, seed) - 0.5) * 0.12 * amt;
    const bevel = 1 + 0.1 * clamp(1 - cdist[k] * 1.4) - 0.1 * clamp(1 - edge[k] / 0.25);
    const t = clamp((edge[k] - gw) / aa + 0.5);
    const blend = 0.55 + 0.45 * amt;
    for (let c = 0; c < 3; c++) {
      const tile = clamp((sum[s + c] / n) * glaze * bevel, 0, 255);
      d[o + c] = mix(d[o + c], mix(grout[c], tile, t), blend);
    }
  }
  put(ctx, img);
}

export default { name: 'mosaic', on: 'any', apply };
