// topo: a topographic sheet. Warped fbm terrain (with ridges for harder songs), contour lines
// at even intervals with every fifth one heavier, hypsometric tints under a soft hill shade,
// and often water: a flat sea with the old engravers' water lines following the shore. Light
// covers print on paper, dark ones glow like a radar plot. Centred and thirds raise an island
// round the composition point inside a neat line with graticule crosses; bleed is open country.
import { clamp, mix, sig, fbm, ridged, TAU, mixc, mixLab, bloom, rgba } from '../kit.js';
import { put, grid, bilinear, pass, contrast } from './_g5.js';

function draw(ctx, N, S) {
  const { z, V, pal, light, comp, rnd } = S;
  const kind = comp.kind;
  const island = kind === 'centre' || kind === 'thirds';
  // ---- terrain on a fixed grid (N independent), normalised to 0..1
  const f = (island ? 1.9 : 1.2) + 1.1 * clamp(0.4 * V.chaos + 0.3 * V.T + 0.2 * sig(z[30]) - 0.2 * V.calm);
  const rg = clamp(0.15 + 0.5 * V.grit + 0.35 * V.aggr - 0.3 * V.dreamy);
  const ox = z[31] * 7 + 13, oy = z[32] * 7 - 5, wq = 0.25 + 0.35 * V.organic;
  const rad = kind === 'thirds' ? 0.3 : 0.36;
  const WG = 241;
  const Hg = grid(WG, (x, y) => {
    const qx = fbm(x * f * 0.7 + ox + 3.1, y * f * 0.7 + oy, 3) - 0.5, qy = fbm(x * f * 0.7 + ox, y * f * 0.7 + oy + 8.4, 3) - 0.5;
    const X = x * f + ox + qx * wq * 3, Y = y * f + oy + qy * wq * 3;
    let h = mix(fbm(X, Y, 4), ridged(X * 0.9, Y * 0.9, 4), rg);
    if (island) {
      const d = Math.hypot(x - comp.x, y - comp.y) / rad;
      h = h * 0.9 + 0.5 * Math.max(-0.4, 1 - d * d) + 0.1 * Math.exp(-d * d * 5);
    }
    return h;
  });
  let lo = 1e9, hi = -1e9, pk = 0;
  for (let i = 0; i < Hg.length; i++) { if (Hg[i] < lo) lo = Hg[i]; if (Hg[i] > hi) { hi = Hg[i]; pk = i; } }
  for (let i = 0; i < Hg.length; i++) Hg[i] = (Hg[i] - lo) / (hi - lo || 1);
  // gradients in unit coordinates
  const GXg = new Float32Array(WG * WG), GYg = new Float32Array(WG * WG), st = WG - 1;
  for (let j = 0; j < WG; j++) for (let i = 0; i < WG; i++) {
    const a = Math.max(0, i - 1), b = Math.min(st, i + 1), c = Math.max(0, j - 1), e = Math.min(st, j + 1);
    GXg[j * WG + i] = (Hg[j * WG + b] - Hg[j * WG + a]) / ((b - a) / st);
    GYg[j * WG + i] = (Hg[e * WG + i] - Hg[c * WG + i]) / ((e - c) / st);
  }
  const levels = Math.round((light ? 14 : 10) + (light ? 14 : 10) * clamp(0.3 * V.T + 0.4 * V.chaos + 0.3 * V.grit + 0.2 * sig(z[33]) - 0.2 * V.calm));
  const water = island || rnd() < 0.35 + 0.3 * V.calm + 0.2 * V.dreamy - 0.2 * V.urban;
  // sea level by share of area under water
  const share = island ? 0.5 + 0.12 * rnd() : 0.1 + 0.25 * rnd();
  const sample = [];
  for (let i = 0; i < Hg.length; i += 7) sample.push(Hg[i]);
  sample.sort((a, b) => a - b);
  const sea = water ? sample[Math.floor(share * sample.length)] : -1;
  const relief = 0.06 + 0.05 * rnd();
  const lw = 0.0011 + 0.0006 * V.grit, lwI = lw * 2.2;
  // ---- inks
  const P = pal.paper, I = pal.ink;
  const tLo = light ? mixLab(P, pal.c[2], 0.24) : pal.c[0];
  const tMid = light ? mixLab(P, pal.c[3], 0.4) : mixc(pal.c[0], pal.c[2], 0.45);
  const tHi = light ? mixLab(P, pal.c[4], 0.1) : mixc(pal.c[2], pal.c[3], 0.6);
  const wC = light ? mixLab(P, contrast(P, pal.acc2, pal.c[1]), 0.3) : mixc(pal.c[0], [0, 0, 0], 0.4);
  const lineC = light ? (rnd() < 0.5 ? mixLab(pal.acc, I, 0.35) : mixLab(P, I, 0.75)) : mixLab(pal.c[3], pal.c[4], 0.3);
  const idxC = light ? mixLab(lineC, I, 0.4) : pal.acc;
  const wlC = light ? mixLab(wC, I, 0.45) : mixc(pal.c[0], pal.c[3], 0.55);
  const shoreC = light ? I : pal.c[4];
  const L = [-0.62, -0.62, 0.48];
  const framed = island;
  const fm = 0.07;

  pass(ctx, N, (d, R) => {
    const px = 1 / R;
    const cov = (x) => (x <= -0.5 ? 0 : x >= 0.5 ? 1 : x + 0.5);
    for (let y = 0; y < R; y++) {
      const v = (y + 0.5) / R;
      for (let x = 0; x < R; x++) {
        const u = (x + 0.5) / R, o = (y * R + x) * 4;
        const h = bilinear(Hg, WG, u, v), gx = bilinear(GXg, WG, u, v), gy = bilinear(GYg, WG, u, v);
        const g = Math.hypot(gx, gy) + 1e-6;
        let c;
        if (h < sea) {
          // water lines: closer together near the shore
          const depth = (sea - h) / (sea + 0.05);
          const wl = Math.sqrt(depth) * 9;
          const dist = Math.abs(wl - Math.round(wl)) / (9 * 0.5 / Math.sqrt(depth + 1e-4) / (sea + 0.05) * g + 1e-6);
          c = mixc(wC, wlC, cov((lw * 0.8 - dist) / px) * (1 - depth) * 0.9);
        } else {
          const e = (h - Math.max(0, sea)) / (1 - Math.max(0, sea));
          c = e < 0.5 ? mixc(tLo, tMid, e / 0.5) : mixc(tMid, tHi, (e - 0.5) / 0.5);
          // hill shade
          const nx = -gx * relief, ny = -gy * relief, nn = Math.hypot(nx, ny, 1);
          const sh = (nx * L[0] + ny * L[1] + L[2]) / nn / Math.hypot(...L);
          c = light ? mixc(c, sh > 0.6 ? P : mixLab(I, pal.c[1], 0.5), clamp(Math.abs(sh - 0.6) * (sh > 0.6 ? 0.9 : 0.75)))
            : mixc(c, sh > 0.6 ? pal.c[3] : [0, 0, 0], clamp(Math.abs(sh - 0.6) * (sh > 0.6 ? 0.5 : 0.9)));
          // contours, every fifth heavier
          const cl = h * levels, k = Math.round(cl), dist = Math.abs(cl - k) / (levels * g);
          const isIdx = k % 5 === 0;
          c = mixc(c, isIdx ? idxC : lineC, cov(((isIdx ? lwI : lw) * 0.5 - dist) / px) * (isIdx ? 0.95 : light ? 0.7 : 0.5));
        }
        if (sea > 0) {
          const ds = Math.abs(h - sea) / g;
          c = mixc(c, shoreC, cov((lw * 1.6 - ds) / px));
        }
        if (framed) {
          const edge = Math.min(u - fm, v - fm, 1 - fm - u, 1 - fm - v);
          c = mixc(light ? P : pal.c[0], c, cov(edge / px));
        }
        put(d, o, c);
      }
    }
  }, 1, 160);

  ctx.save();
  if (!light) bloom(ctx, N, 0.3, 0.8);
  const ink = light ? I : pal.c[3];
  // neat line, graticule crosses and the summit for a map sheet
  const lwU = Math.max(0.0014, 1 / N);
  ctx.strokeStyle = rgba(ink, 0.85); ctx.lineWidth = lwU;
  if (framed) {
    ctx.strokeRect(fm, fm, 1 - 2 * fm, 1 - 2 * fm);
    ctx.lineWidth = lwU * 2.2; ctx.strokeRect(fm - 0.012, fm - 0.012, 1 - 2 * fm + 0.024, 1 - 2 * fm + 0.024);
    ctx.lineWidth = lwU;
    for (let i = 1; i < 6; i++) {
      const t = fm + (i / 6) * (1 - 2 * fm);
      for (const [a, b, c2, d2] of [[t, fm - 0.012, t, fm], [t, 1 - fm, t, 1 - fm + 0.012], [fm - 0.012, t, fm, t], [1 - fm, t, 1 - fm + 0.012, t]]) {
        ctx.beginPath(); ctx.moveTo(a, b); ctx.lineTo(c2, d2); ctx.stroke();
      }
    }
  }
  const gN = framed ? 6 : 5, g0 = framed ? fm : 0, gS = framed ? 1 - 2 * fm : 1;
  ctx.strokeStyle = rgba(ink, light ? 0.55 : 0.45);
  for (let j = 1; j < gN; j++) for (let i = 1; i < gN; i++) {
    const x = g0 + (i / gN) * gS, y = g0 + (j / gN) * gS, s = 0.009;
    ctx.beginPath(); ctx.moveTo(x - s, y); ctx.lineTo(x + s, y); ctx.moveTo(x, y - s); ctx.lineTo(x, y + s); ctx.stroke();
  }
  // summit triangle
  const px0 = (pk % WG) / st, py0 = Math.floor(pk / WG) / st;
  if (!framed || (px0 > fm + 0.03 && px0 < 1 - fm - 0.03 && py0 > fm + 0.03 && py0 < 1 - fm - 0.03)) {
    const s = 0.011;
    ctx.fillStyle = rgba(light ? pal.acc : pal.acc, 1);
    ctx.beginPath(); ctx.moveTo(px0, py0 - s); ctx.lineTo(px0 + s * 0.9, py0 + s * 0.6); ctx.lineTo(px0 - s * 0.9, py0 + s * 0.6); ctx.closePath(); ctx.fill();
  }
  ctx.restore();
}

export default {
  name: 'topo',
  ground: 'any',
  comps: ['bleed', 'centre', 'thirds', 'framed'],
  print: true,
  avoid: ['mosaic', 'lines'],
  draw,
};
