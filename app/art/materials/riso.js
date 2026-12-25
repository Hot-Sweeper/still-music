// riso: a risograph print. The form and its shading are split into two or three flat inks
// (the body in one, the shadow side and cast shadow in the accent, sometimes a key line in a
// third), each plate a little out of register, overprinted (multiply) on paper with the grainy,
// mottled coverage of a stencil drum. The background prints too: a second plate field, a disc,
// rays or stripes from the backdrop. Gritty, warm songs; lo-fi, boom bap, indie.
import { clamp, mix, TAU, perlin, mixLab, lum, rgba } from '../kit.js';
import { sampleForm } from '../forms.js';
import { sample, shade, hash2, lightXY } from './_g2.js';

/** An ink that prints well: not too dark, not too pale against the paper. */
function inkOf(c, paper) {
  const l = lum(c);
  if (l < 0.3) return mixLab(c, paper, 0.3 - l);
  if (l > 0.82) return mixLab(c, [40, 40, 60], 0.25);
  return c;
}

function render(ctx, N, S, form) {
  const { V, pal, rnd, lightInfo } = S;
  const paper = S.light ? pal.paper : mixLab(pal.paper, pal.c[3], 0.25);
  const A = inkOf(pal.acc, paper);
  const pickB = rnd();
  let B = inkOf(pickB < 0.45 ? pal.acc2 : pickB < 0.8 ? pal.c[2] : pal.c[3], paper);
  if (Math.abs(lum(A) - lum(B)) < 0.06 && Math.hypot(A[0] - B[0], A[1] - B[1], A[2] - B[2]) < 60) B = inkOf(pal.c[2], paper);
  const K = mixLab(pal.ink, [20, 20, 30], 0.3);
  const key = rnd() < 0.3; // a third plate: a key line around the form
  const R = Math.round(clamp(N * 0.45, 96, 240));
  const G = sampleForm(form, R, 1.2);
  const I = new Float32Array(R * R);
  for (let k = 0; k < R * R; k++) I[k] = shade(G.NX[k], G.NY[k], G.NZ[k], lightInfo, 0.6);
  const [lx, ly] = lightXY(lightInfo);
  const sOff = 0.03 + 0.02 * rnd();
  // misregistration: each plate shifted a little (cover units)
  const ma = rnd() * TAU, mr = 0.004 + 0.006 * rnd() + 0.004 * V.grit;
  const ax = Math.cos(ma) * mr, ay = Math.sin(ma) * mr, kx = -Math.sin(ma) * mr * 0.7, ky = Math.cos(ma) * mr * 0.7;
  // the background plate from the backdrop
  const bd = S.backdrop, flip = S.comp.flip;
  const rays = 14 + 2 * Math.floor(rnd() * 5), rcx = S.comp.x, rcy = S.comp.y;
    const disc = bd === 'flat' && rnd() < 0.6 && S.comp.kind === 'bleed', dx0 = S.comp.x + (rnd() - 0.5) * 0.25, dy0 = S.comp.y - 0.08 - 0.1 * rnd(), dr = 0.28 + 0.1 * rnd();
  const stripesN = 5 + Math.floor(rnd() * 5), vertical = rnd() < 0.5;
  const bgPlate = (x, y) => {
    switch (bd) {
      case 'split': return (flip ? x > 0.5 : x < 0.5) ? 0.85 : 0;
      case 'rays': {
        // anti aliased wedges: coverage from the distance to the nearest wedge edge, in pixels
        const a = Math.atan2(y - rcy, x - rcx), rr = Math.hypot(x - rcx, y - rcy), u = ((a / TAU) + 1) * rays;
        const f = u - Math.floor(u), on = Math.floor(u) % 2;
        const e = clamp(Math.min(f, 1 - f) * (TAU / rays) * rr * N + 0.5);
        return (on ? e : 1 - e) * 0.45 * clamp(rr * 3);
      }
      case 'stripes': return Math.floor((vertical ? x : y) * stripesN) % 2 ? 0.3 : 0;
      default: return disc ? clamp((dr - Math.hypot(x - dx0, y - dy0)) * N + 0.5) * 0.7 : 0;
    }
  };
  const bgInk = bd === 'split' || bd === 'stripes' ? B : A;
  const img = ctx.createImageData(N, N), d = img.data;
  const gscale = 700; // fine grain cells across the cover: sub pixel at thumbnail sizes
  const pr = paper[0], pg = paper[1], pb = paper[2];
  const fine = clamp((N - 200) / 500) * 0.07; // the drum's grain: only a whisper, only when large
  for (let j = 0; j < N; j++) {
    const y = (j + 0.5) / N;
    for (let i = 0; i < N; i++) {
      const x = (i + 0.5) / N;
      const gi = Math.floor(x * gscale), gj = Math.floor(y * gscale);
      // ink lays down flat, with a soft mottle (uneven drum coverage) and a very fine grain
      const mott = 0.9 + 0.08 * perlin(x * 7 + 3, y * 7);
      const cov = (k) => clamp(mott + (hash2(gi + k * 977, gj - k * 331) - 0.5) * fine);
      // plate B: the body, one flat ink (a touch thinner where the light is brightest)
      const m = sample(G.M, R, x, y), li = sample(I, R, x, y);
      const cB = m * (0.97 - 0.1 * li * li);
      // plate A: shadow side posterised to one flat shape, plus the cast shadow (out of register)
      const xa = x - ax, ya = y - ay;
      const ma2 = sample(G.M, R, xa, ya), la = sample(I, R, xa, ya);
      const ds = sample(G.D, R, xa + lx * sOff, ya + ly * sOff);
      const cast = (1 - ma2) * clamp(-ds * N * 0.5 + 0.5) * 0.7;
      const cA = Math.max(ma2 * clamp((0.62 - la) * 14 + 0.5) * 0.95, cast);
      const cG = bgPlate(xa, ya) * 0.92;
      let cK = 0;
      if (key) { const dd = sample(G.D, R, x - kx, y - ky); cK = clamp((0.0035 - Math.abs(dd + 0.003)) * N * 0.9 + 0.5) * 0.95; }
      let r = pr, g = pg, b = pb;
      const over = (c, cv) => { if (cv > 0.002) { r *= 1 - cv * (1 - c[0] / 255); g *= 1 - cv * (1 - c[1] / 255); b *= 1 - cv * (1 - c[2] / 255); } };
      // the background plate knocks out under the body, and the shadow ink mostly replaces the
      // body ink where they meet, so two inks never stew into mud
      over(bgInk, cG * (1 - 0.9 * m) * cov(3)); over(B, cB * (1 - 0.55 * cA) * cov(1)); over(A, cA * cov(2)); over(K, cK);
      // paper fibre, faint
      const f = (hash2(gi * 3 + 1, gj * 5 + 2) - 0.5) * 3;
      const o = (j * N + i) * 4;
      d[o] = r + f; d[o + 1] = g + f; d[o + 2] = b + f; d[o + 3] = 255;
    }
  }
  ctx.save();
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.putImageData(img, 0, 0);
  ctx.restore();
}

export default {
  name: 'riso', ground: 'light', print: true, noReflect: true, relief: 1.2, render,
  comps: ['centre', 'thirds', 'bleed', 'scattered', 'radial', 'tile', 'diagonal', 'framed', 'symmetric'],
  backdrops: ['paper', 'flat', 'rays'],
  avoid: ['print', 'screen', 'dither', 'mosaic', 'reeded', 'motion'],
};
