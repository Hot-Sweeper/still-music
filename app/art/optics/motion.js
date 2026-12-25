// Motion: the camera drifted while the shutter was open. A short linear sweep (mostly sideways) or a
// gentle radial zoom from the subject. Subtle: the picture keeps its shapes under a faint one sided
// trail (at most about 3 % of the frame), and mainly its brightest parts streak. Length by tempo.
import { clamp, smooth, canvasOf } from '../kit.js';
import { small, putSmall, over, maskOf, luma, PIXEL, PRINT, LINEWORK } from './_optics.js';

const CRISP = new Set(['blocks', 'risegrid', 'origami', 'papercut', 'emboss', 'bauhaus', 'cells']);

function apply(ctx, N, S, amount) {
  const R = S.rnd, c = S.comp || {}, V = S.V || {};
  const T = Number.isFinite(V.T) ? V.T : 0.5, E = Number.isFinite(V.E) ? V.E : 0.5;
  const len = (0.012 + 0.018 * clamp(0.7 * T + 0.3 * E)) * (0.7 + 0.3 * amount); // <= 0.03
  const radial = R() < 0.25;
  const fx = clamp(Number.isFinite(c.x) ? c.x : 0.5, 0.3, 0.7), fy = clamp(Number.isFinite(c.y) ? c.y : 0.5, 0.3, 0.7);
  let ang = R() < 0.7 ? (R() - 0.5) * 0.5 + (R() < 0.5 ? 0 : Math.PI) : (R() < 0.5 ? 1 : -1) * (Math.PI / 4 + (R() - 0.5) * 0.3);
  if (c.kind === 'symmetric') ang = Math.PI / 2;
  const ux = Math.cos(ang), uy = Math.sin(ang);
  const G = Math.min(N, 200), o = small(ctx.canvas, N, G), g = o.f;
  // highlights: what stands above the bright end streaks
  const ls = []; for (let k = 0; k < G * G; k += 5) ls.push(luma(g, k * 3)); ls.sort((a, b) => a - b);
  const hiT = Math.max(0.3, ls[Math.floor(ls.length * 0.92)] || 0.5);
  const H = new Float32Array(G * G * 3);
  for (let k = 0; k < G * G; k++) { const q = k * 3, w = smooth(hiT, Math.min(1, hiT + 0.25), luma(g, q)); H[q] = g[q] * w; H[q + 1] = g[q + 1] * w; H[q + 2] = g[q + 2] * w; }
  const K = 12, wts = []; let ws = 0;
  for (let t = 0; t < K; t++) { const w = Math.pow(1 - t / K, 1.2); wts.push(w); ws += w; }
  const M = new Float32Array(G * G * 3), HS = new Float32Array(G * G * 3), acc = [0, 0, 0], acH = [0, 0, 0];
  const samp = (F, x, y, out, w) => {
    x = x < 0 ? 0 : x > G - 1.001 ? G - 1.001 : x; y = y < 0 ? 0 : y > G - 1.001 ? G - 1.001 : y;
    const i = x | 0, j = y | 0, a = x - i, b = y - j, p = (j * G + i) * 3, p2 = p + G * 3;
    for (let q = 0; q < 3; q++) out[q] += w * ((F[p + q] * (1 - a) + F[p + 3 + q] * a) * (1 - b) + (F[p2 + q] * (1 - a) + F[p2 + 3 + q] * a) * b);
  };
  for (let y = 0; y < G; y++) for (let x = 0; x < G; x++) {
    acc[0] = acc[1] = acc[2] = acH[0] = acH[1] = acH[2] = 0;
    let dx, dy;
    if (radial) { const px = (x + 0.5) / G - fx, py = (y + 0.5) / G - fy; dx = px * len * 3; dy = py * len * 3; }
    else { dx = ux * len; dy = uy * len; }
    for (let t = 0; t < K; t++) {
      const tt = t / (K - 1);
      samp(g, x - dx * tt * G, y - dy * tt * G, acc, wts[t]);
      samp(H, x - dx * tt * G * 2, y - dy * tt * G * 2, acH, wts[t]);
    }
    const q = (y * G + x) * 3;
    for (let k = 0; k < 3; k++) { M[q + k] = acc[k] / ws; HS[q + k] = acH[k] / ws; }
  }
  const mix0 = 0.35 + 0.2 * amount;
  const mask = radial ? maskOf(48, (x, y) => mix0 * smooth(0.05, 0.45, Math.hypot(x - fx, y - fy))) : null;
  over(ctx, N, putSmall(o, M), mask ? { mask } : { alpha: mix0 });
  const hs = new Float32Array(HS.length);
  const hg = 0.6 + 0.5 * amount;
  for (let k = 0; k < HS.length; k++) hs[k] = HS[k] * hg;
  const [hc, hx] = canvasOf(G, true);
  const ho = { R: G, c: hc, x: hx, img: hx.createImageData(G, G) };
  over(ctx, N, putSmall(ho, hs), mask ? { mask, op: 'screen' } : { op: 'screen', alpha: 0.9 });
}

export default {
  name: 'motion',
  on: 'any',
  vibe: { E: 0.5, T: 0.7, aggr: 0.3, urban: 0.3, chaos: 0.2, calm: -0.3, prior: -0.06 },
  // fine line work, print, pixel art and crisp geometry turn to mush when streaked
  fits: (info) => !PIXEL.has(info.family) && !PRINT.has(info.family) && !LINEWORK.has(info.family) && !CRISP.has(info.family),
  apply,
};
