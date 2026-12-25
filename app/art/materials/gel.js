// gel: translucent candy gel, a gummy or a jelly sweet. The ground shows through, bent and dyed by
// the gel; thick parts absorb to a deep colour, thin edges glow with light passing through them,
// a sharp wet highlight sits on top and a coloured shadow (light through the gel) falls behind.
import { clamp, mixc, mixLab, fromOklch, oklch } from '../kit.js';
import { shade, tintedShadow, lights, dot3, grab, falloff } from './_g1.js';

/** The colour turned up to candy chroma, keeping its hue. */
// candy colour: more chroma, and a lightness that keeps a yellow yellow (a fixed dark L turned it olive)
const candy = (c, L = 0.68) => { const [L0, C, H] = oklch(c); return fromOklch(Math.min(0.84, Math.max(L, (L + L0) / 2)), Math.max(C, 0.13) * 1.3, H); };

function render(ctx, N, S, form) {
  const { pal, light, rnd } = S;
  const { li, L, H, H2 } = lights(S);
  const pick = [pal.acc, pal.c[3], pal.acc2, pal.c[2]];
  const start = Math.floor(rnd() * 2);
  const cols = [0, 1, 2, 3].map((i) => candy(pick[(start + i) % 4], light ? 0.7 : 0.66));
  const main = cols[0];
  // the coloured light that passed through the gel
  tintedShadow(ctx, N, S, form, light ? mixLab(main, pal.ink, 0.25) : mixLab(main, pal.c[0], 0.3), light ? 0.55 : 0.7, 0.05, 0.04);
  tintedShadow(ctx, N, S, form, light ? mixLab(main, pal.ink, 0.6) : [0, 0, 0], light ? 0.4 : 0.75, 0, 0.012); // seam
  // per piece colours, worked out once (OKLab per pixel was most of the cost)
  const DEEP = cols.map((b) => scaleDeep(b)), GLOW = cols.map((b) => mixc(b, [255, 255, 255], 0.35));
  const fall = falloff(S);
  const B = grab(ctx, N);
  shade(ctx, N, form, 1.8, (k, G, x, y) => {
    const n = [G.NX[k], G.NY[k], G.NZ[k]], T = G.H[k];
    const q = G.P[k] % 4, b = cols[q];
    const bg = B.at(x + n[0] * 0.05, y + n[1] * 0.05);
    // dyed see-through, darker and denser where thick
    const dyed = [bg[0] * b[0] / 255 * 1.25, bg[1] * b[1] / 255 * 1.25, bg[2] * b[2] / 255 * 1.25];
    const deep = mixc(b, DEEP[q], clamp(T * 0.9));
    let c = mixc(dyed, deep, 0.45 + 0.4 * T);
    // light through thin parts, strongest facing away from the key
    const thin = Math.pow(1 - T, 2) * (0.45 + 0.55 * clamp(-dot3(n, L) + 0.4));
    const glow = GLOW[q];
    c = [c[0] + glow[0] * thin * 0.75, c[1] + glow[1] * thin * 0.75, c[2] + glow[2] * thin * 0.75];
    // the key falls off across the frame: the near side glows, the far side sinks to a deep dye
    const fk = 0.6 + 0.55 * fall(x, y);
    c = [c[0] * fk, c[1] * fk, c[2] * fk];
    // wet highlights and a cool fresnel rim
    let sp = Math.pow(clamp(dot3(n, H)), 90) * 1.6 + Math.pow(clamp(dot3(n, H)), 14) * 0.18;
    if (H2) sp += Math.pow(clamp(dot3(n, H2)), 90) * 1.0;
    const fr = Math.pow(1 - n[2], 3) * 0.3 * (0.5 + li.rim);
    return [c[0] + 255 * (sp + fr), c[1] + 255 * (sp + fr), c[2] + 255 * (sp + fr)];
  }, 0.6, 150, B, null, 0.9);
}
const scaleDeep = (b) => { const [L, C, H] = oklch(b); return fromOklch(L * 0.55, C * 1.1, H + 8); };

export default { name: 'gel', relief: 1.8, backdrops: ['flat', 'paper', 'rays', 'grid', 'stripes', 'stars'], render };
