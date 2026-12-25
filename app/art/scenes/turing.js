// turing: a reaction diffusion look. Plane waves of one wavelength summed (kit.waves), warped a
// little, then thresholded: a labyrinth near zero, spots far from it. A third tone marks the
// cores, a faint relief lights one side of each ridge. Centred and thirds grow as a colony that
// breaks into spots at its rim; bleed fills the square with a pattern whose scale drifts.
import { clamp, mix, sig, fbm, mulberry, TAU, pixelPass, mixc, mixLab } from '../kit.js';
import { inks, put, pass, grid, bilinear } from './_g5.js';

function draw(ctx, N, S) {
  const { z, V, pal, light, comp, rnd, seed } = S;
  const I = inks(S);
  const periods = 7 + 7 * clamp(0.3 * V.T + 0.4 * V.chaos + 0.3 * V.digital + 0.2 * V.Pu + 0.2 * sig(z[9]) - 0.3 * V.calm);
  const f = periods * TAU;
  const mode = V.organic + V.calm * 0.5 > V.happy + V.digital * 0.6 ? (rnd() < 0.75 ? 'maze' : 'spots') : rnd() < 0.65 ? 'spots' : rnd() < 0.5 ? 'maze' : 'holes';
  // Waves: many directions for a labyrinth (read by its phase, so stripes keep one width), three
  // at 120 degrees for a hexagonal field of spots (with a weak fourth for defects).
  const R0 = mulberry((seed ^ 0x7a11) >>> 0);
  const a0 = R0() * TAU;
  const dirs = mode === 'maze'
    ? Array.from({ length: 13 }, (_, i) => [a0 + (i / 13) * Math.PI + R0() * 0.2, R0() * TAU, 1])
    : [[a0, R0() * TAU, 1], [a0 + TAU / 3, R0() * TAU, 1], [a0 + 2 * TAU / 3, R0() * TAU, 1], [a0 + 0.5 + R0(), R0() * TAU, 0.35]];
  const D = dirs.map(([a, ph, w]) => [Math.cos(a), Math.sin(a), ph, w]);
  const fx = 1.2 + 0.8 * R0(), fa = 1.6 + 1.6 * R0(), fo = R0() * 30;
  const W = (x, y, ff, bend) => {
    if (mode === 'maze') {
      // flowing stripes of one width (a fingerprint): one wave whose phase is bent by noise
      const u = x * D[0][0] + y * D[0][1];
      return Math.cos(u * ff + (bend - 0.5) * fa * ff * 0.32 + D[0][2]);
    }
    let I = 0, Q = 0;
    for (const [cx, cy, ph, w] of D) { const t = (x * cx + y * cy) * ff + ph; I += w * Math.cos(t); Q += w * Math.sin(t); }
    return mode === 'maze' ? I / (Math.hypot(I, Q) + 0.15) : I / 1.6;
  };
  const th0 = mode === 'maze' ? 0.15 * Math.tanh(z[10]) : mode === 'spots' ? 0.55 + 0.3 * rnd() : -0.55 - 0.3 * rnd();
  const masked = comp.kind === 'centre' || comp.kind === 'thirds';
  const cx = comp.x, cy = comp.y, rad = comp.kind === 'thirds' ? 0.34 : 0.42;
  const wa = 0.04 + 0.08 * V.organic + 0.03 * sig(z[11]);
  const ox = z[12] * 3 + 7, oy = z[13] * 3 + 3;
  const bg = light ? pal.paper : pal.c[0];
  const main = light ? (rnd() < 0.5 ? pal.ink : pal.c[2]) : mixc(pal.c[3], pal.c[2], 0.3 * rnd());
  const core = light ? pal.acc : pal.acc;
  const halo = light ? mixLab(pal.paper, pal.c[3], 0.4) : mixc(pal.c[1], pal.c[0], 0.2);
  // slow fields on a coarse grid (smooth, so a bilinear read is exact enough and cheap)
  const CW = 161;
  const wk = mode === 'maze' ? 6 : 2.5;
  const WX = grid(CW, (x, y) => (fbm(x * 2 + ox, y * 2 + oy, 2) - 0.5) * wa * wk);
  const WY = grid(CW, (x, y) => (fbm(x * 2 + oy, y * 2 - ox, 2) - 0.5) * wa * wk);
  const DR = grid(CW, (x, y) => (masked ? 1 : mode === 'maze' ? 0.8 + 0.4 * fbm(x * 1.3 + 40, y * 1.3, 2) : 0.92 + 0.16 * fbm(x * 1.3 + 40, y * 1.3, 2)));
  const BE = mode === 'maze' ? grid(CW, (x, y) => fbm(x * fx + fo, y * fx - fo, 3)) : null;
  const thOut = th0 + (mode === 'holes' ? 0.8 : 0.5);
  pass(ctx, N, (d, R) => {
    const Wd = R + 1, G = new Float32Array(Wd * Wd), Th = new Float32Array(Wd * Wd);
    for (let j = 0; j < Wd; j++) for (let i = 0; i < Wd; i++) {
      const x = i / R, y = j / R;
      const wx = bilinear(WX, CW, x, y), wy = bilinear(WY, CW, x, y);
      G[j * Wd + i] = W(x + wx, y + wy, f * bilinear(DR, CW, x, y), mode === 'maze' ? bilinear(BE, CW, x, y) : 0);
      let th = th0;
      if (masked) {
        // the colony's heart is dense; toward the edges of the frame it thins (never empty)
        const r = Math.hypot(x - cx, y - cy) / rad;
        th = mix(th0, thOut, clamp((r - 0.5) / 0.9) ** 1.2);
      }
      Th[j * Wd + i] = th;
    }
    for (let j = 0; j < R; j++) for (let i = 0; i < R; i++) {
      const k = j * Wd + i;
      const a = G[k], b = G[k + 1], c = G[k + Wd], e = G[k + Wd + 1];
      const v = (a + b + c + e) / 4, th = (Th[k] + Th[k + 1] + Th[k + Wd] + Th[k + Wd + 1]) / 4;
      const gx = (b + e - a - c) / 2, gy = (c + e - a - b) / 2, g = Math.hypot(gx, gy) + 1e-6;
      const on = clamp(0.5 + (v - th) / g);
      const inner = clamp(0.5 + (v - Math.max(th, 0) - (mode === 'maze' ? 0.75 : 0.6)) / g);
      let col = bg;
      if (masked && !light) col = mixc(halo, bg, clamp(Math.hypot((i + 0.5) / R - cx, (j + 0.5) / R - cy) / (rad * 1.4)));
      let m = mixc(main, core, inner * 0.9);
      // relief: the side of each ridge facing up and left is lit
      const lit = clamp((-gx - gy) / (g * 1.6) * 0.5 + 0.5);
      m = mixc(m, light ? pal.paper : pal.c[4], (lit - 0.5) * (light ? 0.12 : 0.3) * clamp(g * R / f * 2));
      put(d, (j * R + i) * 4, mixc(col, m, on));
    }
  }, N > 400 ? 0.72 : 1, 128); // large covers: the smooth pattern scales up cleanly
}

export default { name: 'turing', ground: 'any', comps: ['centre', 'thirds', 'bleed', 'framed', 'symmetric'], draw };
