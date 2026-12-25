// Still Music cover art: colour inspiration from the real covers of similar songs.
//
// A song without artwork borrows colour from the songs that sound most like it and do have a
// cover. Each neighbour's cover, read small (32 to 64 px), gives its dominant colours by k-means
// in OKLab (deterministic start: the most common colour, then the farthest ones). The neighbours'
// colours are pooled, weighted by how close each neighbour sounds, merged where they are nearly
// the same, and the strongest six kept as [[r, g, b, weight], ...] (weights add up to 1).
//
// This runs once per song, where the covers are (app.js), and the result is stored with the song's
// cover parameters: a picture never changes because the library around it changed later. Nothing
// here reads titles, names or text on covers, only pixels.

import { oklab, fromOklab } from './kit.js';

/** Dominant colours of one picture: pixels as RGBA (or RGB with stride 3). Returns [{ lab, w }] by weight. */
export function dominant(px, stride = 4, k = 5) {
  const pts = [];
  for (let i = 0; i + 2 < px.length; i += stride) {
    if (stride === 4 && px[i + 3] < 128) continue;
    pts.push(oklab([px[i], px[i + 1], px[i + 2]]));
  }
  if (!pts.length) return [];
  // Start: the densest colour (most neighbours within a small radius on a sample), then farthest points.
  const sample = pts.filter((_, i) => i % Math.max(1, Math.floor(pts.length / 256)) === 0);
  const d2 = (a, b) => (a[0] - b[0]) ** 2 + (a[1] - b[1]) ** 2 + (a[2] - b[2]) ** 2;
  let best = sample[0], bestN = -1;
  for (const p of sample) { let n = 0; for (const q of sample) if (d2(p, q) < 0.004) n++; if (n > bestN) { bestN = n; best = p; } }
  const cent = [best.slice()];
  while (cent.length < k) {
    let far = null, farD = -1;
    for (const p of sample) { let m = Infinity; for (const c of cent) m = Math.min(m, d2(p, c)); if (m > farD) { farD = m; far = p; } }
    if (farD < 0.0015) break;
    cent.push(far.slice());
  }
  const K = cent.length, sum = cent.map(() => [0, 0, 0]), cnt = new Array(K).fill(0);
  for (let it = 0; it < 8; it++) {
    sum.forEach((s) => { s[0] = s[1] = s[2] = 0; }); cnt.fill(0);
    for (const p of pts) {
      let bi = 0, bd = Infinity;
      for (let c = 0; c < K; c++) { const d = d2(p, cent[c]); if (d < bd) { bd = d; bi = c; } }
      sum[bi][0] += p[0]; sum[bi][1] += p[1]; sum[bi][2] += p[2]; cnt[bi]++;
    }
    for (let c = 0; c < K; c++) if (cnt[c]) cent[c] = [sum[c][0] / cnt[c], sum[c][1] / cnt[c], sum[c][2] / cnt[c]];
  }
  return cent.map((lab, c) => ({ lab, w: cnt[c] / pts.length })).filter((x) => x.w > 0.02).sort((a, b) => b.w - a.w);
}

/**
 * The stored inspiration from neighbours: [{ px, stride, sim }] (sim = how alike they sound, any
 * positive number). Returns up to six [r, g, b, w] with w adding up to 1, or null.
 */
export function inspireFrom(neighbours) {
  const pool = [];
  let total = 0;
  for (const n of neighbours) {
    const s = Math.max(0.05, n.sim ?? 1);
    for (const d of dominant(n.px, n.stride ?? 4)) { pool.push({ lab: d.lab, w: d.w * s }); total += d.w * s; }
  }
  if (!pool.length) return null;
  // Merge colours that are nearly the same (weighted mean), strongest first.
  pool.sort((a, b) => b.w - a.w);
  const out = [];
  for (const p of pool) {
    const near = out.find((o) => (o.lab[0] - p.lab[0]) ** 2 + (o.lab[1] - p.lab[1]) ** 2 + (o.lab[2] - p.lab[2]) ** 2 < 0.0025);
    if (near) {
      const w = near.w + p.w;
      near.lab = near.lab.map((v, i) => (v * near.w + p.lab[i] * p.w) / w);
      near.w = w;
    } else out.push({ lab: p.lab.slice(), w: p.w });
  }
  out.sort((a, b) => b.w - a.w);
  const top = out.slice(0, 6), tw = top.reduce((a, o) => a + o.w, 0) || total;
  return top.map((o) => [...fromOklab(o.lab).map(Math.round), Math.round((o.w / tw) * 1000) / 1000]);
}
