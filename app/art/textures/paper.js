// paper: the cover printed into heavy paper. A warm paper tone multiplied in, fibres (long thin
// strands in a few directions plus a soft cloud of pulp), and the picture pressed a little into
// the sheet: its edges catch the light on one side and shade on the other. Light covers only.
import { clamp, mix, perlin, blurred } from '../kit.js';
import { grab, put, snapshot, cellNoise } from './_g6.js';

function apply(ctx, N, S, amt) {
  const { pal } = S;
  const soft = blurred(snapshot(ctx, N), N, 0.006);
  const sd = soft.getContext('2d').getImageData(0, 0, N, N).data;
  const img = grab(ctx, N), d = img.data;
  const seed = S.seed | 0;
  const tint = [mix(255, pal.paper[0], 0.5), mix(255, pal.paper[1], 0.5), mix(255, pal.paper[2], 0.5)];
  const warm = [1, 0.975, 0.93];
  const ang = S.rnd() * Math.PI, ca = Math.cos(ang), sa = Math.sin(ang);
  const depth = 20 + 25 * amt; // relief in levels
  const step = Math.max(1, Math.round(N / 300));
  const L = (o) => 0.2126 * sd[o] + 0.7152 * sd[o + 1] + 0.0722 * sd[o + 2];
  // The sheet itself (fibres and pulp) on a grid of at most 360 across, read back per pixel.
  const M = Math.min(N, 360), sheet = new Float32Array(M * M);
  for (let j = 0; j < M; j++) for (let i = 0; i < M; i++) {
    const x = (i + 0.5) / M, y = (j + 0.5) / M;
    const wx = x + perlin(x * 3 + 5, y * 3) * 0.04, wy = y + perlin(x * 3, y * 3 + 9) * 0.04; // fibres curl a little
    const u = wx * ca + wy * sa, v = -wx * sa + wy * ca;
    const f1 = Math.abs(perlin(u * 5 + 11, v * 130 + (seed % 97)));
    const f2 = Math.abs(perlin(v * 9 - 5, u * 90 + 3));
    const fib = clamp(0.05 - f1) * 14 + clamp(0.035 - f2) * 10;
    const pulp = cellNoise(x, y, 70, seed) - 0.5;
    sheet[j * M + i] = 1 - (0.04 + 0.05 * amt) * pulp - (0.05 + 0.07 * amt) * fib;
  }
  for (let j = 0; j < N; j++) {
    const sj = Math.min(M - 1, Math.floor((j + 0.5) / N * M)) * M;
    for (let i = 0; i < N; i++) {
      const o = (j * N + i) * 4;
      // relief from the softened picture: light from the upper left
      const il = Math.max(0, i - step), ir = Math.min(N - 1, i + step), ju = Math.max(0, j - step), jd = Math.min(N - 1, j + step);
      const gx = L((j * N + ir) * 4) - L((j * N + il) * 4), gy = L((jd * N + i) * 4) - L((ju * N + i) * 4);
      const slope = (gx + gy) / 255 / ((2 * step) / N); // per cover unit, the same at any size
      const relief = clamp(-slope * 0.008, -1, 1) * depth;
      const k = sheet[sj + Math.min(M - 1, Math.floor((i + 0.5) / N * M))];
      for (let c = 0; c < 3; c++) d[o + c] = (d[o + c] * (tint[c] / 255) * warm[c] + relief) * k;
    }
  }
  put(ctx, img);
}

export default { name: 'paper', on: 'light', apply };
