// glass: a solid glass object over a bold ground. The ground is seen through it, bent by the
// normals (a lens: lines swim and magnify at the edges) with a little chromatic dispersion; the
// rim reflects a studio (fresnel), dark refraction lines run inside the bevel, sharp highlights
// sit on top and a shadow with a bright caustic falls behind. Calm songs get frosted glass.
import { clamp, mixc, mixLab, studioEnv, canvasOf, blurred, rgba, TAU } from '../kit.js';
import { shade, tintedShadow, lights, dot3, grab, envByNormal } from './_g1.js';

function render(ctx, N, S, form) {
  const { pal, light, V, rnd, z } = S;
  const { li, L, H, H2 } = lights(S);
  const frosted = V.calm + V.dreamy > 0.7 && rnd() < 0.55;
  const env = envByNormal(studioEnv(pal, -0.475 - Math.atan2(L[0], L[2]) + 0.15 * z[9], 2), 96); // key box on the light
  // a coloured glass, so a slab bigger than the frame still reads as a body, not as nothing
  const tint = mixc([255, 255, 255], mixLab(pal.c[3], pal.acc2, 0.3), 0.32);
  // Something bold behind the glass for it to bend (stripes need nothing more). A bleed gets one
  // big disc half under the form; a field or tile gets broad bands right across the frame, so
  // every copy bends the same graphic and the repeat reads as one sheet of glass over a print.
  if (S.backdrop !== 'stripes') {
    const a = pal.acc, b = light ? mixLab(pal.c[2], pal.acc2, 0.35) : mixLab(pal.c[3], pal.acc2, 0.35);
    const kind = S.comp.kind;
    if (kind === 'bleed' || kind === 'symmetric') {
      const cx = 0.5 + (S.comp.flip ? 0.16 : -0.16), cy = 0.4 + 0.08 * rnd(), r = 0.28 + 0.06 * rnd();
      const g = ctx.createLinearGradient(cx, cy - r, cx, cy + r);
      g.addColorStop(0, rgba(a)); g.addColorStop(1, rgba(b));
      ctx.fillStyle = g;
      ctx.beginPath(); ctx.arc(cx, cy, r, 0, TAU); ctx.fill();
    } else {
      const n = 2 + Math.floor(rnd() * 2), ang = (rnd() < 0.5 ? 0 : 1) * (S.comp.flip ? -0.5 : 0.5);
      const cols = [a, mixLab(a, b, 0.5), b];
      ctx.save();
      ctx.translate(0.5, 0.5); ctx.rotate(ang); ctx.translate(-0.5, -0.5);
      for (let i = 0; i < n; i++) {
        const y0 = -0.2 + (1.4 * (i + 0.5)) / n - 0.1, w = 1.4 / n * (0.42 + 0.12 * rnd());
        const g = ctx.createLinearGradient(-0.3, 0, 1.3, 0);
        g.addColorStop(0, rgba(cols[i % 3])); g.addColorStop(1, rgba(mixLab(cols[i % 3], cols[(i + 1) % 3], 0.6)));
        ctx.fillStyle = g;
        ctx.fillRect(-0.3, y0, 1.6, w);
      }
      ctx.restore();
    }
  }
  // what the glass sees through itself: the ground before any shadow (a big slab would otherwise
  // look through its own shadow and go murky)
  const B0 = grab(ctx, N);
  // the gaps between copies: a tight occlusion seam
  tintedShadow(ctx, N, S, form, light ? mixLab(pal.ink, pal.c[2], 0.3) : [0, 0, 0], light ? 0.35 : 0.6, 0, 0.012);
  // shadow, then the caustic: light gathered by the glass, bright inside its own shadow
  tintedShadow(ctx, N, S, form, light ? mixLab(pal.ink, pal.c[2], 0.4) : [0, 0, 0], light ? 0.3 : 0.45, 0.05, 0.035);
  tintedShadow(ctx, N, S, form, mixc(pal.c[4], pal.acc, 0.25), light ? 0.22 : 0.18, 0.05, 0.12, 'lighter');
  const B = grab(ctx, N);
  let F = B0;
  if (frosted) {
    const [c, x] = canvasOf(N);
    x.putImageData(B0.img, 0, 0);
    const b = blurred(c, N, 0.03);
    F = grab(b.getContext('2d'), N);
  }
  const k0 = 0.1 + 0.04 * V.dreamy;
  const catchCol = mixc(pal.c[3], [255, 255, 255], 0.35);
  shade(ctx, N, form, 1.6, (k, G, x, y) => {
    const n = [G.NX[k], G.NY[k], G.NZ[k]], T = G.H[k];
    const s = k0 * (1.3 - 0.6 * T);
    // see through, bent, each channel a little more than the last
    const c = [F.chan(x - n[0] * s, y - n[1] * s, 0), F.chan(x - n[0] * s * 1.08, y - n[1] * s * 1.08, 1), F.chan(x - n[0] * s * 1.16, y - n[1] * s * 1.16, 2)];
    let o = [c[0] * tint[0] / 255, c[1] * tint[1] / 255, c[2] * tint[2] / 255];
    if (frosted) o = mixc(o, mixc(pal.c[4], [255, 255, 255], 0.5), 0.14);
    // on dark grounds the glass gathers light of its own, most near its edges
    if (!light) o = mixc(o, catchCol, 0.05 + 0.3 * (1 - T) * (1 - T)); // mostly near the edge: a big slab stays clear
    // dark refraction lines inside the bevel
    const line = Math.exp(-(((T - 0.22) / 0.07) ** 2)) * 0.45 + Math.exp(-(((T - 0.05) / 0.035) ** 2)) * 0.3;
    o = mixc(o, light ? pal.ink : pal.c[0], line * 0.55);
    // reflection at grazing angles
    const fr = 0.04 + 0.75 * Math.pow(1 - n[2], 4);
    const e = env(n[0], n[1]);
    o = mixc(o, e, clamp(fr));
    // a small hard highlight even on a big gently curved slab
    let sp = Math.pow(clamp(dot3(n, H)), 500) * 2 + Math.pow(clamp(dot3(n, H)), 60) * 0.08;
    if (H2) sp += Math.pow(clamp(dot3(n, H2)), 500) * 1.4;
    const rim = Math.exp(-(((T - 0.012) / 0.02) ** 2)) * (light ? 0.5 : 0.8) * (0.6 + li.rim);
    return [o[0] + 255 * (sp + rim), o[1] + 255 * (sp + rim), o[2] + 255 * (sp + rim)];
  }, 0.6, 160, B, null, 0.45);
}

export default { name: 'glass', relief: 1.6, backdrops: ['stripes', 'grid', 'rays', 'flat', 'paper', 'stars'], render };
