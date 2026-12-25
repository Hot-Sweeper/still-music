// cells: tissue under a microscope. A weighted Voronoi of jittered sites (so cells differ in
// size), rounded at the corners by a smooth minimum over the bisector distances, with a
// membrane, a cytoplasm that thickens toward its wall, a nucleus and a nucleolus. Light covers
// read as a stained brightfield slide, dark ones as fluorescence. Centred and thirds look
// through an eyepiece (or a petri dish on paper), scattered shows a few droplets, bleed fills
// the square with tissue.
import { clamp, sig, fbm, noise, TAU, mixc, mixLab, oklch, bloom, rgba } from '../kit.js';
import { put, grid, bilinear, pass } from './_g5.js';

function draw(ctx, N, S) {
  const { z, V, pal, light, comp, rnd, seed } = S;
  const kind = comp.kind;
  // ---- the view: discs (eyepiece, dish, droplets) or the whole square
  // the whole square is tissue; a centred cover looks down an eyepiece wider than the frame,
  // so only the corners fall into its dark (or onto the slide's paper)
  const views = kind === 'centre' ? [[comp.x, comp.y, 0.64]] : null;
  // ---- tissue: n sites per side, loose (rounded, gaps) or packed (polygons)
  const n = Math.round(clamp(4 + 5 * clamp(0.35 * V.T + 0.35 * V.chaos + 0.2 * V.digital + 0.25 * sig(z[20]) - 0.25 * V.calm), 4, 9));
  const cs = 1 / n;
  const L = clamp(0.25 + 0.45 * V.dreamy + 0.3 * V.calm + 0.2 * V.organic - 0.35 * V.aggr + 0.15 * z[21]);
  const gap = cs * (0.012 + 0.065 * L);
  const K = 1 / (cs * (0.04 + 0.12 * L));
  const mw = cs * (0.03 + 0.03 * rnd());
  const jit = (0.65 + 0.3 * V.organic) * (1 - 0.3 * L);
  const H = (i, j, k) => {
    let x = (Math.imul(i, 374761393) + Math.imul(j, 668265263) + Math.imul(k, 1274126177) + Math.imul(seed | 0, 1103515245)) | 0;
    x = Math.imul(x ^ (x >>> 13), 1274126177); x ^= x >>> 16; x = Math.imul(x, 2246822519); x ^= x >>> 15;
    return (x >>> 0) / 4294967296;
  };
  // sites on a padded grid; weight (power diagram) makes some cells swell
  const B = 2, M = n + 2 * B;
  const sx = new Float32Array(M * M), sy = new Float32Array(M * M), sw = new Float32Array(M * M);
  const nx = new Float32Array(M * M), ny = new Float32Array(M * M), nr = new Float32Array(M * M), tone = new Float32Array(M * M);
  const big = (0.25 + 0.5 * V.organic) * (1 - 0.6 * L);
  for (let j = 0; j < M; j++) for (let i = 0; i < M; i++) {
    const q = j * M + i, gi = i - B, gj = j - B;
    sx[q] = (gi + 0.5 + jit * (H(gi, gj, 1) - 0.5)) * cs;
    sy[q] = (gj + 0.5 + jit * (H(gi, gj, 2) - 0.5)) * cs;
    const w = Math.pow(H(gi, gj, 3), 2.5) * big;
    sw[q] = (w * cs) * (w * cs) * 0.9;
    const a = H(gi, gj, 4) * TAU, d = H(gi, gj, 5) * 0.1 * cs;
    nx[q] = sx[q] + Math.cos(a) * d; ny[q] = sy[q] + Math.sin(a) * d;
    nr[q] = cs * (0.13 + 0.08 * H(gi, gj, 6) + 0.1 * w);
    const t = H(gi, gj, 7);
    tone[q] = t < 0.12 + 0.1 * V.chaos ? 2 : t; // 2 marks a stained (accent) cell
  }
  // a slow warp bends the lattice into tissue
  const wa = cs * (0.3 + 0.45 * V.organic + 0.15 * sig(z[22])) * (1 - 0.55 * L);
  const o1 = z[23] * 5 + 11, o2 = z[24] * 5 - 7, wf = 1.4 + 1.2 * rnd();
  const WG = 65;
  const GX = grid(WG, (x, y) => (fbm(x * wf + o1, y * wf, 3) - 0.5) * 2 * wa);
  const GY = grid(WG, (x, y) => (fbm(x * wf, y * wf + o2, 3) - 0.5) * 2 * wa);
  // ---- inks
  // brightfield stains: the two most chromatic palette tones (a slide is never grey)
  const vivid = [pal.acc, pal.acc2, pal.c[1], pal.c[2], pal.c[3]].map((c) => [c, oklch(c)[1] * (1.2 - Math.abs(oklch(c)[0] - 0.5))]).sort((a, b) => b[1] - a[1]);
  const stain = light ? vivid[0][0] : pal.c[3];
  const stain2 = light ? mixLab(vivid[1][0], pal.ink, 0.15) : pal.acc;
  const bgC = light ? mixLab(pal.paper, pal.c[3], 0.1) : mixc(pal.c[0], [0, 0, 0], 0.45);
  const outC = light ? pal.paper : [4, 4, 6];
  const cytoIn = light ? mixLab(pal.paper, stain, 0.16) : mixc(pal.c[0], pal.c[2], 0.22);
  const cytoEdge = light ? mixLab(pal.paper, stain, 0.42) : mixc(pal.c[0], pal.c[3], 0.45);
  const memC = light ? mixLab(stain, pal.ink, 0.35) : mixLab(pal.c[3], pal.c[4], 0.3);
  const nucC = light ? mixLab(pal.paper, stain2, 0.75) : mixLab(stain2, pal.c[4], 0.15);
  const nucRim = light ? mixLab(stain2, pal.ink, 0.45) : mixLab(stain2, [255, 255, 255], 0.35);
  const accIn = light ? mixLab(pal.paper, stain2, 0.3) : mixc(pal.c[0], pal.acc2, 0.35);
  const rimC = light ? pal.ink : pal.c[2];
  const gfo = rnd() * 50;

  pass(ctx, N, (d, R) => {
    const px = 1 / R;
    const cov = (x) => (x <= -0.5 ? 0 : x >= 0.5 ? 1 : x + 0.5);
    const E = new Float32Array(9), idx = new Int32Array(9);
    for (let y = 0; y < R; y++) {
      const v0 = (y + 0.5) / R;
      for (let x = 0; x < R; x++) {
        const u0 = (x + 0.5) / R;
        const o = (y * R + x) * 4;
        // view mask
        let mk = 1, rimA = 0, vig = 0;
        if (views) {
          mk = 0;
          for (const [cx, cy, r] of views) {
            const dd = Math.hypot(u0 - cx, v0 - cy);
            const m = cov((r - dd) / px);
            if (m > mk) { mk = m; vig = clamp((dd / r - 0.6) / 0.4); }
            rimA = Math.max(rimA, cov((0.0035 - Math.abs(dd - r)) / px));
          }
          if (mk <= 0 && rimA <= 0) { put(d, o, outC); continue; }
        }
        const u = u0 + bilinear(GX, WG, u0, v0), v = v0 + bilinear(GY, WG, u0, v0);
        const gi = Math.floor(u * n) + B, gj = Math.floor(v * n) + B;
        // nearest site in the power metric
        let best = 1e9, b = -1, k = 0;
        for (let j = gj - 1; j <= gj + 1; j++) for (let i = gi - 1; i <= gi + 1; i++) {
          if (i < 0 || j < 0 || i >= M || j >= M) continue;
          const q = j * M + i, dx = u - sx[q], dy = v - sy[q], p = dx * dx + dy * dy - sw[q];
          idx[k++] = q;
          if (p < best) { best = p; b = q; }
        }
        // distance to each bisector, rounded by a smooth minimum
        let s = 0, hard = 1e9;
        for (let t = 0; t < k; t++) {
          const q = idx[t];
          if (q === b) continue;
          const ex = sx[q] - sx[b], ey = sy[q] - sy[b], len = Math.hypot(ex, ey) || 1e-6;
          const dq = (u - sx[q]) ** 2 + (v - sy[q]) ** 2 - sw[q];
          const e = (dq - best) / (2 * len);
          if (e < hard) hard = e;
          s += Math.exp(-K * e);
        }
        const Ed = Math.min(hard, -Math.log(s) / K) - gap;
        const inside = cov(Ed / px);
        // cytoplasm: thick at the wall, clear in the middle, a little granular
        const t = clamp(Ed / (cs * 0.32));
        const gran = (noise(u * 70 + gfo, v * 70) - 0.5) * 0.4;
        const acc = tone[b] === 2;
        let c = mixc(cytoEdge, acc ? accIn : cytoIn, Math.pow(t, 0.55));
        c = mixc(c, light ? memC : cytoIn, clamp(gran * (light ? 0.35 : 0.5) + (light ? 0 : 0.1)));
        if (!light) c = mixc(c, memC, Math.exp(-Ed / (cs * 0.05)) * 0.45); // fluorescent wall glow
        // nucleus with a rim and a nucleolus
        const dn = Math.hypot(u - nx[b], v - ny[b]);
        const nc = cov((nr[b] - dn) / px) * cov((Ed - mw * 1.5) / px);
        if (nc > 0) {
          const rim = clamp((dn / nr[b] - 0.7) / 0.3);
          let ncol = mixc(nucC, nucRim, rim * rim);
          const dl = Math.hypot(u - nx[b] - nr[b] * 0.25, v - ny[b] + nr[b] * 0.2);
          ncol = mixc(ncol, nucRim, cov((nr[b] * 0.22 - dl) / px) * 0.85);
          ncol = mixc(ncol, light ? pal.paper : pal.c[4], clamp(-gran) * 0.25);
          c = mixc(c, ncol, nc);
        } else if (!light) {
          // a faint halo round each nucleus in fluorescence
          c = mixc(c, stain2, 0.18 * Math.exp(-(((dn - nr[b]) / (cs * 0.06)) ** 2)));
        }
        // membrane band just inside the gap
        const mem = cov(Ed / px) * (1 - cov((Ed - mw) / px));
        c = mixc(c, memC, mem);
        c = mixc(bgC, c, inside);
        if (views) {
          c = mixc(c, light ? mixLab(c, bgC, 0.6) : [0, 0, 0], vig * vig * (light ? 0.35 : 0.7));
          c = mixc(outC, c, mk);
          if (light) c = mixc(c, rimC, rimA * 0.8);
        }
        put(d, o, c);
      }
    }
  }, N > 400 ? 0.62 : 1, 168); // large covers: soft cells scale up cleanly

  if (!light) bloom(ctx, N, 0.35, 0.8);
  // glass glint on an eyepiece view
  if (views && !light) {
    ctx.save();
    for (const [cx, cy, r] of views) {
      ctx.beginPath(); ctx.arc(cx, cy, r, 0, TAU); ctx.clip();
      const g = ctx.createRadialGradient(cx - r * 0.45, cy - r * 0.5, 0, cx - r * 0.45, cy - r * 0.5, r * 0.9);
      g.addColorStop(0, rgba(pal.c[4], 0.08)); g.addColorStop(1, rgba(pal.c[4], 0));
      ctx.fillStyle = g; ctx.fillRect(cx - r, cy - r, 2 * r, 2 * r);
    }
    ctx.restore();
  }
}

export default {
  name: 'cells',
  ground: 'any',
  comps: ['bleed', 'centre', 'framed'],
  avoid: ['mosaic'],
  draw,
};
