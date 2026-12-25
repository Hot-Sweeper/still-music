// print: a risograph pass. The picture is posterised to three inks of the palette (a dark ink, a
// mid ink, the paper) with stochastic grain in the flats, a bright accent ink printed where the
// picture is most colourful on its own plate, a little out of register, and paper showing
// through where the drum ran dry.
import { clamp, mix, mixLab } from '../kit.js';
import { grab, put, hash2, cellNoise } from './_g6.js';

function apply(ctx, N, S, amt) {
  const { pal, light } = S;
  if (!light) return; // a print is ink on paper: light grounds only (secondary, quiet)
  const paper = light ? pal.paper : mixLab(pal.c[0], pal.c[1], 0.5);
  const inks = light ? [pal.ink, pal.c[2], paper] : [pal.c[0], pal.c[2], pal.c[3]];
  const accent = pal.acc;
  const img = grab(ctx, N), d = img.data;
  const src = new Uint8ClampedArray(d);
  const seed = S.seed | 0;
  // Misregistration of the accent plate: a small shift in cover units.
  const ma = S.rnd() * Math.PI * 2, mr = 0.004 + 0.003 * amt;
  const mx = Math.round(Math.cos(ma) * mr * N), my = Math.round(Math.sin(ma) * mr * N);
  const cells = 300, blend = 0.35 + 0.3 * amt;
  // Thresholds from the picture's own tones, so all three inks are used on dark and light covers.
  const ls = [];
  for (let o = 0; o < src.length; o += 4 * 7) ls.push((0.2126 * src[o] + 0.7152 * src[o + 1] + 0.0722 * src[o + 2]) / 255);
  ls.sort((a, b) => a - b);
  const q = (p) => ls[Math.min(ls.length - 1, Math.floor(p * ls.length))];
  let t1 = light ? q(0.12) : q(0.62) + 0.05, t2 = light ? q(0.4) : q(0.9) + 0.03;
  t1 = clamp(t1, 0.08, light ? 0.5 : 0.35); t2 = clamp(Math.max(t2, t1 + 0.12), 0.2, 0.8);
  // the paper itself never takes ink: keep the top threshold well under its tone
  if (light) { const Lp = (0.2126 * paper[0] + 0.7152 * paper[1] + 0.0722 * paper[2]) / 255; t2 = Math.min(t2, Lp - 0.16); t1 = Math.min(t1, t2 - 0.12); }
  const gamp = light ? 0.14 : 0.1;
  // Chroma per pixel for the accent plate.
  const chroma = new Float32Array(N * N);
  for (let k = 0, o = 0; k < N * N; k++, o += 4) {
    const r = src[o], g = src[o + 1], b = src[o + 2];
    const mx3 = Math.max(r, g, b), mn = Math.min(r, g, b);
    chroma[k] = (mx3 - mn) / 255 * (mx3 / 255);
  }
  for (let j = 0; j < N; j++) {
    const y = (j + 0.5) / N;
    for (let i = 0; i < N; i++) {
      const k = j * N + i, o = k * 4, x = (i + 0.5) / N;
      const ci = Math.floor(x * cells), cj = Math.floor(y * cells);
      const grain = hash2(ci, cj, seed) - 0.5;
      const clump = cellNoise(x, y, 60, seed + 7) - 0.5;
      const L = (0.2126 * src[o] + 0.7152 * src[o + 1] + 0.0722 * src[o + 2]) / 255;
      const v = L + grain * gamp + clump * 0.1;
      const ink = v < t1 ? inks[0] : v < t2 ? inks[1] : inks[2];
      let r = ink[0], g = ink[1], b = ink[2];
      // the accent plate, out of register
      const si = clamp(i - mx, 0, N - 1), sj = clamp(j - my, 0, N - 1);
      const ca = chroma[sj * N + si] * 1.6 + grain * 0.35;
      if (ca > 0.45) {
        const a = clamp((ca - 0.45) * 4) * 0.85;
        if (light) { r = r * mix(1, accent[0] / 255, a); g = g * mix(1, accent[1] / 255, a); b = b * mix(1, accent[2] / 255, a); }
        else { r = mix(r, accent[0], a * 0.8); g = mix(g, accent[1], a * 0.8); b = mix(b, accent[2], a * 0.8); }
      }
      // dry spots: paper shows through the ink
      if (hash2(ci, cj, seed + 3) > 0.975 - 0.015 * amt) { r = mix(r, paper[0], 0.7); g = mix(g, paper[1], 0.7); b = mix(b, paper[2], 0.7); }
      d[o] = mix(src[o], r, blend); d[o + 1] = mix(src[o + 1], g, blend); d[o + 2] = mix(src[o + 2], b, blend);
    }
  }
  put(ctx, img);
}

export default { name: 'print', on: 'light', apply };
