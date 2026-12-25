// dunes: sand shaped by one wind. Seen from above (bleed, diagonal, centre) it is a field of
// crescent crests, each with a lit face and a shadow face split by a sharp line; seen from the
// ground (horizon, thirds) it is rows of dunes under a big low sun. A low sun makes long shadows
// for calm songs; hard songs get a higher, harsher light and sharper crests.
import { clamp, mix, smooth, sig, fbm, ridged, perlin, pixelPass, mixc, fillGrad, glow, bloom, TAU, mixLab } from '../kit.js';

function aerial(ctx, N, S) {
  const { z, V, pal, comp } = S;
  const a = (comp.kind === 'diagonal' ? 0.78 : 0.15) * (comp.flip ? -1 : 1) + 0.25 * Math.tanh(z[2]);
  const ca = Math.cos(a), sa = Math.sin(a);
  const f = (comp.kind === 'bleed' ? 3.4 : 4.4) + 2 * sig(z[3]) + 1.4 * V.T; // crests across the square
  const ox = z[4] * 4 + 9, sw = 1.6 + 1.4 * sig(z[5]); // sinuosity
  const c0 = 0.66 + 0.12 * sig(z[6]); // where the crest sits in a dune: long lit back, short slip face
  const shadow = mixLab(mixc(pal.c[1], pal.c[0], 0.35), pal.acc2, 0.15), mid = pal.c[2];
  const lit = mixc(pal.c[3], pal.c[2], 0.2), peak = mixc(pal.c[4], pal.c[3], 0.35);
  const ramp = (b) => b < 0.5 ? mixc(shadow, mid, smooth(0, 0.5, b)) : b < 0.82 ? mixc(mid, lit, smooth(0.5, 0.82, b)) : mixc(lit, peak, smooth(0.82, 1, b));
  const contrast = 0.75 + 0.35 * V.aggr - 0.2 * V.calm;
  pixelPass(ctx, N, (d, R) => {
    const soft = Math.max(0.02, 1.3 * f / R);
    for (let j = 0; j < R; j++) for (let i = 0; i < R; i++) {
      const x = (i + 0.5) / R - 0.5, y = (j + 0.5) / R - 0.5;
      const u = x * ca + y * sa, v = -x * sa + y * ca;
      const wq = fbm(u * 1.3 + ox, v * 1.3 - ox, 3), wr = fbm(u * 2.6 - ox, v * 2 + ox, 2);
      const t = v * f + (wq - 0.5) * 2.4 + 0.3 * Math.sin(u * f * 0.5 * sw + wr * 4);
      const cell = Math.floor(t), p = t - cell;
      const amp = smooth(0.32, 0.6, fbm(u * 1.7 + cell * 3.7, cell * 1.3 + ox, 2));
      const wind = 0.38 + 0.52 * Math.pow(smooth(0, c0, p), 0.8); // gentle back slope, brightening to the crest
      const slip = 0.12 + 0.22 * (p - c0) / (1 - c0); // steep face in shadow, bounce light at its foot
      let b = mix(wind, slip, smooth(c0 - soft * 0.5, c0 + soft * 0.5, p));
      b += 0.25 * Math.exp(-(((c0 - p) / (soft * 1.6)) ** 2)) * (p < c0 ? 1 : 0); // sunlit lip
      const rip = Math.sin((v * f * 11 + wq * 18 + wr * 6) * TAU) * 0.035 * (p < c0 ? 1 : 0.3);
      b = mix(0.55, 0.55 + (b - 0.55) * contrast, amp) + rip;
      const c = ramp(clamp(b));
      const m = 0.92 + 0.16 * (0.5 - y) * 0.5;
      const o = (j * R + i) * 4;
      d[o] = c[0] * m; d[o + 1] = c[1] * m; d[o + 2] = c[2] * m; d[o + 3] = 255;
    }
  }, 0.55, 140);
}

