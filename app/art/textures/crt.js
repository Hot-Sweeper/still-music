// crt: the cover on a tube. Barrel curvature with dark rounded corners, scanlines, an aperture
// grille (red, green and blue stripes) where the cover is big enough to show it, and the glow of
// the phosphor bleeding past the lines. Dark covers only.
import { clamp, mix, blurred } from '../kit.js';
import { grab, put, sample, snapshot, device } from './_g6.js';

function apply(ctx, N, S, amt) {
  const img = grab(ctx, N), d = img.data;
  const src = new Uint8ClampedArray(d);
  const lines = 150; // scanlines across the cover
  const lp = N / lines; // pixels per line
  const scanK = clamp((lp - 0.8) / 1.6) * (0.35 + 0.3 * amt); // invisible below a pixel a line
  const cols = 210, cp = N / cols, maskK = clamp((cp - 1.2) / 1.5) * 0.35;
  const k = 0.06 + 0.08 * amt; // curvature
  const out = [0, 0, 0];
  for (let j = 0; j < N; j++) {
    const v = (j + 0.5) / N * 2 - 1;
    for (let i = 0; i < N; i++) {
      const u = (i + 0.5) / N * 2 - 1;
      const r2 = u * u + v * v;
      const f = 1 + k * r2;
      const su = u * f * (1 - k * 0.5), sv = v * f * (1 - k * 0.5);
      const o = (j * N + i) * 4;
      // the rounded screen edge
      const ex = Math.max(0, Math.abs(su) - 0.86) / 0.14, ey = Math.max(0, Math.abs(sv) - 0.86) / 0.14;
      const edge = clamp(1 - Math.pow(ex * ex + ey * ey, 0.5));
      if (edge <= 0) { d[o] = d[o + 1] = d[o + 2] = 4; continue; }
      sample(src, N, (su + 1) * 0.5 * N - 0.5, (sv + 1) * 0.5 * N - 0.5, out);
      // scanline: the beam is brightest mid line
      const sy = (sv + 1) * 0.5 * lines;
      const ph = sy - Math.floor(sy) - 0.5;
      const beam = 1 - scanK * (1 - Math.cos(ph * Math.PI * 2)) * 0.5 * (1.4 - (out[0] + out[1] + out[2]) / 765);
      // aperture grille
      const col = Math.floor((su + 1) * 0.5 * cols) % 3;
      const m0 = col === 0 ? 1 : 1 - maskK, m1 = col === 1 ? 1 : 1 - maskK, m2 = col === 2 ? 1 : 1 - maskK;
      const shade = beam * edge * (1 - 0.25 * r2 * amt) * 1.06;
      d[o] = out[0] * m0 * shade; d[o + 1] = out[1] * m1 * shade; d[o + 2] = out[2] * m2 * shade;
    }
  }
  put(ctx, img);
  // phosphor glow
  device(ctx, () => {
    const b = blurred(snapshot(ctx, N), N, 0.02);
    ctx.globalCompositeOperation = 'lighter';
    ctx.globalAlpha = 0.18 + 0.2 * amt;
    ctx.drawImage(b, 0, 0);
  });
}

export default { name: 'crt', on: 'dark', apply };
