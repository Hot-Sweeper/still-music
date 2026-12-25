// ridges: layered mountain ridges under a sun or moon, far ones lost in haze, fog pooling in each
// valley, rim light on the ridgelines near the light. On paper it becomes an ink wash: grey
// layers, the disc in the accent. Calm songs: few soft layers; hard songs: sharper, higher peaks.
import { clamp, mix, sig, fbm, ridged, mixc, rgba, fillGrad, glow, bloom, TAU, mixLab } from '../kit.js';
import { stars } from './_g4.js';

function draw(ctx, N, S) {
  const { z, V, pal, comp, light, rnd } = S;
  const kind = comp.kind;
  const L = 4 + Math.round(clamp(sig(z[9]) * 2 + V.T * 2, 0, 3));
  const hy = kind === 'horizon' ? clamp(comp.horizon - 0.04, 0.3, 0.58) : kind === 'bleed' ? 0.4 : 0.4 + 0.12 * sig(z[5]);
  const sx = kind === 'thirds' ? comp.x : 0.5 + 0.22 * Math.tanh(z[0] * 0.6);
  const sr = (kind === 'bleed' ? 0.16 : 0.07) + 0.05 * sig(z[2]);
  const sy = Math.max(sr + 0.05, hy - 0.06 - sr * (0.4 + 1.6 * sig(z[1])));
  const ox = z[3] * 2 + 70, oy = z[6] * 2;
  const sharp = clamp(0.3 + 0.6 * V.aggr + 0.2 * V.E - 0.3 * V.calm);
  const sky0 = light ? pal.paper : mixc(pal.c[0], [0, 0, 0], 0.2), sky1 = light ? mixLab(pal.paper, pal.c[3], 0.3) : mixc(pal.c[1], pal.c[2], 0.35);
  fillGrad(ctx, [[0, sky0], [hy, sky1], [1, sky1]]);
  if (!light && V.dark > 0.4) stars(ctx, N, S, 120, 0, hy * 0.8, 4);
  const sunC = light ? pal.acc : mixc(pal.c[4], pal.acc, 0.25);
  glow(ctx, sx, sy, 0.75, light ? pal.c[3] : pal.c[3], light ? 0.25 : 0.45);
  ctx.fillStyle = rgba(sunC);
  ctx.beginPath(); ctx.arc(sx, sy, sr, 0, TAU); ctx.fill();
  if (!light) glow(ctx, sx, sy, sr * 2.4, sunC, 0.4, 'lighter');
  const haze = light ? mixLab(pal.paper, pal.c[3], 0.45) : mixc(pal.c[2], pal.c[3], 0.35);
  const far = light ? mixc(haze, sky1, 0.35) : mixc(mixc(haze, pal.c[3], 0.2), sky1, 0.45), near = light ? mixc(pal.ink, pal.c[1], 0.3) : mixc(pal.c[1], pal.c[0], 0.85);
  const baseOf = (d) => hy + 0.03 + (1 - hy) * 0.88 * Math.pow(d, 1.25);
  for (let i = 0; i < L; i++) {
    const d = i / (L - 1);
    const base = baseOf(d), next = i < L - 1 ? baseOf((i + 1) / (L - 1)) : 1.05;
    const amp = mix(0.22, 0.1, d) * (0.75 + 0.45 * sig(z[4])) * (0.85 + 0.3 * sharp) * (kind === 'bleed' ? 1.35 : 1);
    const freq = mix(2.6, 1.3, d) * (0.85 + 0.3 * sharp);
    const ys = [];
    let yTop = 1;
    for (let k = 0; k <= 96; k++) {
      const x = k / 96;
      const soft = fbm(x * freq + ox + i * 3.7, oy + i * 1.9, 4);
      const hard = ridged(x * freq + ox + 9.1, oy + i * 2.7, 3);
      const y = base - amp * mix(soft, hard, sharp) * 1.3;
      ys.push(y);
      if (y < yTop) yTop = y;
    }
    const col = mixc(far, near, Math.pow(d, 0.7));
    const fogC = mixc(col, haze, light ? 0.55 : 0.35 * (1 - d) + 0.08);
    const g = ctx.createLinearGradient(0, yTop, 0, Math.max(yTop + 0.02, next));
    g.addColorStop(0, rgba(col));
    g.addColorStop(1, rgba(fogC));
    ctx.fillStyle = g;
    ctx.beginPath();
    ctx.moveTo(0, 1.02);
    ys.forEach((y, k) => ctx.lineTo(k / 96, y));
    ctx.lineTo(1, 1.02);
    ctx.closePath();
    ctx.fill();
    // mist lying in the valley in front of this ridge
    if (i < L - 1) {
      const m = ctx.createLinearGradient(0, next - 0.09, 0, next + 0.01);
      m.addColorStop(0, rgba(haze, 0));
      m.addColorStop(1, rgba(haze, light ? 0.5 : 0.28 * (1 - d)));
      ctx.fillStyle = m;
      ctx.fillRect(0, next - 0.09, 1, 0.1);
    }
    if (i < 2 && !light) {
      const rim = ctx.createLinearGradient(sx - 0.45, 0, sx + 0.45, 0);
      const rc = mixc(pal.c[4], pal.acc, 0.25);
      rim.addColorStop(0, rgba(rc, 0));
      rim.addColorStop(0.5, rgba(rc, i ? 0.4 : 0.9));
      rim.addColorStop(1, rgba(rc, 0));
      ctx.strokeStyle = rim;
      ctx.lineWidth = 1.3 / N + 0.0015;
      ctx.beginPath();
      ys.forEach((y, k) => (k ? ctx.lineTo(k / 96, y) : ctx.moveTo(0, y)));
      ctx.stroke();
    }
  }
  // birds, now and then, for quiet songs
  if (V.calm > 0.4 && rnd() < 0.4) {
    ctx.strokeStyle = rgba(light ? pal.ink : pal.c[0], 0.8);
    ctx.lineWidth = Math.max(1, N / 300) / N;
    for (let b = 0; b < 3; b++) {
      const x = sx + 0.1 + b * 0.04 + rnd() * 0.03, y = sy + 0.05 + rnd() * 0.05, w = 0.012;
      ctx.beginPath(); ctx.moveTo(x - w, y - w * 0.4); ctx.quadraticCurveTo(x - w * 0.4, y - w * 0.6, x, y); ctx.quadraticCurveTo(x + w * 0.4, y - w * 0.6, x + w, y - w * 0.4); ctx.stroke();
    }
  }
  if (!light) bloom(ctx, N, 0.28);
}

export default { name: 'ridges', ground: 'any', comps: ['horizon', 'centre', 'thirds', 'bleed', 'framed'], draw };
