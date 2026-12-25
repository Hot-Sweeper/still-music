// silk: draped satin. Folds fan out from where the cloth hangs (a pinch above the frame) or run in
// soft parallel waves; each fold is lit with a broad satin highlight that stretches along it and a
// coloured sheen where it turns away. On a dark ground a single ribbon of it can float across.
import { clamp, mix, smooth, sig, fbm, perlin, pixelPass, mixc, bloom, TAU } from '../kit.js';

function draw(ctx, N, S) {
  const { z, V, pal, comp, light, rnd } = S;
  const kind = comp.kind;
  const ribbon = kind === 'centre' || kind === 'diagonal' || kind === 'thirds';
  const drape = false; // the radial drape read as blotches; parallel waves fill the frame cleanly
  const px = 0.5 + 0.35 * Math.tanh(z[0]), py = -0.25 - 0.3 * sig(z[1]);
  const folds = 9 + Math.round(6 * sig(z[2]) + 4 * V.T);
  const fw = 5 + 4 * sig(z[3]) + 3 * V.T;
  const ox = z[4] * 3 + 3, oy = z[5] * 3 + 1;
  const soft = 1 - 0.5 * clamp(V.aggr + V.E * 0.3);
  const la = -2.2 + 0.7 * Math.tanh(z[6]), L = [Math.cos(la) * 0.55, Math.sin(la) * 0.55, 0.63];
  const Hh = [L[0], L[1], L[2] + 1], hn = Math.hypot(...Hh);
  const shine = 18 + 40 * (1 - soft);
  const a = (kind === 'diagonal' ? 0.75 : 0.25) * (comp.flip ? -1 : 1);
  const ca = Math.cos(a), sa = Math.sin(a);
  const deep = mixc(pal.c[0], [0, 0, 0], 0.3), body = pal.c[2], hi = pal.c[4], sheen = pal.acc;
  const bg0 = light ? pal.paper : mixc(pal.c[0], [0, 0, 0], 0.5), bg1 = light ? mixc(pal.paper, pal.c[3], 0.25) : pal.c[1];
  pixelPass(ctx, N, (d, R) => {
    const W = R + 2, H = new Float32Array(W * W), Mk = new Float32Array(W * W);
    for (let j = 0; j < W; j++) for (let i = 0; i < W; i++) {
      const x = (i - 0.5) / R, y = (j - 0.5) / R;
      let h, m = 1;
      if (ribbon) {
        // a band along a curve across the frame, folding over itself
        const u = (x - comp.x) * ca + (y - comp.y) * sa, v = -(x - comp.x) * sa + (y - comp.y) * ca;
        const centre = 0.12 * Math.sin(u * 4.5 + z[7]) + 0.05 * (fbm(u * 1.5 + ox, 1, 2) - 0.5);
        const taper = kind === 'centre' ? smooth(0.62, 0.2, Math.abs(u)) : 1;
        const width = (0.21 + 0.08 * Math.sin(u * 3 + z[8]) + 0.04 * V.calm) * (0.25 + 0.75 * taper);
        const t = (v - centre) / width;
        m = smooth(1.0, 0.95, Math.abs(t)) * (kind === 'centre' ? smooth(0.0, 0.08, taper) : 1);
        // folds run along the ribbon and slowly drift across it, like satin twisting
        const nf = 1.6 + 1.2 * sig(z[9]) + V.T;
        const ph = t * nf * Math.PI + u * 1.4 + (fbm(u * 1.1 + ox, oy, 2) - 0.5) * 3;
        h = (0.5 + 0.5 * Math.sin(ph)) * (1 - t * t * 0.5) * 0.7 + 0.3 * (1 - t * t);
      } else if (drape) {
        const dx = x - px, dy = y - py, r = Math.hypot(dx, dy);
        const ang = Math.atan2(dx, dy);
        const ph = ang * folds + (fbm(x * 2.2 + ox, y * 2.2 + oy, 3) - 0.5) * 5 + Math.sin(r * 6) * 0.6;
        h = (0.5 + 0.5 * Math.sin(ph)) * (0.4 + r) + 0.12 * fbm(x * 5 + ox, y * 5, 2);
      } else {
        const u = x * ca - y * sa, v = x * sa + y * ca;
        const ph = v * fw * TAU / 2 + (fbm(u * 0.9 + ox, v * 0.9 + oy, 2) - 0.5) * 4;
        h = 0.5 + 0.5 * Math.sin(ph) + 0.25 * Math.sin(ph * 0.5 + u * 3);
      }
      H[j * W + i] = h; Mk[j * W + i] = m;
    }
    const k = R * 0.012 * (1.4 - 0.5 * soft);
    for (let j = 0; j < R; j++) for (let i = 0; i < R; i++) {
      const q = (j + 1) * W + i + 1;
      const nx = -(H[q + 1] - H[q - 1]) * k, ny = -(H[q + W] - H[q - W]) * k;
      const nn = Math.hypot(nx, ny, 1);
      const n0 = nx / nn, n1 = ny / nn, n2 = 1 / nn;
      const ndl = n0 * L[0] + n1 * L[1] + n2 * L[2];
      const diff = clamp((ndl + 0.25) / 1.25);
      const spec = Math.pow(clamp((n0 * Hh[0] + n1 * Hh[1] + n2 * Hh[2]) / hn), shine);
      const graze = Math.pow(1 - n2, 1.5);
      let c = mixc(deep, body, Math.pow(diff, 1.3));
      c = mixc(c, mixc(body, hi, 0.55), clamp(diff * diff - 0.35));
      c = mixc(c, sheen, clamp(graze * 1.4) * 0.55);
      c = [c[0] + hi[0] * spec * 0.85, c[1] + hi[1] * spec * 0.85, c[2] + hi[2] * spec * 0.85];
      const m = Mk[q];
      const y = (j + 0.5) / R;
      if (m < 1) {
        const bg = mixc(bg0, bg1, (1 - y) * 0.6);
        c = mixc(bg, c, m);
      }
      const o = (j * R + i) * 4;
      d[o] = c[0]; d[o + 1] = c[1]; d[o + 2] = c[2]; d[o + 3] = 255;
    }
  }, 0.55, 140);
  if (!light) bloom(ctx, N, 0.22);
}

export default { name: 'silk', ground: 'any', comps: ['bleed', 'diagonal'], draw };
