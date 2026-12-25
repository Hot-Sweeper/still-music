// Heat haze: air rising from a warm ground bends the light. A smooth, vertically stretched
// displacement field (low frequency noise drifting upward), strongest where the heat is, with a
// little shimmer blur there. Mild: edges ripple, shapes stay.
import { clamp, smooth, perlin } from '../kit.js';
import { blurSmall, maskOf, over, rgbAt, field, PIXEL, PRINT } from './_optics.js';

const num = (v, d) => (Number.isFinite(v) ? v : d);

function apply(ctx, N, S, amount) {
  const R = S.rnd, c = S.comp || {};
  const ox = R() * 50, oy = R() * 50;
  const mode = R();
  let mask;
  if (mode < 0.5) {
    // from the ground (or the horizon) up
    const g = clamp(Number.isFinite(c.horizon) ? c.horizon + 0.15 : 0.75 + 0.1 * R(), 0.55, 0.95);
    mask = (x, y) => smooth(g - 0.65, g + 0.05, y);
  } else if (mode < 0.8) {
    // a column of rising heat over the subject
    const cx = clamp(num(c.x, 0.5), 0.3, 0.7), w = 0.22 + 0.12 * R();
    mask = (x, y) => Math.exp(-(((x - cx) / w) ** 2)) * (0.45 + 0.55 * smooth(0, 1, y));
  } else {
    mask = (x, y) => 0.55 + 0.25 * smooth(0, 1, y); // a veil over the whole frame
  }
  // displacement on a coarse grid (cover units): tall thin ripples, drifting with height
  const G = 64, A = 0.012 + 0.02 * amount;
  const DX = field(G, (x, y) => A * mask(x, y) * (perlin(ox + x * 7, oy + y * 2.2 + 0.6 * perlin(ox + x * 2, oy + y * 2)) + 0.45 * perlin(ox + 31 + x * 15, oy + y * 4.5)));
  const DY = field(G, (x, y) => A * 0.45 * mask(x, y) * perlin(ox + 17 + x * 4, oy + y * 3));
  const src = ctx.getImageData(0, 0, N, N), d = src.data;
  const img = ctx.createImageData(N, N), o = img.data, t = [0, 0, 0];
  const G1 = G + 1;
  for (let y = 0, i = 0; y < N; y++) {
    const gy = ((y + 0.5) / N) * G, jy = Math.min(G - 1, gy | 0), vy = gy - jy;
    for (let x = 0; x < N; x++, i += 4) {
      const gx = ((x + 0.5) / N) * G, ix = Math.min(G - 1, gx | 0), vx = gx - ix, p = jy * G1 + ix;
      const a0 = DX[p] + (DX[p + 1] - DX[p]) * vx, a1 = DX[p + G1] + (DX[p + G1 + 1] - DX[p + G1]) * vx;
      const b0 = DY[p] + (DY[p + 1] - DY[p]) * vx, b1 = DY[p + G1] + (DY[p + G1 + 1] - DY[p + G1]) * vx;
      rgbAt(d, N, x + (a0 + (a1 - a0) * vy) * N, y + (b0 + (b1 - b0) * vy) * N, t, 0);
      o[i] = t[0] + 0.5; o[i + 1] = t[1] + 0.5; o[i + 2] = t[2] + 0.5; o[i + 3] = 255;
    }
  }
  ctx.putImageData(img, 0, 0);
  // shimmer where the heat is strongest
  over(ctx, N, blurSmall(ctx.canvas, N, 0.003 + 0.004 * amount), { mask: maskOf(48, (x, y) => mask(x, y) * (0.25 + 0.35 * amount)) });
}

export default {
  name: 'heat',
  on: 'any',
  vibe: { warm: 0.7, organic: 0.5, sad: 0.3, dreamy: 0.3, calm: 0.1, prior: 0 },
  fits: (info) => !PIXEL.has(info.family) && !PRINT.has(info.family),
  apply,
};
