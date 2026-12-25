// origami: the whole square is folded paper. One sheet (sometimes a second, coloured one laid over
// it) creased into a tessellation: Miura ori, knife pleats, a radial fan, a waterbomb grid or a few
// big diagonal folds. Every facet is flat and lit by ONE light (lambert from its normal plus a soft
// paper ambient); mountain creases catch a hairline of light, valleys a hairline of shade, and a
// flap laid over the sheet throws a soft contact shadow. Calm songs get few, wide folds; busy ones
// a finer tessellation. Paper tones from the palette: a pale sheet on light grounds, deep coloured
// paper in the dark, the accent as the one coloured sheet.
import { clamp, mix, TAU, rgba, mixc, mixLab, lum, rng, norm3 } from '../kit.js';

const tri = (i) => ((i % 2) + 2) % 2; // 0 1 0 1 ... (negative safe)

// ---- fold patterns: each returns { V: [[x, y, z]], F: [[a, b, c, ...]] } in local units around 0 ----
// Faces are planar by construction (triangles, or quads that are affine images of a square with
// a height linear in both lattice directions).

function miura(r, span, n) {
  const w = (2 * span) / n, hgt = w * r.range(0.9, 1.6), off = hgt * r.range(0.25, 0.5);
  const hx = w * r.range(0.35, 0.6), hy = hgt * r.range(0.22, 0.4);
  const ni = n + 2, nj = Math.ceil((2 * span) / hgt) + 3;
  const V = [], F = [], id = (i, j) => j * (ni + 1) + i;
  for (let j = 0; j <= nj; j++) for (let i = 0; i <= ni; i++) V.push([-span - w + i * w, -span - hgt + j * hgt + tri(i) * off, tri(i) * hx + tri(j) * hy]);
  for (let j = 0; j < nj; j++) for (let i = 0; i < ni; i++) F.push([id(i, j), id(i + 1, j), id(i + 1, j + 1), id(i, j + 1)]);
  return { V, F };
}

function pleats(r, span, n) {
  // knife pleats (a wide face and a narrow return) or an even accordion, always bent along
  // creases across them (a zigzag, like a folded skirt), so they never read as stripes
  const knife = r() < 0.5, base = (2 * span) / n;
  const wa = knife ? base * 1.45 : base, wb = knife ? base * 0.55 : base;
  const h = base * r.range(0.35, 0.55);
  // bends every g down the sheet, the shift alternating: always two or more bends in the frame
  const g = span * r.range(0.4, 0.62), y0 = -span * 1.6 - r() * g;
  const ys = [];
  for (let y = y0; y < span * 1.6 + g; y += g) ys.push(y);
  const sh = base * r.range(0.6, 1.0) * (r() < 0.5 ? -1 : 1);
  const shiftOf = (j) => (j % 2 ? sh : 0);
  const xs = [-span - base * 3];
  for (let k = 0; xs[xs.length - 1] < span + base * 3; k++) xs.push(xs[xs.length - 1] + (k % 2 ? wb : wa));
  const V = [], F = [], nr = ys.length, id = (i, j) => i * nr + j;
  xs.forEach((x, i) => ys.forEach((y, j) => V.push([x + shiftOf(j), y, tri(i) * h])));
  for (let i = 0; i < xs.length - 1; i++) for (let j = 0; j < nr - 1; j++) F.push([id(i, j), id(i + 1, j), id(i + 1, j + 1), id(i, j + 1)]);
  return { V, F };
}

