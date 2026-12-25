// Leak: light that got into the camera. A soft glow, warm or in the palette's accent, entering from
// one edge (or a corner), hottest at one point along it; plus a faint red halation around the
// highlights, the way film scatters bright light back through its base. Screened on over dark
// grounds (light adds, never clips hard); on paper the light shows as a warm tint (multiplied).
import { clamp, perlin } from '../kit.js';
import { small, blurGrid, putSmall, over, luma } from './_optics.js';

function apply(ctx, N, S, amount) {
  const R = S.rnd, V = S.V || {};
  const side = Math.floor(R() * 6); // 0 left 1 right 2 top 3 bottom, 4 and 5 a corner
  const corner = side >= 4 ? [R() < 0.5 ? 0 : 1, R() < 0.5 ? 0 : 1] : null;
  const s0 = 0.2 + 0.6 * R(), reach = 0.15 + 0.12 * amount, ox = R() * 40;
  const warm = R() < 0.45 + 0.4 * clamp(Number.isFinite(V.warm) ? V.warm : 0.5);
  const pc = (c, k) => c.map((v) => Math.min(1, (v / 255) * k));
  const hot = warm ? [1, 0.78, 0.5] : pc(S.pal.acc, 1.25);
  const edge = warm ? [1, 0.36, 0.12] : pc(S.pal.acc2 || S.pal.acc, 1.1);
  const strength = (S.light ? 0.7 : 1.1) * (0.6 + 0.5 * amount);

  // halation first (it reads the picture before the leak lands)
  const G = Math.min(N, 120), h = small(ctx.canvas, N, G);
  for (let k = 0; k < h.R * h.R; k++) { const q = k * 3, w = Math.max(0, luma(h.f, q) - 0.55) / 0.45; h.f[q] = w; h.f[q + 1] = w * 0.3; h.f[q + 2] = w * 0.12; }
  blurGrid(h.f, h.R, h.R * 0.018);
  const ha = (S.light ? 0 : 0.45) * amount;
  for (let k = 0; k < h.f.length; k++) h.f[k] *= ha;
  if (ha > 0) over(ctx, N, putSmall(h, h.f, null, true), { op: 'screen' });

  // the leak itself on a small grid (it is smooth)
  const L = Math.min(N, 96), o = small(ctx.canvas, N, L);
  for (let j = 0; j < L; j++) for (let i = 0; i < L; i++) {
    const x = (i + 0.5) / L, y = (j + 0.5) / L;
    let d, s;
    if (corner) { d = Math.hypot(x - corner[0], y - corner[1]) * 0.8; s = 0; }
    else if (side === 0) { d = x; s = y; } else if (side === 1) { d = 1 - x; s = y; } else if (side === 2) { d = y; s = x; } else { d = 1 - y; s = x; }
    const along = corner ? 1 : Math.exp(-(((s - s0) / 0.3) ** 2)) * 0.9 + 0.1;
    const flick = 0.75 + 0.35 * perlin(ox + s * 2.2, ox * 0.5 + (corner ? Math.atan2(y - corner[1], x - corner[0]) * 1.5 : 0));
    const t = Math.exp(-d / reach) * along * flick;
    const q = (j * L + i) * 3, hh = clamp(t * 1.4);
    for (let k = 0; k < 3; k++) {
      const v = t * (edge[k] + (hot[k] - edge[k]) * hh) * strength;
      // on paper the light shows as a warm stain (a tint), on dark grounds it glows
      o.f[q + k] = S.light ? 1 - t * strength * 0.6 * (1 - (edge[k] + (hot[k] - edge[k]) * hh)) : v;
    }
  }
  over(ctx, N, putSmall(o, o.f, null, true), { op: S.light ? 'multiply' : 'screen' });
}

export default {
  name: 'leak',
  on: 'any',
  vibe: { warm: 0.6, retro: 0.5, sad: 0.3, dreamy: 0.4, organic: 0.2, prior: 0 },
  apply,
};
