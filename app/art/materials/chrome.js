// chrome: polished liquid metal. Each pixel of the form reflects a studio around it (sky, a hard
// horizon line, soft boxes) in the palette's colours; a soft contact shadow sits under the form.
// Hard songs get a darker studio and more ripple; warm ones a tinted metal.
import { clamp, mix, pixelPass, studioEnv, mixc, mixLab, bloom, perlin, norm3, canvasOf, blurred } from '../kit.js';
import { sampleBig, tintedShadow, envByNormal, falloff } from './_g1.js';

/** A soft shadow of the form, offset away from the light, under it. */
export function contactShadow(ctx, N, S, form, strength = 0.5, off = 0.035) {
  const R = Math.max(48, Math.round(N / 4));
  const [c, x] = canvasOf(R);
  const img = x.createImageData(R, R);
  const L = S.lightInfo?.L || [-0.5, -0.5, 0.7];
  const ox = -L[0] * off, oy = -L[1] * off + off * 0.6;
  for (let j = 0; j < R; j++) for (let i = 0; i < R; i++) {
    const d = form.d((i + 0.5) / R - ox, (j + 0.5) / R - oy);
    const a = clamp(0.5 - d * 18);
    const o = (j * R + i) * 4;
    img.data[o + 3] = a * 255;
  }
  x.putImageData(img, 0, 0);
  const b = blurred(c, N, 0.05);
  ctx.save();
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.globalAlpha = strength;
  ctx.globalCompositeOperation = S.light ? 'multiply' : 'source-over';
  ctx.drawImage(b, 0, 0, N, N);
  ctx.restore();
}

function render(ctx, N, S, form) {
  const { z, V, pal, light } = S;
  const tinted = V.warm > 0.25 && S.rnd() < 0.6;
  // One light: turn the studio so its key box sits where the scene's light comes from, so the
  // brightest reflections face the same way as every other material's highlights.
  const L = S.lightInfo?.L || [-0.5, -0.6, 0.62];
  const env = envByNormal(studioEnv(pal, -0.475 - Math.atan2(L[0], L[2]) + 0.15 * z[9], 3, light ? 0.2 : 0.45), 160);
  // a slow liquid swell for wild songs only, never a fine ripple (that read as mottled tin)
  const swell = 0.06 * V.chaos + 0.02 * V.aggr;
  const tint = tinted ? mixc(pal.c[3], [255, 255, 255], 0.35) : mixc(pal.c[4], [255, 255, 255], 0.6);
  // the gaps between copies: a tight dark seam, then the soft shadow away from the light
  tintedShadow(ctx, N, S, form, light ? mixLab(pal.c[1], pal.c[0], 0.5) : [0, 0, 0], light ? 0.55 : 0.75, 0, 0.012);
  contactShadow(ctx, N, S, form, light ? 0.35 : 0.6);
  const fall = falloff(S);
  const bgc = ctx.getImageData(0, 0, N, N);
  pixelPass(ctx, N, (d, R) => {
    const G = sampleBig(form, R, 1.4, 0.6);
    for (let k = 0; k < R * R; k++) {
      const i = k % R, j = (k / R) | 0, o = k * 4;
      const bx = Math.min(N - 1, ((i + 0.5) / R) * N | 0), by = Math.min(N - 1, ((j + 0.5) / R) * N | 0), bo = (by * N + bx) * 4;
      let r = bgc.data[bo], g = bgc.data[bo + 1], b = bgc.data[bo + 2];
      const m = G.M[k];
      if (m > 0) {
        const x = (i + 0.5) / R, y = (j + 0.5) / R;
        const n = swell > 0.01 ? norm3(G.NX[k] + swell * perlin(x * 2.2 + 3, y * 2.2), G.NY[k] + swell * perlin(x * 2.2 + 7, y * 2.2 + 5), G.NZ[k]) : [G.NX[k], G.NY[k], G.NZ[k]];
        const vz = n[2];
        const c = env(n[0], n[1]);
        const fres = (0.72 + 0.5 * Math.pow(1 - vz, 3)) * (0.7 + 0.45 * fall(x, y)); // the studio dims away from the key
        r = mix(r, c[0] * fres * tint[0] / 255, m);
        g = mix(g, c[1] * fres * tint[1] / 255, m);
        b = mix(b, c[2] * fres * tint[2] / 255, m);
      }
      d[o] = r; d[o + 1] = g; d[o + 2] = b; d[o + 3] = 255;
    }
  }, 0.6, 150);
  if (!light) bloom(ctx, N, 0.2);
}

export default { name: 'chrome', relief: 1.4, backdrops: ['flat', 'rays', 'grid', 'stars', 'stripes', 'paper'], render };
