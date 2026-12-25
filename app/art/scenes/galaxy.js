// galaxy: a spiral galaxy far bigger than the frame, made of thousands of additive points: a
// bright bloomed core, winding arms with dark dust lanes on their inner edges, knots of young blue
// star clusters, and field stars in front for depth. Diagonal songs see it nearly edge on, a thin
// disc cutting the frame corner to corner with a dark lane down its middle. Busy songs get more
// arms and a tighter wind. Point counts are fixed, so every size shows the same sky.
import { clamp, sig, fbm, mixc, mixLab, fillGrad, glow, bloom, rng, TAU } from '../kit.js';
import { stars, accum, drawAccum } from './_g4.js';

function draw(ctx, N, S) {
  const { z, V, pal, comp } = S;
  const R = rng(S.seed ^ 0x6a1a);
  const kind = comp.kind, flip = comp.flip ? -1 : 1;
  const edge = kind === 'diagonal';
  const arms = 2 + Math.round(clamp(V.chaos * 2 + V.E + R() * 0.8, 0, 2));
  const wind = 0.3 + 0.28 * sig(z[6]) + 0.12 * V.aggr; // pitch: smaller winds tighter
  const tilt = edge ? 0.2 + 0.06 * sig(z[7]) : kind === 'bleed' ? 0.55 + 0.35 * sig(z[7]) : 0.5 + 0.4 * sig(z[7]);
  const rot = edge ? 0.72 * flip : kind === 'bleed' ? -0.35 * flip + z[8] * 0.3 : z[8] * 0.8;
  const size = edge ? 0.95 : kind === 'bleed' ? 1.0 : 0.66;
  const cx = kind === 'bleed' ? 0.5 + 0.2 * flip : edge ? 0.5 : 0.5, cy = kind === 'bleed' ? 0.56 : 0.5;
  const ca = Math.cos(rot), sa = Math.sin(rot);
  const sky0 = mixc(pal.c[0], [0, 0, 0], 0.6), sky1 = mixc(pal.c[0], [0, 0, 0], 0.25);
  fillGrad(ctx, [[0, sky0], [1, sky1]]);
  glow(ctx, cx, cy, size * 1.3, mixLab(pal.c[1], pal.c[0], 0.3), 0.6);
  stars(ctx, N, S, 140, 0, 1, 5);
  const RR = Math.round(Math.min(N, Math.max(160, N * 0.75)));
  const A = accum(RR);
  const core = mixLab(pal.c[4], pal.acc2, 0.3), arm = mixLab(pal.c[3], pal.acc, 0.25), young = mixLab(pal.acc, [235, 240, 255], 0.35);
  const put = (u, v, c, w, thick = 0) => {
    const x = u * size, y = v * size * Math.max(tilt, thick);
    A.splat(cx + x * ca - y * sa, cy + x * sa + y * ca, c, w);
  };
  // cluster knots along the arms
  const knots = [];
  for (let i = 0; i < 46; i++) {
    const k = Math.floor(R() * arms), r = 0.2 + R() * 0.7;
    const a = (k / arms) * TAU + Math.log(r) / wind + (R() - 0.5) * 0.15;
    knots.push([Math.cos(a) * r, Math.sin(a) * r]);
  }
  const n = 16000;
  for (let i = 0; i < n; i++) {
    const t = R();
    if (t < 0.2) {
      // the bulge: dense, warm, a little thicker than the disc
      const r = Math.pow(R(), 2.4) * 0.3, a = R() * TAU;
      put(Math.cos(a) * r, Math.sin(a) * r, core, 1.0, edge ? 0.5 : 0);
    } else if (t < 0.27) {
      const [kx, ky] = knots[Math.floor(R() * knots.length)];
      const r = 0.012 * Math.sqrt(-Math.log(1 - R() * 0.999));
      const a = R() * TAU;
      put(kx + Math.cos(a) * r, ky + Math.sin(a) * r, young, 1.6);
    } else {
      const k = Math.floor(R() * arms);
      const r = 0.07 + Math.pow(R(), 0.8) * 0.93;
      const a = (k / arms) * TAU + Math.log(r) / wind;
      const spread = (R() + R() + R() - 1.5) * (0.2 + 0.28 * r) * (0.75 + 0.5 * V.dreamy);
      const aa = a + spread;
      const dust = fbm(Math.cos(aa) * r * 5 + 20, Math.sin(aa) * r * 5, 3);
      if ((dust < 0.4 || (spread < -0.02 && spread > -0.1)) && R() < 0.8) continue; // dust lanes on the inner edge
      const u = Math.cos(aa) * r, v = Math.sin(aa) * r;
      // edge on: a dark lane down the middle of the disc
      if (edge && Math.abs(v * tilt + 0.006) < 0.016 * (1.2 - r) && R() < 0.9) continue;
      const blue = R() < 0.1;
      put(u, v, blue ? young : mixc(arm, core, Math.exp(-r * 3.2)), blue ? 2.2 : 1.05 * (1 - r * 0.45));
    }
  }
  drawAccum(ctx, N, A, clamp(0.45 * (size * size * tilt) / 0.25, 0.16, 0.95), 0.9);
  glow(ctx, cx, cy, size * (edge ? 0.22 : 0.16), core, 0.45, 'lighter');
  glow(ctx, cx, cy, size * 0.05, [255, 250, 240], 0.5, 'lighter');
  // a few bright foreground stars with soft halos, for depth
  const F = rng(S.seed ^ 0x77f1);
  for (let i = 0; i < 5; i++) {
    const x = F(), y = F();
    glow(ctx, x, y, 0.018 + 0.02 * F(), mixc(pal.c[4], [255, 255, 255], 0.5), 0.55, 'lighter');
  }
  bloom(ctx, N, 0.55, 1.2);
}

export default { name: 'galaxy', ground: 'dark', comps: ['bleed', 'diagonal', 'centre'], avoid: ['paper', 'print'], draw };
