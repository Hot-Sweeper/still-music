// risegrid: an orthographic grid surface that rises up. A square mesh seen in parallel projection
// (no vanishing point), rows receding up the frame, its heights lifting into ridged peaks, a range
// of three to six mountains or plateaus spread across the frame, or a long swell. Two looks: wire
// (dark faces that hide what lies behind, bright lines) and solid (faces shaded hard from one side
// light, thin lines on top). Lines fade into the distance, the highest cells warm toward the
// accent. Painted back to front so near ridges hide the far ones.
import { clamp, sig, fbm, ridged, rgba, mixLab, mulberry, bloom } from '../kit.js';

function draw(ctx, N, S) {
  const { z, V, pal, light, comp, seed } = S;
  const R = mulberry((seed ^ 0x51de) >>> 0);
  const kind = comp.kind;
  // projection: one world unit along i is du across the frame, rows step up by dv and sideways by dx
  const cells = Math.round(clamp(18 + 10 * clamp(0.35 * V.T + 0.35 * V.chaos + 0.3 * V.digital + 0.2 * sig(z[12]) - 0.3 * V.calm), 18, 28));
  const du = 1 / cells, dv = du * (0.5 + 0.25 * R()), dx = du * (0.35 + 0.3 * R()) * (comp.flip ? -1 : 1);
  const amp = 0.3 + 0.22 * clamp(0.4 * V.aggr + 0.3 * V.E + 0.3 * sig(z[13]));
  const mode = kind === 'centre' ? 'range' : kind === 'diagonal' ? 'swell' : V.calm + V.dreamy > V.aggr + V.grit ? 'swell' : R() < 0.5 ? 'range' : 'peaks';
  const solid = R() < (light ? 0.7 : 0.45) + 0.2 * V.organic - 0.2 * V.digital;
  const terraces = mode === 'range' && R() < 0.4 + 0.3 * V.digital ? 5 + Math.floor(3 * R()) : 0;
  const rows = Math.ceil((1.15 + amp) / dv) + 2;
  const extra = Math.ceil((Math.abs(dx) * rows) / du) + 2;
  const i0 = -extra - 1, i1 = cells + extra + 1;
  const ox = z[0] * 2 + 9, oy = z[1] * 2 - 3, f = 1.3 + 0.8 * R();
  // a range: 3 to 6 mountains spread over the whole frame (placed in screen space, then mapped
  // back to the grid at ground level), never one shape in the middle
  const toW = (sx, sy) => { const j = (1.08 - sy) / dv; return [(sx - 0.5 - j * dx) / du + cells / 2, j]; };
  const peaks = [];
  const np = 3 + Math.floor(R() * 4);
  for (let k = 0; k < np; k++) {
    const sx = (k + 0.2 + 0.6 * R()) / np, sy = 0.3 + 0.55 * R();
    const [pi, pj] = toW(sx, sy);
    peaks.push([pi * du, pj * dv * 1.4, 0.55 + 0.45 * R(), (0.09 + 0.08 * R()) ** 2]);
  }
  const ka = R() * Math.PI, kf = 4 + 3 * R();
  const height = (i, j) => {
    const x = i * du, y = j * dv * 1.4;
    if (mode === 'range') {
      let m = 0;
      for (const [px, py, a, w] of peaks) { const r2 = (x - px) ** 2 + (y - py) ** 2; m = Math.max(m, a * Math.exp(-r2 / w)); }
      const v = m * (0.8 + 0.4 * fbm(x * f * 1.5 + ox, y * f * 1.5 + oy, 3)) + 0.05 * fbm(x * 4 + oy, y * 4 + ox, 2);
      return terraces ? Math.round(v * terraces) / terraces + 0.12 * v / terraces : v;
    }
    if (mode === 'swell') return 0.5 + 0.35 * Math.sin((x * Math.cos(ka) + y * Math.sin(ka)) * kf) + 0.3 * (fbm(x * f * 0.7 + ox, y * f * 0.7 + oy, 3) - 0.5);
    return Math.pow(ridged(x * f * 0.6 + ox, y * f * 0.6 + oy, 3), 1.8);
  };
  const W = i1 - i0 + 1;
  const Hh = new Float32Array(W * (rows + 1));
  let hi = 0;
  for (let j = 0; j <= rows; j++) for (let i = i0; i <= i1; i++) { const h = height(i, j); Hh[j * W + i - i0] = h; if (h > hi) hi = h; }
  for (let k = 0; k < Hh.length; k++) Hh[k] /= hi || 1;
  const h = (i, j) => Hh[j * W + i - i0];
  const P = (i, j) => [0.5 + (i - cells / 2) * du + j * dx, 1.08 - j * dv - h(i, j) * amp];
  // light from one side and above: one flank of every rise lit, the other in shade
  const L = [comp.flip ? 0.72 : -0.72, 0.12, 0.55], Ln = Math.hypot(...L);
  const bg = light ? pal.paper : pal.c[0];
  const faceLo = solid ? (light ? mixLab(pal.c[2], pal.ink, 0.3) : mixLab(pal.c[0], pal.c[1], 0.55)) : light ? mixLab(pal.paper, pal.c[2], 0.3) : mixLab(pal.c[0], [0, 0, 0], 0.35);
  const faceHi = solid ? (light ? mixLab(pal.paper, [255, 255, 255], 0.4) : mixLab(pal.c[2], pal.c[3], 0.55)) : light ? pal.paper : mixLab(pal.c[0], pal.c[1], 0.6);
  const peakC = light ? mixLab(pal.paper, pal.acc, 0.55) : pal.acc;
  const lineC = solid ? (light ? pal.ink : mixLab(pal.c[0], [0, 0, 0], 0.5)) : light ? mixLab(pal.ink, pal.c[1], 0.2) : pal.c[3];
  ctx.fillStyle = rgba(bg); ctx.fillRect(0, 0, 1, 1);
  const lw = Math.max(0.9, N / (solid ? 600 : 380)) / N;
  ctx.lineJoin = 'round';
  // back rows first
  for (let j = rows - 1; j >= 0; j--) {
    const depth = j / rows; // 0 front, 1 back
    const la = (solid ? 0.35 : 0.95) * (1 - 0.75 * depth);
    for (let i = i0; i < i1; i++) {
      const a = P(i, j), b = P(i + 1, j), c = P(i + 1, j + 1), d = P(i, j + 1);
      if (Math.max(a[0], b[0], c[0], d[0]) < -0.01 || Math.min(a[0], b[0], c[0], d[0]) > 1.01) continue;
      if (Math.min(a[1], b[1], c[1], d[1]) > 1.01) continue;
      // normal from the cell's slopes (world units, heights scaled by amp)
      const sx = ((h(i + 1, j) + h(i + 1, j + 1)) - (h(i, j) + h(i, j + 1))) * 0.5 * amp / du;
      const sy = ((h(i, j + 1) + h(i + 1, j + 1)) - (h(i, j) + h(i + 1, j))) * 0.5 * amp / dv;
      const nn = Math.hypot(sx, sy, 1);
      const lam = clamp((-sx * L[0] - sy * L[1] + L[2]) / (nn * Ln));
      const hm = (h(i, j) + h(i + 1, j) + h(i, j + 1) + h(i + 1, j + 1)) / 4;
      let col = mixLab(faceLo, faceHi, solid ? lam : lam * lam);
      if (hm > 0.72) col = mixLab(col, peakC, clamp((hm - 0.72) / 0.28) * 0.8);
      ctx.fillStyle = rgba(col);
      ctx.beginPath(); ctx.moveTo(...a); ctx.lineTo(...b); ctx.lineTo(...c); ctx.lineTo(...d); ctx.closePath(); ctx.fill();
    }
    // mesh lines: the strip's back edge and its rungs (the front edge is the next strip's back)
    ctx.strokeStyle = rgba(lineC, la);
    ctx.lineWidth = lw;
    ctx.beginPath();
    for (let i = i0; i <= i1; i++) { const d = P(i, j + 1); if (i === i0) ctx.moveTo(...d); else ctx.lineTo(...d); }
    for (let i = i0; i <= i1; i++) { const a = P(i, j), d = P(i, j + 1); ctx.moveTo(...a); ctx.lineTo(...d); }
    ctx.stroke();
  }
  if (!light) bloom(ctx, N, solid ? 0.2 : 0.4, 0.8);
}

export default { name: 'risegrid', ground: 'any', comps: ['bleed', 'centre', 'diagonal', 'framed'], draw };
