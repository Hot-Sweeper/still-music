// halftone: the lit form printed as a dot screen. On paper two plates overprint: the accent
// plate gives the form its colour, the ink plate its shading and cast shadow, each on its own
// screen angle and a hair out of register. On a dark ground the dots glow instead, tones by light,
// with an accent plate along the shadow side. Where pieces of a repeat meet, the gap prints as
// a dark seam. Dots are counted in cover units, so the screen is
// the same at every size: coarse and graphic for hard songs, finer for soft ones.
import { clamp, mix, TAU, rgba, mixc } from '../kit.js';
import { sampleBig, falloff } from './_g1.js';
import { sample, shade, hash2, lightXY } from './_g2.js';

function render(ctx, N, S, form) {
  const { V, pal, light, rnd, lightInfo } = S;
  const R = 112;
  const G = sampleBig(form, R, 1.3, 0.7); // with a broad swell, so a bleeding form still shades across the frame
  const I = new Float32Array(R * R);
  const fall = falloff(S);
  for (let k = 0; k < R * R; k++) I[k] = shade(G.NX[k], G.NY[k], G.NZ[k], lightInfo, 0.3) * (0.6 + 0.5 * fall(((k % R) + 0.5) / R, (((k / R) | 0) + 0.5) / R));
  const [lx, ly] = lightXY(lightInfo);
  const off = 0.045;
  // a field of small copies gets a coarser screen: fine dots over fine pieces read as speckle
const cells = Math.round(clamp(46 - 18 * V.aggr - 8 * V.urban + 6 * V.calm + 6 * rnd(), 24, 52) * (S.comp.kind === 'field' ? 0.72 : 1));
  const cell = 1 / cells;
  const ang = (12 + 33 * rnd()) * (Math.PI / 180);
  const mis = cell * (0.22 + 0.2 * rnd());
  // what each plate prints at a point: [density 0..1]
  const at = (x, y) => {
    const m = sample(G.M, R, x, y);
    const i = sample(I, R, x, y);
    const ds = sample(G.D, R, x + lx * off, y + ly * off); // the form seen from the light: its shadow
    const sh = (1 - m) * clamp(1 - ds / 0.05) * clamp(1 + ds / 0.01);
    const d = sample(G.D, R, x, y);
    const seam = (1 - m) * Math.exp(-Math.max(0, d) / 0.012); // the gap right beside a piece
    return { m, i, sh, d, seam };
  };
  const plate = (angle, dx, dy, density, colorOf, op, bins = 1) => {
    const ca = Math.cos(angle), sa = Math.sin(angle);
    const paths = Array.from({ length: bins }, () => new Path2D());
    const used = new Array(bins).fill(false);
    const span = Math.ceil(cells * 0.75);
    for (let j = -span; j <= cells + span; j++) for (let i = -span; i <= cells + span; i++) {
      const gx = (i + 0.5) * cell - 0.5, gy = (j + 0.5) * cell - 0.5;
      const x = 0.5 + gx * ca - gy * sa + dx, y = 0.5 + gx * sa + gy * ca + dy;
      if (x < -cell || x > 1 + cell || y < -cell || y > 1 + cell) continue;
      const p = at(x - dx, y - dy);
      const [D, tone] = density(p, x, y);
      if (D < 0.02) continue;
      const r = cell * (light ? 0.64 : 0.56) * Math.sqrt(clamp(D)) * (0.94 + 0.12 * hash2(i * 7 + 3, j * 13 + 5));
      if (r * N < 0.35) continue;
      const b = Math.min(bins - 1, Math.floor((tone ?? 0) * bins));
      paths[b].moveTo(x + r, y);
      paths[b].arc(x, y, r, 0, TAU);
      used[b] = true;
    }
    const was = ctx.globalCompositeOperation;
    ctx.globalCompositeOperation = op;
    for (let b = 0; b < bins; b++) if (used[b]) { ctx.fillStyle = colorOf((b + 0.5) / bins); ctx.fill(paths[b]); }
    ctx.globalCompositeOperation = was;
  };
  if (light) {
    // paper: the colour plate, then the ink plate (shading and the cast shadow), both multiplied
    const colour = V.happy + V.warm > 0.6 ? pal.acc : mixc(pal.c[3], pal.acc, 0.35);
    plate(ang + Math.PI / 6, mis, mis * 0.6, (p) => [p.m * (0.5 + 0.5 * (1 - p.i)) + p.sh * 0.15], () => rgba(colour, 0.95), 'multiply');
    plate(ang, 0, 0, (p) => [p.m * Math.pow(1 - p.i, 1.25) * 0.95 + Math.max(p.sh * 0.6, p.seam * 0.5)], () => rgba(pal.ink, 0.92), 'multiply');
  } else {
    // dark: a faint screen over the ground, glowing dots for the lit form, an accent plate on its shadow side
    plate(ang, 0, 0, (p, x, y) => {
      // the ground's faint screen stops short of each piece: a clean dark seam, no haze
      return [p.m * (0.08 + 0.92 * Math.pow(p.i, 1.15)) + 0.06 * (1 - p.m) * (1 - p.seam), p.m * p.i];
    }, (t) => rgba(pal.tone(0.4 + 0.6 * t)), 'source-over', 5);
    plate(ang + Math.PI / 6, mis, mis * 0.6, (p) => [p.m * clamp(1 - p.i * 1.4) * 0.55], () => rgba(lightInfo?.L2 ? pal.acc2 : pal.acc, 0.85), 'lighter');
  }
}

export default {
  name: 'halftone', relief: 1.3, print: true, render,
  backdrops: ['paper', 'flat', 'grid', 'rays'],
  forms: ['blob', 'ring', 'pill', 'arch', 'flower', 'crescent', 'shard', 'stack', 'geo', 'splash', 'links', 'drop', 'planet', 'spiral', 'squiggle', 'wave'],
  avoid: ['screen', 'dither', 'mosaic'],
};
