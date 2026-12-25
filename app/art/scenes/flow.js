// flow: lines following one field, like iron filings or wind on a map. Lines start on a jittered
// grid, never cross much (they all follow the same smooth field), taper at both ends and take
// their colour from bands of the field. Dark: glowing lines; light: ink on paper. A vortex pulls
// the field around the subject for centred songs; fast songs get more, shorter, sharper lines.
import { clamp, mix, sig, fbm, perlin, mixc, rgba, fillGrad, bloom, rng, TAU } from '../kit.js';

function draw(ctx, N, S) {
  const { z, V, pal, comp, light } = S;
  const kind = comp.kind;
  const R = rng(S.seed ^ 0xf10f);
  const grid = 11 + Math.round(V.T * 4 + V.chaos * 4); // sparse: each line has room to breathe
  const steps = Math.round(110 - 30 * V.chaos - 15 * V.T);
  const step = 0.007;
  const fr = 1.1 + 1.1 * sig(z[6]) + 0.8 * V.chaos;
  const ox = z[7] * 2 + 130, oy = z[8] * 2 + 130;
  const base = Math.atan2(z[9], z[10]);
  const vortex = kind === 'centre' || kind === 'thirds';
  const cx = comp.x, cy = comp.y, swirl = (z[3] > 0 ? 1 : -1);
  const bands = light
    ? [pal.ink, mixc(pal.ink, pal.c[2], 0.5), pal.acc]
    : [pal.c[4], pal.c[3], pal.acc];
  if (light) fillGrad(ctx, [[0, mixc(pal.paper, [255, 255, 255], 0.2)], [1, pal.paper]]);
  else fillGrad(ctx, [[0, mixc(pal.c[1], pal.c[0], 0.5)], [1, mixc(pal.c[0], [0, 0, 0], 0.3)]]);
  const angle = (x, y) => {
    let a = base + (fbm(x * fr + ox, y * fr + oy, 3) - 0.5) * TAU * (kind === 'bleed' ? 1.6 : 1.1);
    if (kind === 'diagonal') a = (comp.flip ? -0.78 : 0.78) + (fbm(x * fr + ox, y * fr + oy, 3) - 0.5) * 2;
    if (vortex) {
      const dx = x - cx, dy = y - cy, d2 = dx * dx + dy * dy;
      const w = Math.exp(-d2 / 0.06);
      const at = Math.atan2(dy, dx) + (Math.PI / 2) * swirl + 0.25 * swirl;
      const vx = mix(Math.cos(a), Math.cos(at), w), vy = mix(Math.sin(a), Math.sin(at), w);
      a = Math.atan2(vy, vx);
    }
    return a;
  };
  ctx.lineCap = 'round';
  ctx.lineJoin = 'round';
  if (!light) ctx.globalCompositeOperation = 'lighter';
  const wid0 = (light ? 2.0 : 1.8) * (1.2 - 0.5 * V.aggr) / 256;
  for (let gj = 0; gj < grid; gj++) for (let gi = 0; gi < grid; gi++) {
    let x = (gi + R()) / grid * 1.1 - 0.05, y = (gj + R()) / grid * 1.1 - 0.05;
    const band = Math.floor(clamp(fbm(x * 1.6 + 40, y * 1.6, 2)) * bands.length * 1.4) % bands.length;
    const col = bands[band];
    const pts = [[x, y]];
    for (let s = 0; s < steps; s++) {
      const a = angle(x, y);
      x += Math.cos(a) * step; y += Math.sin(a) * step;
      pts.push([x, y]);
      if (vortex && (x - cx) ** 2 + (y - cy) ** 2 < 0.0004) break;
    }
    const w = wid0 * (0.6 + 1.2 * R());
    const al = light ? 0.8 : 0.5;
    // tapered: three passes, thick in the middle third
    for (let p = 0; p < 3; p++) {
      const a0 = Math.floor((pts.length * p) / 3), a1 = Math.min(pts.length - 1, Math.floor((pts.length * (p + 1)) / 3) + 1);
      ctx.strokeStyle = rgba(col, al * (p === 1 ? 1 : 0.7));
      ctx.lineWidth = w * (p === 1 ? 1.3 : 0.7);
      ctx.beginPath();
      ctx.moveTo(pts[a0][0], pts[a0][1]);
      for (let k = a0 + 1; k <= a1; k++) ctx.lineTo(pts[k][0], pts[k][1]);
      ctx.stroke();
    }
  }
  ctx.globalCompositeOperation = 'source-over';
  if (!light) bloom(ctx, N, 0.35);
}

export default { name: 'flow', ground: 'any', comps: ['bleed', 'centre', 'thirds', 'diagonal', 'framed', 'symmetric'], draw };
