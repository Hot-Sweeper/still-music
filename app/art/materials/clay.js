// clay: matte soft-touch clay, like a toy or a sculpted figure. Wrapped diffuse light with
// shadows that keep the colour (never grey), occlusion where the bevel meets the ground and in
// creases between pieces, a faint broad sheen and a soft drop shadow. Pieces of a form (a stack,
// arches, Bauhaus parts, tiles) each take their own colour from the palette.
import { clamp, mixc, mixLab, oklch } from '../kit.js';
import { shade, tintedShadow, lights, dot3, falloff } from './_g1.js';

function render(ctx, N, S, form) {
  const { pal, light, V, rnd } = S;
  const { li, L, H, L2 } = lights(S);
  // colours: pastel on light grounds, saturated on dark; pieces alternate
  const base = light
    ? [mixLab(pal.c[3], pal.c[2], 0.4), mixLab(pal.acc, pal.paper, 0.12), mixLab(pal.c[2], pal.c[3], 0.45), mixLab(pal.acc2, pal.paper, 0.15)]
    : [mixLab(pal.c[3], pal.c[2], 0.35), pal.acc, mixLab(pal.c[2], pal.c[3], 0.2), pal.acc2];
  // a white or grey accent makes a dead grey piece: give it the palette's hue instead (mono
  // palettes keep their greys)
  const mono = oklch(pal.c[3])[1] < 0.03;
  for (let i = 0; i < 4; i++) if (!mono && oklch(base[i])[1] < 0.035) base[i] = mixLab(pal.c[3], pal.acc2, 0.3);
  const start = Math.floor(rnd() * 4);
  const cols = [0, 1, 2, 3].map((i) => base[(start + i) % 4]);
  const shadowTone = light ? mixLab(pal.ink, pal.c[2], 0.5) : pal.c[0];
  const warm = li.warm ? [255, 236, 210] : [255, 255, 255];
  const wrap = 0.25 + 0.35 * li.soft;
  tintedShadow(ctx, N, S, form, shadowTone, light ? 0.4 : 0.7, 0.045, 0.045);
  // the gaps between copies: a tight occlusion seam where pieces nearly touch
  tintedShadow(ctx, N, S, form, shadowTone, light ? 0.45 : 0.8, 0, 0.012);
  // per piece colours, worked out once
  const DARK = cols.map((b) => mixc(mixLab(b, shadowTone, 0.55), b, 0.15)), LIT = cols.map((b) => mixc(b, warm, 0.08));
  const FILL = cols.map((b) => mixLab(b, light ? pal.paper : pal.c[3], 0.5));
  const fall = falloff(S, 1.3);
  shade(ctx, N, form, 2.2, (k, G, x, y) => {
    const n = [G.NX[k], G.NY[k], G.NZ[k]];
    const q = G.P[k] % 4, b = cols[q];
    let lit = clamp((dot3(n, L) + wrap) / (1 + wrap));
    if (L2) lit = Math.max(lit * 0.8, clamp((dot3(n, L2) + wrap) / (1 + wrap)) * 0.8);
    lit *= 0.38 + 0.8 * fall(x, y); // the key falls off across the frame
    // occlusion: low where the bevel turns under, and in the crease along the outline
    const ao = 0.62 + 0.38 * Math.sqrt(G.H[k]);
    let c = mixc(DARK[q], LIT[q], lit * ao);
    // fill from the ground below, a broad soft sheen, a rim from behind
    c = mixc(c, FILL[q], li.fill * 0.25 * clamp(n[1] + 0.2));
    const sp = Math.pow(clamp(dot3(n, H)), 10) * (0.1 + 0.1 * (1 - li.soft));
    const rim = Math.pow(1 - n[2], 2.5) * li.rim * 0.35 * clamp(-dot3(n, L) + 0.4);
    return [c[0] + 255 * sp + b[0] * rim, c[1] + 255 * sp + b[1] * rim, c[2] + 255 * sp + b[2] * rim];
  }, 0.6, 150, null, null, 1.1); // a full swell: a bleeding lump of clay turns from light to shade across the frame
}

export default { name: 'clay', relief: 2.2, backdrops: ['flat', 'paper', 'rays', 'grid', 'stripes'], render };