function fan(r, span, n, cx, cy) {
  // radial pleats from an apex at or beyond the frame edge, reversed along one concentric fold
  // the apex sits at the frame edge, so only the half turn facing into the frame is pleated
  const rays = Math.round(n * 1.6) * 2, R = span * 4;
  const sweep = Math.PI * 1.3, a0 = Math.atan2(-cy, -cx) - sweep / 2;
  const r1 = span * r.range(0.55, 1.1), h = r.range(0.12, 0.2);
  const V = [[cx, cy, 0]], F = [];
  const ring = (rad, sign) => {
    const s = V.length;
    for (let k = 0; k <= rays; k++) {
      const a = a0 + (sweep * k) / rays;
      const zr = Math.min(rad, r1) * h * tri(k) - Math.max(0, rad - r1) * h * tri(k) * sign;
      V.push([cx + Math.cos(a) * rad, cy + Math.sin(a) * rad, zr]);
    }
    return s;
  };
  const A = ring(r1, 1), B = ring(R, 1);
  for (let k = 0; k < rays; k++) {
    F.push([0, A + k, A + k + 1]);
    F.push([A + k, B + k, B + k + 1], [A + k, B + k + 1, A + k + 1]);
  }
  return { V, F };
}

function waterbomb(r, span, n) {
  const s = (2 * span) / n, h = s * r.range(0.3, 0.45), m = h * r.range(0.35, 0.6);
  const V = [], F = [];
  const key = new Map();
  const vid = (x, y, z) => {
    const k = Math.round(x * 1e5) + ',' + Math.round(y * 1e5);
    if (key.has(k)) return key.get(k);
    V.push([x, y, z]); key.set(k, V.length - 1); return V.length - 1;
  };
  const rows = n + 3;
  for (let j = -1; j < rows; j++) {
    const shift = tri(j) * s / 2;
    for (let i = -2; i < n + 2; i++) {
      const x0 = -span + i * s + shift, y0 = -span + j * s, x1 = x0 + s, y1 = y0 + s, xm = x0 + s / 2, ym = y0 + s / 2;
      const c = vid(xm, ym, h);
      const P = [vid(x0, y0, 0), vid(xm, y0, m), vid(x1, y0, 0), vid(x1, ym, m), vid(x1, y1, 0), vid(xm, y1, m), vid(x0, y1, 0), vid(x0, ym, m)];
      for (let k = 0; k < 8; k++) F.push([c, P[k], P[(k + 1) % 8]]);
    }
  }
  return { V, F };
}

function bigFolds(r, span, n) {
  // a few big creases: a coarse jittered lattice, every vertex at its own height
  const g = clamp(Math.round(n / 2), 3, 5), s = (2 * span * 1.3) / g;
  const V = [], F = [], id = (i, j) => j * (g + 1) + i;
  for (let j = 0; j <= g; j++) for (let i = 0; i <= g; i++) {
    const edge = i === 0 || j === 0 || i === g || j === g;
    V.push([-span * 1.3 + i * s + (edge ? 0 : r.range(-0.3, 0.3) * s), -span * 1.3 + j * s + (edge ? 0 : r.range(-0.3, 0.3) * s), r.range(0, 0.45) * s]);
  }
  for (let j = 0; j < g; j++) for (let i = 0; i < g; i++) {
    const a = id(i, j), b = id(i + 1, j), c = id(i + 1, j + 1), d = id(i, j + 1);
    if (r() < 0.5) F.push([a, b, c], [a, c, d]); else F.push([a, b, d], [b, c, d]);
  }
  return { V, F };
}

// ---- geometry helpers ----
function faceNormal(P) {
  // Newell's method: robust for triangles and planar quads (y down, z towards the viewer)
  let nx = 0, ny = 0, nz = 0;
  for (let k = 0; k < P.length; k++) {
    const a = P[k], b = P[(k + 1) % P.length];
    nx += (a[1] - b[1]) * (a[2] + b[2]);
    ny += (a[2] - b[2]) * (a[0] + b[0]);
    nz += (a[0] - b[0]) * (a[1] + b[1]);
  }
  if (nz < 0) { nx = -nx; ny = -ny; nz = -nz; }
  return norm3(nx, ny, nz);
}

