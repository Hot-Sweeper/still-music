// synthwave: a wireframe landscape running to the horizon under a big striped sun. The valley in
// the middle stays flat, the hills at the sides rise with the song's energy; the grid glows in the
// accent, the sun fades from the warm accent to the bright tone and is cut by bars that thicken
// towards its base. Stars or haze above.
import { clamp, mix, sig, fbm, mixc, rgba, fillGrad, glow, bloom, TAU } from '../kit.js';
import { stars } from './_g4.js';

function draw(ctx, N, S) {
  const { z, V, pal, comp, rnd } = S;
  const kind = comp.kind;
  const hy = kind === 'bleed' ? 0.62 : kind === 'horizon' ? clamp(comp.horizon + 0.05, 0.48, 0.62) : 0.56;
  const sx = kind === 'thirds' ? comp.x : 0.5, sr = kind === 'bleed' ? 0.36 : 0.2 + 0.06 * sig(z[2]);
  const sky0 = mixc(pal.c[0], [0, 0, 0], 0.3), sky1 = mixc(pal.c[1], pal.c[2], 0.45);
  fillGrad(ctx, [[0, sky0], [hy * 0.8, mixc(sky0, sky1, 0.6)], [hy, sky1], [hy + 0.001, pal.c[0]], [1, mixc(pal.c[0], [0, 0, 0], 0.4)]]);
  stars(ctx, N, S, 140, 0, hy * 0.7, 2);
  // the sun
  const sy = hy - sr * (0.35 + 0.35 * sig(z[3]));
  glow(ctx, sx, sy, sr * 2.6, pal.acc, 0.3, 'lighter');
  ctx.save();
  ctx.beginPath();
  ctx.rect(0, 0, 1, hy);
  ctx.clip();
  const g = ctx.createLinearGradient(0, sy - sr, 0, sy + sr);
  g.addColorStop(0, rgba(mixc(pal.acc2, pal.c[4], 0.25)));
  g.addColorStop(0.55, rgba(pal.acc));
  g.addColorStop(1, rgba(mixc(pal.acc, pal.c[2], 0.5)));
  ctx.fillStyle = g;
  ctx.beginPath();
  ctx.arc(sx, sy, sr, 0, TAU);
  ctx.fill();
  // bars cut out of the lower half, thicker towards the base
  ctx.globalCompositeOperation = 'destination-out';
  const bars = 5 + Math.round(V.T * 4);
  for (let i = 0; i < bars; i++) {
    const t = i / bars;
    const y = sy + sr * (0.1 + 0.9 * t);
    const h = sr * 0.02 + sr * 0.11 * t;
    ctx.fillRect(sx - sr - 0.01, y, sr * 2 + 0.02, h);
  }
  ctx.restore();
  // repaint the sky through the bars
  ctx.save();
  ctx.globalCompositeOperation = 'destination-over';
  fillGrad(ctx, [[0, sky0], [hy * 0.8, mixc(sky0, sky1, 0.6)], [hy, sky1], [hy + 0.001, pal.c[0]], [1, pal.c[0]]]);
  ctx.restore();
  // haze on the horizon
  const hz = ctx.createLinearGradient(0, hy - 0.08, 0, hy + 0.02);
  hz.addColorStop(0, rgba(pal.acc, 0));
  hz.addColorStop(1, rgba(mixc(pal.acc, pal.c[3], 0.4), 0.35));
  ctx.fillStyle = hz;
  ctx.fillRect(0, hy - 0.08, 1, 0.1);
  // far mountains in front of the sun's foot, now and then
  if (rnd() < 0.55) {
    const pts = [];
    for (let k = 0; k <= 60; k++) {
      const x = k / 60, m = Math.pow(Math.abs(x - sx) * 1.6, 0.8);
      pts.push([x, hy - (0.02 + 0.12 * clamp(m) * (0.4 + 0.9 * fbm(x * 5 + z[6] * 3, 3.3, 3)))]);
    }
    ctx.beginPath();
    ctx.moveTo(0, hy + 0.002);
    pts.forEach(([x, y]) => ctx.lineTo(x, y));
    ctx.lineTo(1, hy + 0.002);
    ctx.fillStyle = rgba(mixc(pal.c[0], pal.c[1], 0.5));
    ctx.fill();
    ctx.strokeStyle = rgba(mixc(pal.acc2, pal.c[3], 0.5), 0.85);
    ctx.lineWidth = Math.max(1, N / 320) / N;
    ctx.beginPath();
    pts.forEach(([x, y], k) => (k ? ctx.lineTo(x, y) : ctx.moveTo(x, y)));
    ctx.stroke();
  }
  // the terrain: rows from far to near, each filled (to hide what is behind) and stroked
  const rows = 26, cols = 26, camH = 0.55, f = 0.9;
  const hill = 0.25 + 0.5 * V.E + 0.25 * V.aggr;
  const ox = z[4] * 3 + 5, oz = z[5] * 3;
  const H = (xw, zw) => {
    const side = clamp((Math.abs(xw) - 0.5) / 1.6);
    return side * side * hill * (0.4 + 1.2 * fbm(xw * 0.6 + ox, zw * 0.35 + oz, 3));
  };
  const P = (xw, zw) => { const zz = 0.32 + zw; return [0.5 + (xw * f) / zz, hy + ((camH - H(xw, zw)) * f * 0.45) / zz]; };
  const zs = Array.from({ length: rows }, (_, k) => 30 * Math.pow(1 - k / rows, 2.2));
  const xs = Array.from({ length: cols + 1 }, (_, k) => (k / cols - 0.5) * 9);
  const line = mixc(pal.acc, pal.c[3], 0.3);
  const lw = Math.max(1, N / 300) / N;
  const fillC = rgba(mixc(pal.c[0], [0, 0, 0], 0.2));
  for (let r = 0; r < rows - 1; r++) {
    const za = zs[r], zb = zs[r + 1];
    const fade = clamp(1 - za / 30) * 0.9 + 0.1;
    for (let c = 0; c < cols; c++) {
      const a = P(xs[c], za), b = P(xs[c + 1], za), cc = P(xs[c + 1], zb), d = P(xs[c], zb);
      ctx.beginPath();
      ctx.moveTo(...a); ctx.lineTo(...b); ctx.lineTo(...cc); ctx.lineTo(...d); ctx.closePath();
      ctx.fillStyle = fillC;
      ctx.fill();
      ctx.strokeStyle = rgba(line, 0.25 + 0.7 * fade);
      ctx.lineWidth = lw * (0.6 + 1.2 * fade);
      ctx.stroke();
    }
  }
  bloom(ctx, N, 0.4, 1.2);
}

export default { name: 'synthwave', ground: 'dark', comps: ['horizon', 'centre', 'thirds', 'bleed', 'framed'], avoid: ['paper', 'print', 'mosaic'], draw };
