// emboss: a blind emboss, letterpress quiet. The form is pressed into the ground (or raised out
// of it) in the ground's own colour: only a low, raking light shows it, a bright bevel on one
// side and a soft shadow on the other. Now and then a hot foil touch in the accent: a thin line
// inside the outline, or the whole form foiled. Quiet luxury: piano, ambient, acoustic, r&b.
import { clamp, mix, pixelPass, mixc, studioEnv, perlin, norm3, lum, rgba, mixLab, fillGrad } from '../kit.js';
import { sampleForm } from '../forms.js';
import { contactShadow } from './chrome.js';
import { lightXY } from './_g2.js';

function render(ctx, N, S, form) {
  const { V, pal, light, rnd, lightInfo } = S;
  const raised = rnd() < 0.55;
  const u = rnd();
  // a blind emboss in the dark only reads on small repeated forms; a big bleed there gets foil
  const blindOk = light || S.comp.kind === 'field' || S.comp.kind === 'tile';
  const foil = blindOk ? (u < 0.5 ? 'blind' : u < 0.8 ? 'line' : 'fill') : (u < 0.6 ? 'line' : 'fill');
  const [lx, ly] = lightXY(lightInfo);
  const L = norm3(lx, ly, 0.55); // a raking light, whatever the mood
  const narrow = { ...form, thick: form.thick * (0.38 + 0.2 * rnd()) };
  const foilC = lum(pal.acc) < 0.25 ? mixc(pal.acc, pal.c[4], 0.4) : pal.acc;
  const env = studioEnv({ ...pal, c: pal.c.map((c, i) => mixc(c, foilC, i === 0 ? 0.3 : 0.65)) }, 0.4, 2);
  const inset = 0.012 + 0.008 * rnd();
  if (!light) {
    // a dark card, but light enough for the relief to read even as a thumbnail
    const card = mixLab(pal.c[1], pal.c[2], 0.5 + 0.2 * rnd());
    ctx.save(); ctx.globalAlpha = 0.85;
    fillGrad(ctx, [[0, mixc(card, pal.c[2], 0.15)], [1, mixc(card, pal.c[0], 0.35)]]);
    ctx.restore();
  }
  if (raised) contactShadow(ctx, N, S, form, light ? 0.18 : 0.35, 0.012);
  const bg = ctx.getImageData(0, 0, N, N);
  const hi = light ? [255, 255, 255] : mixc(pal.c[3], [255, 255, 255], 0.3);
  const lo = light ? mixc(pal.ink, [0, 0, 0], 0.5) : [0, 0, 0];
  pixelPass(ctx, N, (d, R) => {
    const G = sampleForm(narrow, R, 1.1);
    for (let k = 0; k < R * R; k++) {
      const i = k % R, j = (k / R) | 0, o = k * 4;
      const bx = Math.min(N - 1, ((i + 0.5) / R) * N | 0), by = Math.min(N - 1, ((j + 0.5) / R) * N | 0), bo = (by * N + bx) * 4;
      let c = [bg.data[bo], bg.data[bo + 1], bg.data[bo + 2]];
      const m = G.M[k];
      if (m > 0) {
        let nx = G.NX[k], ny = G.NY[k];
        if (!raised) { nx = -nx; ny = -ny; }
        const nz = G.NZ[k];
        const delta = nx * L[0] + ny * L[1] + nz * L[2] - L[2]; // 0 on flat paper
        let e = delta > 0 ? mixc(c, hi, clamp(delta * (light ? 1.6 : 2.1))) : mixc(c, lo, clamp(-delta * (light ? 0.9 : 1.5)));
        // a debossed floor sits a touch darker, a raised top a touch lighter
        const top = clamp(G.H[k] * 1.4 - 0.3);
        e = mixc(e, raised ? hi : lo, top * (raised ? (light ? 0.04 : 0.22) : (light ? 0.07 : 0.3)));
        const x = (i + 0.5) / R, y = (j + 0.5) / R, D = G.D[k];
        if (foil === 'fill' || (foil === 'line' && Math.abs(D + inset) < 0.0045)) {
          const fm = foil === 'fill' ? clamp(0.5 - (D + 0.004) * R) : clamp(1 - Math.abs(D + inset) / 0.0045);
          const vz = nz;
          const r = env(2 * vz * nx, 2 * vz * ny, 2 * vz * vz - 1);
          const f = mixc(foilC, r, 0.55);
          const sparkle = 1 + 0.08 * perlin(x * 240, y * 240);
          e = mixc(e, [f[0] * sparkle, f[1] * sparkle, f[2] * sparkle], fm * 0.95);
        }
        c = mixc(c, e, m);
      }
      d[o] = c[0]; d[o + 1] = c[1]; d[o + 2] = c[2]; d[o + 3] = 255;
    }
  }, 0.75, 180);
}

export default {
  name: 'emboss', relief: 1.1, render,
  backdrops: ['flat', 'paper'],
  forms: ['blob', 'ring', 'pill', 'arch', 'flower', 'squiggle', 'spiral', 'crescent', 'shard', 'stack', 'geo', 'wave', 'links', 'drop', 'planet'],
  // one big pressed form is an empty card with a line on it: emboss is a surface of repeats
  comps: ['tile', 'field'],
  avoid: ['glitch', 'crt', 'dither', 'screen', 'lines', 'mosaic', 'vhs', 'print', 'reeded', 'motion'],
};
