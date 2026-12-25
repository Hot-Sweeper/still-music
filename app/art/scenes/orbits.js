// orbits: a lit planet in tilted rings. The rings are many fine bands with gaps (like Saturn's),
// pass behind the planet at the top and in front at the bottom, and the planet's shadow falls
// across them. A thin atmosphere glows on the lit edge; a small moon now and then. Busy songs
// get dashed rings in time with the beat.
import { clamp, mix, sig, fbm, mixc, rgba, fillGrad, glow, bloom, rng, TAU } from '../kit.js';
import { stars } from './_g4.js';

function draw(ctx, N, S) {
  const { z, V, pal, comp, light } = S;
  const kind = comp.kind;
  const R = rng(S.seed ^ 0x0b17);
  // always full frame: a planet cropped by the frame with rings sweeping across it (bleed), a
  // planet in one corner with rings cutting the frame diagonally, or standing on the ringed world
  // itself, its rings arching over the horizon into the sky (horizon)
  const big = kind === 'bleed', diag = kind === 'diagonal', hor = kind === 'horizon';
  const flip = comp.flip ? -1 : 1;
  const cx = big ? 0.5 - 0.24 * flip : diag ? 0.5 - 0.36 * flip : 0.5 + 0.08 * flip;
  const r0 = big ? 0.44 : diag ? 0.4 : 1.15;
  const cy = big ? 0.72 : diag ? 0.84 : clamp(comp.horizon + 0.12, 0.6, 0.78) + r0;
  const tilt = hor ? 0.86 + 0.08 * sig(z[10]) : diag ? 0.3 + 0.15 * sig(z[10]) : 0.2 + 0.2 * sig(z[10]);
  const rot = hor ? 0.06 * Math.tanh(z[11]) : diag ? -0.55 * flip + 0.1 * Math.tanh(z[11]) : Math.tanh(z[11]) * 0.25 + 0.3 * flip;
  const la = -2.3 + 0.8 * Math.tanh(z[4] * 0.7), lx = Math.cos(la), ly = Math.sin(la);
  const inner = r0 * (hor ? 1.12 : 1.25), outer = r0 * (hor ? 1.45 + 0.15 * sig(z[9]) : 2.1 + 0.5 * sig(z[9]));
  const bg0 = light ? pal.paper : mixc(pal.c[0], [0, 0, 0], 0.4);
  fillGrad(ctx, [[0, bg0], [1, light ? mixc(pal.paper, pal.c[3], 0.2) : mixc(pal.c[1], pal.c[0], 0.5)]]);
  if (!light) stars(ctx, N, S, 170, 0, 1, 7);
  if (!light && !hor) glow(ctx, cx, cy, r0 * 2.6, pal.c[2], 0.35);
  // ring bands: fine rings with gaps
  const bands = [];
  let r = inner;
  while (r < outer) {
    const w = (outer - inner) * (0.02 + 0.07 * R());
    if (R() > 0.18) bands.push({ r: r + w / 2, w, t: 0.35 + 0.6 * R(), acc: R() < 0.1 });
    r += w * (1 + (R() < 0.15 ? 1.5 : 0.1));
  }
  const dashed = V.Pu > 0.65 && V.E > 0.5 && diag;
  const ca = Math.cos(rot), sa = Math.sin(rot);
  const ring = (front) => {
    for (const b of bands) {
      const col = b.acc ? pal.acc : light ? mixc(pal.ptone(0.4 + 0.4 * b.t), pal.ink, 0.1) : pal.tone(b.t);
      ctx.strokeStyle = rgba(col, front ? 0.9 : 0.55);
      ctx.lineWidth = Math.max(b.w * 0.9, 0.8 / N);
      if (dashed && b.acc) { const seg = (TAU * b.r) / 48; ctx.setLineDash([seg * 0.5, seg * 0.5]); } else ctx.setLineDash([]);
      ctx.beginPath();
      ctx.ellipse(cx, cy, b.r, b.r * tilt, rot, front ? 0 : Math.PI, front ? Math.PI : TAU);
      ctx.stroke();
    }
    ctx.setLineDash([]);
  };
  ring(false);
  // the planet: lit sphere with bands of weather
  const sx = cx + lx * r0 * 0.45, sy = cy + ly * r0 * 0.45;
  const g = ctx.createRadialGradient(sx, sy, r0 * 0.05, cx, cy, r0);
  const p = light ? [pal.c[3], pal.c[2], pal.c[1], pal.ink] : [mixc(pal.c[4], pal.c[3], 0.4), pal.c[3], pal.c[2], pal.c[1]];
  g.addColorStop(0, rgba(p[0])); g.addColorStop(0.3, rgba(p[1])); g.addColorStop(0.7, rgba(p[2])); g.addColorStop(1, rgba(p[3]));
  ctx.fillStyle = g;
  ctx.beginPath(); ctx.arc(cx, cy, r0, 0, TAU); ctx.fill();
  ctx.save();
  ctx.beginPath(); ctx.arc(cx, cy, r0, 0, TAU); ctx.clip();
  // weather bands, following the ring's tilt
  const nb = 5 + Math.floor(R() * 5);
  for (let i = 0; i < nb; i++) {
    const y = (i / nb - 0.5) * 2 * r0 + R() * 0.01;
    ctx.fillStyle = rgba(i % 2 ? pal.acc2 : p[3], 0.08 + 0.1 * R());
    ctx.save(); ctx.translate(cx, cy); ctx.rotate(rot);
    ctx.fillRect(-r0, y, 2 * r0, r0 * (0.06 + 0.12 * R()));
    ctx.restore();
  }
  // night side
  const sh = ctx.createRadialGradient(cx + lx * r0 * 0.6, cy + ly * r0 * 0.6, r0 * 0.6, cx, cy, r0 * 1.15);
  sh.addColorStop(0, 'rgba(0,0,0,0)'); sh.addColorStop(1, `rgba(0,0,0,${light ? 0.35 : 0.6})`);
  ctx.fillStyle = sh; ctx.fillRect(cx - r0, cy - r0, 2 * r0, 2 * r0);
  ctx.restore();
  // atmosphere on the lit edge
  if (!light) {
    ctx.save();
    ctx.globalCompositeOperation = 'lighter';
    const at = ctx.createRadialGradient(cx - lx * r0 * 0.1, cy - ly * r0 * 0.1, r0 * 0.92, cx, cy, r0 * 1.1);
    at.addColorStop(0, rgba(pal.acc, 0)); at.addColorStop(0.5, rgba(mixc(pal.acc, pal.c[4], 0.4), 0.5)); at.addColorStop(1, rgba(pal.acc, 0));
    ctx.fillStyle = at;
    ctx.beginPath(); ctx.arc(cx, cy, r0 * 1.1, 0, TAU); ctx.fill();
    ctx.restore();
  }
  ring(true);
  // a moon
  if (R() < 0.5) {
    const ma = R() * TAU, md = outer * (1.2 + 0.3 * R()), mr = r0 * (0.12 + 0.08 * R());
    const mx = cx + Math.cos(ma) * md * ca - Math.sin(ma) * md * tilt * sa, my = cy + Math.cos(ma) * md * sa + Math.sin(ma) * md * tilt * ca;
    if (mx > 0.05 && mx < 0.95 && my > 0.05 && my < 0.95) {
      const mg = ctx.createRadialGradient(mx + lx * mr * 0.4, my + ly * mr * 0.4, mr * 0.1, mx, my, mr);
      mg.addColorStop(0, rgba(light ? pal.c[2] : pal.c[4])); mg.addColorStop(1, rgba(light ? pal.ink : pal.c[1]));
      ctx.fillStyle = mg; ctx.beginPath(); ctx.arc(mx, my, mr, 0, TAU); ctx.fill();
    }
  }
  if (!light) bloom(ctx, N, 0.3);
}

export default { name: 'orbits', ground: 'any', comps: ['bleed', 'diagonal', 'horizon'], draw };
