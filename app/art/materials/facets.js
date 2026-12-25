// facets: a low poly crystal. A jittered triangle mesh is laid over the form (its outer vertices
// pulled onto the outline, so the silhouette stays crisp and polygonal), each vertex raised by
// its depth inside the form like a cut gem, and every triangle flat shaded under a hard light.
// Faces turned away from the light catch a backlit rim in the accent. Hard songs get a finer,
// sharper cut.
import { clamp, mixc, rgba, bloom } from '../kit.js';
import { contactShadow } from './chrome.js';
import { tintedShadow, falloff } from './_g1.js';

function render(ctx, N, S, form) {
  const { V, pal, light, rnd, lightInfo } = S;
  const L = lightInfo?.L || [-0.45, -0.55, 0.7];
  // the cut follows the size of one piece (a bleed's one big form, or one copy of a field):
  // about 7 to 16 facets across it, measured by its deepest inner distance
  let x0 = 1, y0 = 1, x1 = 0, y1 = 0, dm = 0;
  for (let j = 0; j < 48; j++) for (let i = 0; i < 48; i++) {
    const x = (i + 0.5) / 48, y = (j + 0.5) / 48, d = form.d(x, y);
    if (d < 0) { x0 = Math.min(x0, x); y0 = Math.min(y0, y); x1 = Math.max(x1, x); y1 = Math.max(y1, y); dm = Math.max(dm, -d); }
  }
  const across = 7 + 5 * V.aggr + 2 * V.chaos + 2 * rnd();
  const cell = clamp((dm * 3.2) / across, 1 / 30, 1 / 10); // never finer than 1/30: smaller reads as speckle
  // the gem rises over its whole width, so a big form is cut into slopes, not a flat table
  const depth0 = form.thick * (2.2 + 1.5 * rnd()), depth = Math.max(depth0, dm * 0.85);
  const relief = (0.09 + 0.05 * V.aggr) * Math.sqrt(depth / depth0);
  const e = 0.0015;
  const grad = (x, y, d) => [(form.d(x + e, y) - d) / e, (form.d(x, y + e) - d) / e];
  // vertices: a jittered grid over the form's box, those just outside pulled onto the outline
  const gx0 = Math.floor((x0 - 0.06) / cell), gy0 = Math.floor((y0 - 0.06) / cell);
  const W = Math.max(2, Math.ceil((x1 - x0 + 0.12) / cell) + 2), Hh = Math.max(2, Math.ceil((y1 - y0 + 0.12) / cell) + 2), V3 = [];
  for (let j = 0; j < Hh; j++) for (let i = 0; i < W; i++) {
    let x = (gx0 + i + (rnd() - 0.5) * 0.8) * cell, y = (gy0 + j + (rnd() - 0.5) * 0.8) * cell;
    let d = form.d(x, y);
    let edge = false;
    if (d > -cell * 0.35 && d < cell * 0.95) {
      for (let it = 0; it < 3; it++) { const [gx, gy] = grad(x, y, d); const g2 = gx * gx + gy * gy || 1; x -= (d * gx) / g2; y -= (d * gy) / g2; d = form.d(x, y); }
      edge = true;
    }
    const inside = d < cell * 0.05;
    const h = edge ? 0 : clamp(-d / depth) * (0.85 + 0.3 * rnd());
    V3.push({ x, y, z: h * relief, inside, d });
  }
  const tris = [];
  const ok = (a, b, c) => {
    if (!a.inside || !b.inside || !c.inside) return false;
    const cx = (a.x + b.x + c.x) / 3, cy = (a.y + b.y + c.y) / 3;
    if (form.d(cx, cy) > cell * 0.02) return false;
    for (const [p, q] of [[a, b], [b, c], [c, a]]) if (form.d((p.x + q.x) / 2, (p.y + q.y) / 2) > cell * 0.22) return false;
    return true;
  };
  for (let j = 0; j < Hh - 1; j++) for (let i = 0; i < W - 1; i++) {
    const a = V3[j * W + i], b = V3[j * W + i + 1], c = V3[(j + 1) * W + i], d = V3[(j + 1) * W + i + 1];
    const flip = (i + j) % 2 === 0;
    const pair = flip ? [[a, b, d], [a, d, c]] : [[a, b, c], [b, d, c]];
    for (const t of pair) if (ok(...t)) tris.push(t);
  }
  // ground: the gaps between pieces get a tight dark seam, then a hard contact shadow
  tintedShadow(ctx, N, S, form, light ? mixc(pal.ink, pal.c[2], 0.3) : [0, 0, 0], light ? 0.4 : 0.75, 0, 0.012);
  contactShadow(ctx, N, S, form, light ? 0.4 : 0.7, 0.03);
  const contrast = 0.9 + 0.5 * V.aggr;
  const fall = falloff(S);
  const accent = lightInfo?.L2 ? pal.acc2 : pal.acc;
  const face = (a, b, c) => {
    const ux = b.x - a.x, uy = b.y - a.y, uz = b.z - a.z, vx = c.x - a.x, vy = c.y - a.y, vz = c.z - a.z;
    let nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
    if (nz < 0) { nx = -nx; ny = -ny; nz = -nz; }
    const nn = Math.hypot(nx, ny, nz) || 1; nx /= nn; ny /= nn; nz /= nn;
    const ndl = nx * L[0] + ny * L[1] + nz * L[2];
    const spec = Math.pow(clamp(ndl), 18);
    let t = clamp((0.1 + 0.62 * clamp(ndl) * contrast) * (0.65 + 0.5 * fall((a.x + b.x + c.x) / 3, (a.y + b.y + c.y) / 3)) + 0.3 * spec);
    let col = pal.tone(t);
    // light from the second lamp (neon mood) tints the faces it reaches
    if (lightInfo?.L2) { const n2 = clamp(nx * lightInfo.L2[0] + ny * lightInfo.L2[1] + nz * lightInfo.L2[2]); col = mixc(col, pal.acc2, n2 * n2 * 0.55); }
    const rim = clamp(-ndl + 0.2) * (1 - nz) * 2.2 * (lightInfo?.rim ?? 0.4 + 0.3);
    col = mixc(col, accent, clamp(rim));
    const s = rgba(col);
    ctx.fillStyle = s; ctx.strokeStyle = s;
    ctx.beginPath(); ctx.moveTo(a.x, a.y); ctx.lineTo(b.x, b.y); ctx.lineTo(c.x, c.y); ctx.closePath();
    ctx.fill(); ctx.stroke();
  };
  ctx.lineJoin = 'round';
  ctx.lineWidth = 0.8 / N;
  for (const t of tris) face(...t);
  // fine facet edges catch the light (fading out on a fine cut, where they only add speckle)
  ctx.strokeStyle = rgba(pal.c[4], (light ? 0.14 : 0.1) * clamp((cell * 30 - 1) / 1.5));
  ctx.lineWidth = Math.max(0.6, N / 700) / N;
  ctx.beginPath();
  for (const [a, b, c] of tris) { ctx.moveTo(a.x, a.y); ctx.lineTo(b.x, b.y); ctx.lineTo(c.x, c.y); ctx.closePath(); }
  ctx.stroke();
  if (!light) bloom(ctx, N, 0.2 + 0.15 * V.E);
}

export default {
  name: 'facets', relief: 1, render,
  forms: ['blob', 'ring', 'pill', 'flower', 'crescent', 'shard', 'stack', 'geo', 'splash', 'drop', 'planet', 'links', 'squiggle'],
  backdrops: ['flat', 'paper', 'rays', 'grid', 'stripes', 'stars'],
};