function draw(ctx, N, S) {
  const { V: vibe, pal, light, comp, rnd, seed } = S;
  const r = rng((seed ^ 0x0a1b2c) >>> 0);
  r(); rnd();
  const busy = clamp(0.45 * vibe.T + 0.35 * vibe.chaos + 0.25 * vibe.aggr + 0.2 * vibe.digital - 0.35 * vibe.calm + 0.2);
  const n = Math.round(5 + 5 * busy + r.range(-0.6, 0.6)); // folds across the frame
  const kinds = ['miura', 'miura', 'pleats', 'fan', 'waterbomb', 'big'];
  const kind = kinds[Math.floor(r() * kinds.length)];
  const span = 0.75;
  let M;
  if (kind === 'miura') M = miura(r, span, n);
  else if (kind === 'pleats') M = pleats(r, span, clamp(n, 4, 9));
  else if (kind === 'fan') M = fan(r, span, clamp(n, 5, 9), (comp.x - 0.5) + r.range(-0.6, 0.6), (comp.y - 0.5) + (r() < 0.5 ? -0.62 : 0.62));
  else if (kind === 'waterbomb') M = waterbomb(r, span, clamp(n - 1, 3, 7));
  else M = bigFolds(r, span, n);

  // the sheet lies turned: a free angle, or square to the frame for calm, ordered songs
  const turn = r() < 0.3 + 0.4 * vibe.calm ? Math.floor(r() * 4) * Math.PI / 2 : r.range(0, TAU);
  const ct = Math.cos(turn), st = Math.sin(turn);
  const P = M.V.map(([x, y, z]) => [0.5 + x * ct - y * st, 0.5 + x * st + y * ct, z]);

  // one light: high on one side, the sheet's own value range from it
  // pleats and Miura tilt their faces across the pleats: the light comes from across them
  const la = kind === 'fan' || kind === 'big' ? r.range(0, TAU) : turn + (r() < 0.5 ? 0 : Math.PI) + r.range(-0.75, 0.75), lh = r.range(0.45, 0.62);
  const Lpos = [0.5 + Math.cos(la) * 2.2, 0.5 + Math.sin(la) * 2.2, 2.6 * lh / (1 - lh) * 0.9];

  // paper: a pale sheet on light grounds, deep coloured paper in the dark
  const white = [255, 255, 255];
  let sheet;
  if (light) sheet = r() < 0.6 ? pal.paper : mixLab(pal.c[3], pal.paper, 0.35);
  else sheet = r() < 0.55 ? mixLab(pal.c[1], pal.c[2], 0.5) : mixLab(pal.acc, pal.c[0], 0.45);
  const accSheet = lum(pal.acc) > 0.08 ? pal.acc : mixLab(pal.acc, pal.c[3], 0.4);
  const coloured = r() < (light ? 0.3 : 0.2);
  if (coloured) sheet = light ? mixLab(accSheet, pal.paper, 0.25) : accSheet;
  const shadeOf = (base) => {
    const dark = mixLab(base, light ? mixLab(pal.c[1], pal.ink, 0.4) : pal.c[0], light ? 0.62 : 0.72);
    const lit = mixLab(base, white, light ? 0.35 : 0.22);
    return (t) => (t < 0.62 ? mixLab(dark, base, t / 0.62) : mixLab(base, lit, (t - 0.62) / 0.38));
  };
  const tone = shadeOf(sheet);
  const amb = 0.22;
  const litOf = (Q, nrm) => {
    let cx = 0, cy = 0, cz = 0;
    for (const q of Q) { cx += q[0]; cy += q[1]; cz += q[2]; }
    cx /= Q.length; cy /= Q.length; cz /= Q.length;
    const L = norm3(Lpos[0] - cx, Lpos[1] - cy, Lpos[2] - cz);
    const ndl = Math.max(0, nrm[0] * L[0] + nrm[1] * L[1] + nrm[2] * L[2]);
    return clamp(amb + (1 - amb) * Math.pow(ndl, 1.35));
  };

  const px = 1 / N;
  ctx.fillStyle = rgba(tone(0.5));
  ctx.fillRect(0, 0, 1, 1);
  ctx.lineJoin = 'round';
  const faces = [];
  let tmin = 1, tmax = 0;
  for (const f of M.F) {
    const Q = f.map((i) => P[i]);
    let minx = 9, maxx = -9, miny = 9, maxy = -9;
    for (const q of Q) { minx = Math.min(minx, q[0]); maxx = Math.max(maxx, q[0]); miny = Math.min(miny, q[1]); maxy = Math.max(maxy, q[1]); }
    const nrm = faceNormal(Q), t = litOf(Q, nrm);
    const vis = !(maxx < -0.02 || minx > 1.02 || maxy < -0.02 || miny > 1.02);
    if (vis) { tmin = Math.min(tmin, t); tmax = Math.max(tmax, t); }
    faces.push({ f, Q, nrm, t, vis });
  }
  // the light spans a real dark to a real light whatever the fold angles: stretch the face values
  const lo = light ? 0.16 : 0.1, hi = light ? 0.97 : 0.92;
  const stretch = (t) => mix(t, lo + (hi - lo) * clamp((t - tmin) / Math.max(0.03, tmax - tmin)), 0.8);
  for (const F of faces) {
    if (!F.vis) continue;
    const Q = F.Q, col = rgba(tone(stretch(F.t)));
    ctx.beginPath();
    ctx.moveTo(Q[0][0], Q[0][1]);
    for (let k = 1; k < Q.length; k++) ctx.lineTo(Q[k][0], Q[k][1]);
    ctx.closePath();
    ctx.fillStyle = col; ctx.fill();
    // a hairline of its own colour closes the anti aliasing seam to its neighbour
    ctx.strokeStyle = col; ctx.lineWidth = 1.1 * px; ctx.stroke();
  }

  // creases: mountains catch a hairline of light, valleys a hairline of shade
  const edges = new Map();
  faces.forEach((F, fi) => {
    const f = F.f;
    for (let k = 0; k < f.length; k++) {
      const a = f[k], b = f[(k + 1) % f.length];
      const key = a < b ? a + ',' + b : b + ',' + a;
      if (!edges.has(key)) edges.set(key, [a, b, []]);
      edges.get(key)[2].push(fi);
    }
  });
  const hiPath = new Path2D(), loPath = new Path2D();
  for (const [a, b, fs] of edges.values()) {
    if (fs.length !== 2) continue;
    const A = faces[fs[0]], B = faces[fs[1]];
    const dot = A.nrm[0] * B.nrm[0] + A.nrm[1] * B.nrm[1] + A.nrm[2] * B.nrm[2];
    if (dot > 0.9995) continue; // the split of a flat quad, not a fold
    const pa = P[a], pb = P[b];
    if (Math.max(pa[0], pb[0]) < -0.01 || Math.min(pa[0], pb[0]) > 1.01 || Math.max(pa[1], pb[1]) < -0.01 || Math.min(pa[1], pb[1]) > 1.01) continue;
    // a vertex of B off the edge, against A's plane: below means the fold is a mountain
    const v = B.f.find((i) => i !== a && i !== b);
    const q = P[v], n0 = A.nrm;
    const side = (q[0] - pa[0]) * n0[0] + (q[1] - pa[1]) * n0[1] + (q[2] - pa[2]) * n0[2];
    const path = side < 0 ? hiPath : loPath;
    path.moveTo(pa[0], pa[1]); path.lineTo(pb[0], pb[1]);
  }
  ctx.lineCap = 'round';
  ctx.strokeStyle = rgba(white, light ? 0.5 : 0.28); ctx.lineWidth = Math.max(0.9 * px, 0.0011); ctx.stroke(hiPath);
  ctx.strokeStyle = rgba(light ? mixLab(sheet, pal.ink, 0.7) : pal.c[0], light ? 0.22 : 0.35); ctx.lineWidth = Math.max(1 * px, 0.0012); ctx.stroke(loPath);

  // a second, coloured sheet laid over a corner: folded once, throwing a soft contact shadow
  if (!coloured && kind !== 'fan' && r() < (kind === 'big' ? 0.75 : 0.4)) {
    const ca = r.range(0, TAU);
    const ex = Math.cos(ca), ey = Math.sin(ca);
    const d0 = r.range(0.1, 0.32); // how far the sheet reaches in from the edge
    // the sheet covers everything beyond the line (x,y)·e > c
    const c0 = 0.5 * (Math.abs(ex) + Math.abs(ey)) - d0;
    const pt = (t) => [0.5 + ex * c0 - ey * t, 0.5 + ey * c0 + ex * t];
    const [ax, ay] = pt(-2), [bx, by] = pt(2);
    const far = [[ax + ex * 3, ay + ey * 3], [bx + ex * 3, by + ey * 3]];
    const poly = [[ax, ay], [bx, by], far[1], far[0]];
    // a fold parallel to its edge splits it in a lip (turned up to the light) and the flat sheet
    const lip = r.range(0.035, 0.07);
    const fx = (k) => [poly[k][0] + ex * lip, poly[k][1] + ey * lip];
    const back = mixLab(accSheet, light ? pal.paper : pal.c[0], light ? 0.08 : 0.2);
    const tb = shadeOf(back);
    const flatN = norm3(0, 0, 1), lipN = norm3(-ex * 0.55, -ey * 0.55, 0.83);
    const shadowDir = norm3(-(Lpos[0] - 0.5), -(Lpos[1] - 0.5), 0);
    ctx.save();
    ctx.shadowColor = rgba(light ? mixLab(pal.c[0], pal.ink, 0.5) : [0, 0, 0], light ? 0.42 : 0.6);
    ctx.shadowBlur = N * 0.022;
    ctx.shadowOffsetX = shadowDir[0] * N * 0.012; ctx.shadowOffsetY = shadowDir[1] * N * 0.012;
    ctx.beginPath(); poly.forEach(([x, y], k) => (k ? ctx.lineTo(x, y) : ctx.moveTo(x, y))); ctx.closePath();
    ctx.fillStyle = rgba(tb(stretch(litOf([[0.5, 0.5, 0.05]], flatN))));
    ctx.fill();
    ctx.restore();
    ctx.beginPath(); ctx.moveTo(...poly[0]); ctx.lineTo(...poly[1]); ctx.lineTo(...fx(1)); ctx.lineTo(...fx(0)); ctx.closePath();
    ctx.fillStyle = rgba(tb(stretch(litOf([[poly[0][0], poly[0][1], 0.02]], lipN)))); ctx.fill();
    ctx.beginPath(); ctx.moveTo(...fx(0)); ctx.lineTo(...fx(1));
    ctx.strokeStyle = rgba(white, light ? 0.45 : 0.25); ctx.lineWidth = Math.max(0.9 * px, 0.0011); ctx.stroke();
  }

  // paper fibre: only where there are pixels to hold it
  const fib = clamp((N - 320) / 500);
  if (fib > 0) {
    const fr = rng((seed ^ 0x51f1b2e) >>> 0);
    const p = new Path2D();
    for (let k = 0; k < 900; k++) {
      const x = fr(), y = fr(), a = fr() * TAU, l = 0.004 + fr() * 0.012;
      p.moveTo(x, y); p.quadraticCurveTo(x + Math.cos(a + 0.6) * l * 0.5, y + Math.sin(a + 0.6) * l * 0.5, x + Math.cos(a) * l, y + Math.sin(a) * l);
    }
    ctx.strokeStyle = rgba(light ? white : mixLab(sheet, white, 0.4), 0.07 * fib);
    ctx.lineWidth = 0.7 * px; ctx.stroke(p);
  }
}

export default { name: 'origami', ground: 'any', comps: ['bleed', 'symmetric'], avoid: ['mosaic', 'glitch', 'dither', 'screen', 'lines', 'reeded', 'vhs', 'crt', 'print', 'film'], draw };
