// contour: the form as a topographic island. Its height rises from the coast inwards (with a
// little terrain noise so lines wander); iso lines every step, every fifth one heavier and in the
// accent, hypsometric tints or stepped terraces under them, hill shading from the key light, and
// faint depth lines in the sea around the coast. Ink on paper, or glowing lines in the dark.
import { clamp, mix, smooth, fbm, mixc, mixLab, bloom, norm3 } from '../kit.js';
import { distGrid, bilerp, keyLight } from './_g3.js';

function render(ctx, N, S, form) {
  const { pal, light, rnd, z, V } = S;
  const R0 = Math.max(40, Math.min(N, 150));
  const G = distGrid(form, R0);
  // Step between iso lines, in cover units, so thin forms get few lines and big ones many.
  const step = 0.016 + 0.006 * rnd();
  const levels = clamp(Math.round(G.maxIn / step), 3, 16);
  const ox = z[21] * 3 + 40, oy = z[22] * 3 + 40, rough = 0.16 + 0.1 * V.organic + 0.06 * rnd();
  // a few secondary summits inside the form, so it reads as land and not as an offset outline
  const peaks = [];
  for (let t = 0; t < 40 && peaks.length < 3; t++) {
    const px = rnd(), py = rnd(), dd = form.d(px, py);
    if (dd < -0.35 * G.maxIn) peaks.push([px, py, 0.25 + 0.3 * rnd(), (0.25 + 0.35 * rnd()) * G.maxIn]);
  }
  const terraces = rnd() < 0.4;
  // Height on the grid: 0 at the coast, 1 at the deepest inside; negative at sea.
  const H = new Float32Array(R0 * R0);
  for (let j = 0; j < R0; j++) for (let i = 0; i < R0; i++) {
    const k = j * R0 + i, d = G.D[k], x = (i + 0.5) / R0, y = (j + 0.5) / R0;
    const n = fbm(x * 3 + ox, y * 3 + oy, 2) - 0.5;
    if (d < 0) {
      const base = Math.pow(clamp(-d / G.maxIn), 0.85);
      let hp = 0;
      for (const [qx, qy, a, r] of peaks) hp += a * Math.exp(-((x - qx) ** 2 + (y - qy) ** 2) / (r * r)) * smooth(0, 0.25, base);
      H[k] = base * 0.8 + hp + rough * n * (0.25 + 0.75 * base);
    } else H[k] = -d;
  }
  let top = 0;
  for (let k = 0; k < H.length; k++) if (G.D[k] < 0 && H[k] > top) top = H[k];
  if (top > 0) for (let k = 0; k < H.length; k++) if (G.D[k] < 0) H[k] = Math.max(0, H[k] / top);
  // Gradients (per cover unit) for anti aliasing and hill shading.
  const GX = new Float32Array(R0 * R0), GY = new Float32Array(R0 * R0);
  for (let j = 0; j < R0; j++) for (let i = 0; i < R0; i++) {
    const k = j * R0 + i;
    const l = H[j * R0 + Math.max(0, i - 1)], r = H[j * R0 + Math.min(R0 - 1, i + 1)];
    const u = H[Math.max(0, j - 1) * R0 + i], dn = H[Math.min(R0 - 1, j + 1) * R0 + i];
    GX[k] = (r - l) * 0.5 * R0; GY[k] = (dn - u) * 0.5 * R0;
  }
  const Lg = keyLight(S).L;
  const lineC = light ? pal.ink : mixc(pal.c[3], pal.c[4], 0.4);
  const idxC = light ? mixLab(pal.acc, pal.ink, 0.15) : pal.acc;
  const seaC = light ? mixc(pal.ink, pal.paper, 0.45) : mixc(pal.c[2], pal.c[3], 0.4);
  const coastC = light ? pal.ink : pal.c[4];
  // Land tints: low to high.
  const lo = light ? mixLab(pal.paper, pal.c[3], 0.28) : mixc(pal.c[1], pal.c[0], 0.3);
  const hi = light ? mixLab(pal.paper, pal.c[2], 0.6) : mixc(pal.c[2], pal.c[1], 0.35);
  const wpx = Math.max(0.7, N * (light ? 0.0021 : 0.0024)); // line width in px
  const img = ctx.getImageData(0, 0, N, N), d = img.data;
  for (let py = 0; py < N; py++) for (let px = 0; px < N; px++) {
    const x = (px + 0.5) / N, y = (py + 0.5) / N, o = (py * N + px) * 4;
    const h = bilerp(H, R0, x, y), dist = bilerp(G.D, R0, x, y);
    let r = d[o], g = d[o + 1], b = d[o + 2];
    const coverPx = 0.5 - dist * N; // coastline anti aliasing
    if (dist < 2 / N) {
      const land = clamp(coverPx + 0.5);
      const gx = bilerp(GX, R0, x, y), gy = bilerp(GY, R0, x, y);
      const t = clamp(h);
      const tq = terraces ? Math.floor(t * levels) / levels : t;
      let c = mixLab(lo, hi, Math.pow(tq, 0.9));
      const n = norm3(-gx * 0.035, -gy * 0.035, 1);
      const ndl = n[0] * Lg[0] + n[1] * Lg[1] + n[2] * Lg[2];
      const sh = clamp(0.55 + 0.6 * (ndl - Lg[2]) + 0.45);
      c = light ? mixc(c, mixc(c, pal.ink, 0.35), clamp(1 - sh)) : mixc(mixc(c, pal.c[0], 0.5), c, sh);
      // iso lines of the land
      const v = t * levels;
      const gpx = Math.hypot(gx, gy) * levels / N + 1e-6;
      const k = Math.round(v), dl = Math.abs(v - k) / gpx;
      const isIdx = k % 5 === 0 && k > 0;
      const w = isIdx ? wpx * 2.1 : wpx;
      const spacingPx = 1 / gpx;
      let a = clamp(w / 2 + 0.5 - dl) * clamp((spacingPx - 1.2) / 3) * (k > 0 && k <= levels ? 1 : 0);
      const lc = isIdx ? idxC : lineC;
      c = mixc(c, lc, a * (light ? 0.85 : 0.9));
      r = mix(r, c[0], land); g = mix(g, c[1], land); b = mix(b, c[2], land);
    }
    // the coastline
    const cl = clamp(wpx * 0.75 + 0.5 - Math.abs(dist * N));
    if (cl > 0) { r = mix(r, coastC[0], cl); g = mix(g, coastC[1], cl); b = mix(b, coastC[2], cl); }
    // depth lines at sea, fading out from the coast
    if (dist > 0 && dist < 0.15) {
      const sv = dist / 0.03, sk = Math.round(sv);
      if (sk > 0) {
        const a = clamp(wpx * 0.7 / 2 + 0.5 - Math.abs(sv - sk) * 0.03 * N) * (1 - dist / 0.15) * 0.55 * clamp((0.03 * N - 1.2) / 3);
        r = mix(r, seaC[0], a); g = mix(g, seaC[1], a); b = mix(b, seaC[2], a);
      }
    }
    d[o] = r; d[o + 1] = g; d[o + 2] = b;
  }
  ctx.putImageData(img, 0, 0);
  if (!light) bloom(ctx, N, 0.32);
}

export default {
  name: 'contour', relief: 1, print: true, noReflect: true,
  backdrops: ['flat', 'paper', 'grid'],
  comps: ['bleed', 'tile', 'field', 'symmetric'],
  forms: ['blob', 'ring', 'pill', 'arch', 'squiggle', 'spiral', 'crescent', 'shard', 'stack', 'geo', 'wave', 'splash', 'links', 'drop', 'planet'], // not flower: its creased distance knots the lines
  avoid: ['screen', 'mosaic', 'reeded', 'dither', 'glitch', 'vhs', 'crt'], // fine lines drown under coarse textures
  render,
};
