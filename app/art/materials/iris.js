// iris: iridescence. A thin film of oil or soap over the form: broad bands of interference colour
// that follow the form's curve and turn with the light. Two moods: an oil slick on a near black
// body (dark grounds, harder songs), or a pastel soap bubble that lets the ground through (light
// grounds, happy and dreamy songs). The film's colours are the palette's own, cycled in OKLab,
// so a song's iris never turns into a stock rainbow.
import { clamp, mixc, mixLab, warp, fract, oklch, fromOklch } from '../kit.js';
import { shade, tintedShadow, lights, dot3, grab, falloff } from './_g1.js';

/** A closed loop through the stops, mixed in OKLab, as a 96 entry table. */
function loop(stops) {
  const n = stops.length, T = [];
  for (let i = 0; i < 96; i++) {
    const t = (i / 96) * n, a = Math.floor(t), u = t - a, s = u * u * (3 - 2 * u);
    T.push(mixLab(stops[a % n], stops[(a + 1) % n], s));
  }
  return T;
}
const at = (t) => Math.floor(fract(t) * 96) % 96;

/** A film colour: the hue kept, never grey (a white accent would only wash the bands out). */
const vivid = (c, lo, hi) => { const [L, C, H] = oklch(c); return fromOklch(clamp(L, lo, hi), Math.max(C, 0.11), H); };

function render(ctx, N, S, form) {
  const { pal, light, V, rnd, z } = S;
  const { li, L, H, H2 } = lights(S);
  const bubble = light || (V.happy + V.dreamy > 0.9 && rnd() < 0.4);
  const o = 20 + z[11] * 3, f = 1.1 + 0.7 * rnd(), thick0 = rnd();
  const W = [255, 255, 255];
  // the film: the accents and the bright tone, plus a hue between them; pastel on a bubble
  const base = [pal.acc, mixLab(pal.c[3], pal.acc2, 0.5), pal.acc2, pal.c[3]];
  const FILM = loop(base.map((c) => (bubble ? vivid(c, 0.78, 0.88) : vivid(c, 0.64, 0.86))));
  const INKED = FILM.map((c) => mixLab(pal.ink, c, 0.35)); // the film's shade on the dark side
  // the slow drift, on a coarse grid (it has no detail finer than a fifth of the cover)
  const WG = 40, DR = new Float32Array(WG * WG);
  for (let j = 0; j < WG; j++) for (let i = 0; i < WG; i++) DR[j * WG + i] = warp((i / (WG - 1)) * f + o, (j / (WG - 1)) * f - o, 0.5, 2);
  const drift = (x, y) => {
    const fx = clamp(x, 0, 1) * (WG - 1.001), fy = clamp(y, 0, 1) * (WG - 1.001), i = fx | 0, j = fy | 0, u = fx - i, v = fy - j, q = j * WG + i;
    return (DR[q] * (1 - u) + DR[q + 1] * u) * (1 - v) + (DR[q + WG] * (1 - u) + DR[q + WG + 1] * u) * v;
  };
  const body = mixLab(pal.c[0], pal.c[1], 0.35);
  // the gaps between copies: a tight occlusion seam, then the shadow away from the light
  tintedShadow(ctx, N, S, form, light ? mixLab(pal.ink, pal.c[2], 0.3) : [0, 0, 0], light ? 0.35 : 0.7, 0, 0.012);
  tintedShadow(ctx, N, S, form, light ? mixLab(pal.ink, pal.c[2], 0.5) : [0, 0, 0], light ? 0.22 : 0.55, 0.045, 0.045);
  const fall = falloff(S);
  const B = grab(ctx, N);
  shade(ctx, N, form, 1.6, (k, G, x, y) => {
    const n = [G.NX[k], G.NY[k], G.NZ[k]], T = G.H[k];
    const nl = dot3(n, L);
    // thickness: rings that follow the bevel and the swell, turned by the light, a sweep across
    // the frame along the light (a big form gets a few clean wide bands, not camouflage blotches),
    // and a little slow drift so the bands bend (never fine noise)
    const th = thick0 + 2.2 * (1 - n[2]) + 0.4 * nl + 1.4 * fall(x, y) + 0.45 * drift(x, y);
    const ti = at(th), fc = FILM[ti];
    const fres = Math.pow(1 - n[2], 2);
    const lit = clamp(((nl + 0.35) / 1.2) * (0.45 + 0.7 * fall(x, y))); // one key, falling off across the frame
    let c;
    if (bubble) {
      // the ground through a soap film: clear in the middle, the film strongest at the rim
      const bg = B.at(x - n[0] * 0.015, y - n[1] * 0.015);
      c = mixc(mixc(bg, W, 0.08), fc, clamp(0.6 + 0.4 * fres + 0.1 * lit));
      // the side away from the light goes down to an ink tinted shade: a real dark on paper
      c = mixc(c, INKED[ti], 0.45 * (1 - lit) * (1 - lit));
    } else {
      // an oil slick: a dark body, the film lit where the light falls, the far side near black
      c = mixc(body, fc, clamp(0.2 + 0.75 * lit * lit + 0.35 * fres));
    }
    let sp = Math.pow(clamp(dot3(n, H)), 80) * 1.2 + Math.pow(clamp(dot3(n, H)), 24) * 0.06;
    if (H2) sp += Math.pow(clamp(dot3(n, H2)), 80) * 0.8;
    const rim = Math.exp(-(((T - 0.02) / 0.03) ** 2)) * (bubble ? 0.3 : 0.18) * (0.6 + li.rim);
    return [c[0] + 255 * (sp + rim), c[1] + 255 * (sp + rim), c[2] + 255 * (sp + rim)];
  }, 0.6, 150, B, null, 0.8);
}

export default { name: 'iris', relief: 1.6, backdrops: ['flat', 'paper', 'stars', 'grid', 'rays', 'stripes'], render };
