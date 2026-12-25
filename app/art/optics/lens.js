// Lens: the picture through a simple wide lens. Barrel (the middle swells) or pincushion (the
// corners stretch) distortion around the centre, chromatic aberration that grows toward the edges
// (red and blue focus at slightly different radii), and a little softness in the far corners.
import { smooth } from '../kit.js';
import { blurSmall, maskOf, over, chAt, PIXEL, PRINT } from './_optics.js';

function apply(ctx, N, S, amount) {
  const R = S.rnd;
  const barrel = R() < 0.72;
  const k = barrel ? 0.16 + 0.22 * amount : -(0.1 + 0.12 * amount);
  const norm = barrel ? 1 / (1 + k * 0.5) : 1; // barrel keeps the corners on the corners
  const ca = (0.006 + 0.012 * amount) * (R() < 0.5 ? 1 : -1) * 2;
  const src = ctx.getImageData(0, 0, N, N), d = src.data;
  const img = ctx.createImageData(N, N), o = img.data;
  const inv = 1 / N, h = N / 2;
  for (let y = 0, i = 0; y < N; y++) {
    const dy = (y + 0.5) * inv - 0.5;
    for (let x = 0; x < N; x++, i += 4) {
      const dx = (x + 0.5) * inv - 0.5, r2 = dx * dx + dy * dy, m = (1 + k * r2) * norm;
      const mr = m * (1 - ca * r2), mb = m * (1 + ca * r2);
      o[i] = chAt(d, N, h + dx * mr * N - 0.5, h + dy * mr * N - 0.5, 0) + 0.5;
      o[i + 1] = chAt(d, N, h + dx * m * N - 0.5, h + dy * m * N - 0.5, 1) + 0.5;
      o[i + 2] = chAt(d, N, h + dx * mb * N - 0.5, h + dy * mb * N - 0.5, 2) + 0.5;
      o[i + 3] = 255;
    }
  }
  ctx.putImageData(img, 0, 0);
  // the corners go a little soft
  const soft = blurSmall(ctx.canvas, N, 0.004 + 0.004 * amount);
  const e = 0.35 + 0.4 * amount;
  over(ctx, N, soft, { mask: maskOf(48, (x, y) => smooth(0.12, 0.5, (x - 0.5) ** 2 + (y - 0.5) ** 2) * e) });
}

export default {
  name: 'lens',
  on: 'any',
  vibe: { lux: 0.4, digital: 0.3, retro: 0.3, urban: 0.3, dreamy: 0.2, prior: 0.02 },
  fits: (info) => !PIXEL.has(info.family) && !PRINT.has(info.family),
  apply,
};