function ground(ctx, N, S) {
  const { z, V, pal, comp, rnd } = S;
  const hy = comp.kind === 'horizon' ? clamp(comp.horizon, 0.4, 0.62) : 0.55;
  const sx = comp.kind === 'thirds' ? comp.x : 0.5 + 0.18 * Math.tanh(z[0]);
  const sr = 0.13 + 0.07 * sig(z[2]);
  const sy = hy - sr * (0.2 + 0.7 * sig(z[1]));
  const sky0 = mixc(pal.c[1], pal.c[0], 0.3), sky1 = mixc(pal.c[3], pal.acc2, 0.25);
  fillGrad(ctx, [[0, sky0], [hy, sky1], [1, pal.c[1]]]);
  glow(ctx, sx, sy, 0.7, pal.c[3], 0.6);
  ctx.fillStyle = `rgb(${mixc(pal.c[4], pal.acc2, 0.3).map(Math.round).join(',')})`;
  ctx.beginPath(); ctx.arc(sx, sy, sr, 0, TAU); ctx.fill();
  glow(ctx, sx, sy, sr * 2.2, pal.c[4], 0.45, 'lighter');
  // rows of dunes, far to near; each crest splits a lit face (towards the sun) from a shadow face
  const rows = 4 + Math.round(rnd() * 2 + V.T * 1.5);
  const ox = z[4] * 3 + 3;
  for (let r = 0; r < rows; r++) {
    const d = r / (rows - 1);
    const base = hy + 0.01 + (1 - hy) * 0.95 * Math.pow(d, 1.35);
    const amp = mix(0.03, 0.17, d);
    const crest = [];
    for (let k = 0; k <= 72; k++) {
      const x = k / 72;
      const v = fbm(x * mix(3.5, 1.4, d) + ox + r * 4.1, r * 2.3, 3);
      crest.push([x, base - amp * Math.pow(v, 1.6) * 2]);
    }
    const lit = mixc(mixc(pal.c[3], pal.c[4], 0.2), sky1, 0.55 * (1 - d)), shade = mixc(mixLab(pal.c[1], pal.acc2, 0.12), sky1, 0.5 * (1 - d));
    // body in shadow
    ctx.fillStyle = `rgb(${shade.map(Math.round).join(',')})`;
    ctx.beginPath(); ctx.moveTo(0, 1.02); crest.forEach(([x, y]) => ctx.lineTo(x, y)); ctx.lineTo(1, 1.02); ctx.fill();
    // lit face: from the crest down towards the sun's side, a curved sheet
    ctx.fillStyle = `rgb(${lit.map(Math.round).join(',')})`;
    ctx.beginPath();
    crest.forEach(([x, y], k) => (k ? ctx.lineTo(x, y) : ctx.moveTo(x, y)));
    for (let k = 72; k >= 0; k--) {
      const [x, y] = crest[k];
      const toward = (x - sx);
      ctx.lineTo(x - toward * 0.12 * (0.4 + d), y + amp * (0.55 + 0.4 * Math.sin(x * 7 + r)) + 0.01);
    }
    ctx.closePath(); ctx.fill();
    // a thin bright crest line
    ctx.strokeStyle = `rgba(${pal.c[4].map(Math.round).join(',')},${0.35 + 0.3 * d})`;
    ctx.lineWidth = Math.max(1, N / 400) / N;
    ctx.beginPath(); crest.forEach(([x, y], k) => (k ? ctx.lineTo(x, y) : ctx.moveTo(x, y))); ctx.stroke();
  }
}

function draw(ctx, N, S) {
  const k = S.comp.kind;
  if (k === 'horizon' || k === 'thirds' || k === 'framed') ground(ctx, N, S);
  else aerial(ctx, N, S);
  if (!S.light) bloom(ctx, N, 0.15);
}

export default { name: 'dunes', ground: 'any', comps: ['horizon', 'thirds', 'bleed', 'diagonal', 'centre', 'framed', 'symmetric'], draw };
