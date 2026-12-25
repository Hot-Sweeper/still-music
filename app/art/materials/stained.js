// stained: stained glass. The square is cut into Voronoi cells; cells inside the form are
// saturated palette glass lit by the form's shading, brightest at each pane's heart, cells
// outside are a quieter window (or paper, on a light ground). Dark lead runs between the panes
// and heavier along the form's outline; light glows through (bloom), and a faint ripple in each
// pane reads as poured glass.
import { clamp, mix, fbm, noise, mixc, mixLab, bloom, mulberry } from '../kit.js';
import { sampleForm } from '../forms.js';
import { bilerp, keyLight } from './_g3.js';
import { contactShadow } from './chrome.js';

function render(ctx, N, S, form) {
  const { pal, light, rnd, z, V, comp } = S;
  // panes across: big panes for a bleed or tiles, a few more for a field of small copies
  const G = (comp.kind === 'field' ? 11 : 8) + Math.floor(rnd() * 4 + V.chaos * 2);
  const full = comp.kind === 'bleed' || comp.kind === 'tile' || comp.kind === 'field' || rnd() < (light ? 0.35 : 0.45); // the ground is glass too
  // Jittered points, one per grid cell, with a margin ring.
  const W = G + 2, P = new Float32Array(W * W * 2), C = new Uint8Array(W * W);
  const r = mulberry((S.seed ^ 0x57a1) >>> 0);
  for (let j = 0; j < W; j++) for (let i = 0; i < W; i++) {
    const k = j * W + i;
    P[k * 2] = (i - 1 + 0.12 + 0.76 * r()) / G;
    P[k * 2 + 1] = (j - 1 + 0.12 + 0.76 * r()) / G;
    // neighbouring panes lean to the same colour (a slow field across the window), a few break out
    const f = noise(P[k * 2] * 1.7 + 11.3 + (S.seed % 97), P[k * 2 + 1] * 1.7 + 5.1);
    C[k] = r() < 0.22 ? Math.floor(r() * 251) : Math.floor(clamp(f * 1.25 - 0.12) * 5.999);
  }
  // Glass colours: saturated ones for the form, quiet ones for the window around it.
  const inC = [pal.c[2], pal.c[3], pal.acc, pal.acc2, mixLab(pal.c[3], pal.acc, 0.5), mixLab(pal.c[2], pal.acc2, 0.4)];
  const outC = !full ? null : light
    ? [mixLab(pal.paper, pal.c[3], 0.25), mixLab(pal.paper, pal.c[3], 0.12), mixLab(pal.paper, pal.acc2, 0.15)]
    : [mixc(pal.c[1], pal.c[2], 0.35), pal.c[1], mixc(pal.c[1], pal.acc2, 0.25), mixc(pal.c[1], pal.c[0], 0.3)];
  const lead = light ? mixc(pal.ink, [0, 0, 0], 0.2) : mixc(pal.c[0], [0, 0, 0], 0.6);
  const R0 = Math.max(40, Math.min(N, 160));
  const F = sampleForm(form, R0, 1.2);
  const L = keyLight(S).L;
  const wl = Math.max(0.9, N * 0.0055); // lead width, px
  const ox = z[23] * 3 + 20, oy = z[24] * 3 + 20;
  if (!full) contactShadow(ctx, N, S, form, light ? 0.3 : 0.55);
  // poured glass ripple, on the coarse grid
  const RIP = new Float32Array(R0 * R0);
  for (let j = 0; j < R0; j++) for (let i = 0; i < R0; i++) RIP[j * R0 + i] = fbm(((i + 0.5) / R0) * 22 + ox, ((j + 0.5) / R0) * 22 + oy, 2) - 0.5;
  const img = ctx.getImageData(0, 0, N, N), d = img.data;
  for (let py = 0; py < N; py++) {
    const y = (py + 0.5) / N, cj = Math.floor(y * G) + 1;
    for (let px = 0; px < N; px++) {
      const x = (px + 0.5) / N, ci = Math.floor(x * G) + 1;
      // nearest point
      let best = -1, bd = Infinity;
      for (let dj = -1; dj <= 1; dj++) for (let di = -1; di <= 1; di++) {
        const jj = cj + dj, ii = ci + di;
        if (jj < 0 || jj >= W || ii < 0 || ii >= W) continue;
        const k = jj * W + ii, dx = x - P[k * 2], dy = y - P[k * 2 + 1], dd = dx * dx + dy * dy;
        if (dd < bd) { bd = dd; best = k; }
      }
      const ax = P[best * 2], ay = P[best * 2 + 1];
      // distance to the nearest bisector (the lead between panes)
      let edge = Infinity;
      const bj = (best / W) | 0, bi = best - bj * W;
      for (let dj = -1; dj <= 1; dj++) for (let di = -1; di <= 1; di++) {
        const jj = bj + dj, ii = bi + di;
        if (jj < 0 || jj >= W || ii < 0 || ii >= W) continue;
        const k = jj * W + ii;
        if (k === best) continue;
        const bx = P[k * 2], by = P[k * 2 + 1], ex = bx - ax, ey = by - ay, el = Math.hypot(ex, ey);
        const e = ((x - (ax + bx) / 2) * ex + (y - (ay + by) / 2) * ey) / el;
        if (-e < edge) edge = -e;
      }
      const o = (py * N + px) * 4;
      const dist = bilerp(F.D, R0, x, y);
      // a pane belongs to the form when its point or this pixel is inside: cut panes along the outline
      const isForm = dist < 0;
      let c;
      if (isForm || outC) {
        const h = C[best];
        if (isForm) {
          c = inC[h % inC.length];
          const nx = bilerp(F.NX, R0, x, y), ny = bilerp(F.NY, R0, x, y), nz = bilerp(F.NZ, R0, x, y);
          const ndl = nx * L[0] + ny * L[1] + nz * L[2];
          const lit = 0.55 + 0.75 * clamp(ndl);
          c = [c[0] * lit, c[1] * lit, c[2] * lit];
        } else c = outC[h % outC.length];
        // light gathers at the heart of each pane, glass ripples a little
        const heart = clamp(edge * G * 2.2);
        const rip = bilerp(RIP, R0, x, y);
        const k = (light ? 0.85 + 0.15 * heart : 0.7 + 0.45 * heart) * (1 + rip * (isForm ? 0.14 : 0.08));
        c = [c[0] * k, c[1] * k, c[2] * k];
        if (!isForm && !light) c = mixc(c, pal.c[0], 0.25);
      } else c = [d[o], d[o + 1], d[o + 2]];
      // lead: between panes (where glass is), heavier along the outline
      let a = 0;
      if (isForm || outC) a = clamp(wl / 2 + 0.5 - edge * N);
      a = Math.max(a, clamp(wl * 0.85 + 0.5 - Math.abs(dist) * N));
      d[o] = mix(c[0], lead[0], a); d[o + 1] = mix(c[1], lead[1], a); d[o + 2] = mix(c[2], lead[2], a);
    }
  }
  ctx.putImageData(img, 0, 0);
  bloom(ctx, N, light ? 0.12 : 0.42);
}

export default {
  name: 'stained', relief: 1.2, noReflect: true,
  backdrops: ['flat', 'paper', 'stars'],
  comps: ['bleed', 'tile', 'field', 'symmetric'],
  avoid: ['mosaic', 'screen', 'dither', 'reeded', 'glitch'],
  render,
};
