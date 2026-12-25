// Helpers shared by the iris, glass, clay, gel and neon materials.
import { clamp, mix, mixc, canvasOf, blurred, pixelPass, norm3 } from '../kit.js';
import { sampleForm } from '../forms.js';

/** Separable box blur of an R x R field, radius r, in place. */
function blur(F, R, r) {
  const tmp = new Float32Array(R), w = 2 * r + 1;
  for (let pass = 0; pass < 2; pass++) {
    for (let a = 0; a < R; a++) {
      const at = pass ? (b) => b * R + a : (b) => a * R + b;
      let acc = 0;
      for (let b = -r; b <= r; b++) acc += F[at(clamp(b, 0, R - 1))];
      for (let b = 0; b < R; b++) {
        tmp[b] = acc / w;
        acc += F[at(Math.min(R - 1, b + r + 1))] - F[at(Math.max(0, b - r))];
      }
      for (let b = 0; b < R; b++) F[at(b)] = tmp[b];
    }
  }
}

/**
 * sampleForm plus a broad swell over the whole shape. The forms.js dome only rises 3.5 bevels in
 * from the edge, so a bleeding form (2x the frame) is flat over most of the cover and every
 * material goes flat or mottled there. This adds a smooth pillow scaled by the shape's own
 * largest inner distance, so a big form curves across the frame and a small one is unchanged.
 * amt: how far the normals tilt at the swell's flanks (0.5 is a soft pillow).
 */
export function sampleBig(form, R, relief = 1, amt = 0.55) {
  const G = sampleForm(form, R, relief), n = R * R, B = new Float32Array(n);
  let dm = 0;
  for (let k = 0; k < n; k++) if (-G.D[k] > dm) dm = -G.D[k];
  const th = form.thick;
  if (dm < th * 4) return G; // small pieces: the bevel already rounds them
  for (let k = 0; k < n; k++) { const t = clamp(-G.D[k] / dm); B[k] = Math.sqrt(1 - (1 - t) * (1 - t)); }
  const r = Math.max(1, Math.round(dm * R * 0.18));
  blur(B, R, r); blur(B, R, r);
  const hs = amt * dm * R * Math.min(1, (dm - th * 4) / (th * 4)); // slope per grid step, fades in with size
  const { NX, NY, NZ } = G;
  for (let j = 0; j < R; j++) for (let i = 0; i < R; i++) {
    const k = j * R + i;
    const l = B[j * R + Math.max(0, i - 1)], rr = B[j * R + Math.min(R - 1, i + 1)];
    const u = B[Math.max(0, j - 1) * R + i], dn = B[Math.min(R - 1, j + 1) * R + i];
    const gx = -(rr - l) * 0.5 * hs, gy = -(dn - u) * 0.5 * hs;
    // tilt the bevel normal by the swell: add the slopes, renormalise
    const nz = NZ[k], nx = NX[k] / nz + gx, ny = NY[k] / nz + gy, m = Math.hypot(nx, ny, 1);
    NX[k] = nx / m; NY[k] = ny / m; NZ[k] = 1 / m;
  }
  G.B = B;
  return G;
}

/** The ground as drawn so far, with a sampler bg(x, y) -> [r, g, b] in cover units (bilinear). */
export function grab(ctx, N) {
  const img = ctx.getImageData(0, 0, N, N), d = img.data;
  const at = (x, y) => {
    const fx = clamp(x * N - 0.5, 0, N - 1.001), fy = clamp(y * N - 0.5, 0, N - 1.001);
    const ix = fx | 0, iy = fy | 0, tx = fx - ix, ty = fy - iy;
    const o = (iy * N + ix) * 4, o2 = o + N * 4;
    const c = [0, 0, 0];
    for (let ch = 0; ch < 3; ch++) c[ch] = mix(mix(d[o + ch], d[o + 4 + ch], tx), mix(d[o2 + ch], d[o2 + 4 + ch], tx), ty);
    return c;
  };
  return { img, at, chan: (x, y, ch) => {
    const fx = clamp(x * N - 0.5, 0, N - 1.001), fy = clamp(y * N - 0.5, 0, N - 1.001);
    const ix = fx | 0, iy = fy | 0, tx = fx - ix, ty = fy - iy;
    const o = (iy * N + ix) * 4 + ch, o2 = o + N * 4;
    return mix(mix(d[o], d[o + 4], tx), mix(d[o2], d[o2 + 4], tx), ty);
  } };
}

/**
 * Shade a form pixel by pixel over the ground. fn(k, G, x, y, bg) returns [r, g, b] for a pixel
 * inside the form (k: index into the grid G from sampleForm); the result is laid over the ground
 * by the form's coverage.
 */
export function shade(ctx, N, form, relief, fn, k = 0.6, min = 150, ground = null, seam = null, swell = 0.55) {
  const B = ground || grab(ctx, N);
  pixelPass(ctx, N, (d, R) => {
    const G = sampleBig(form, R, relief, swell);
    for (let p = 0; p < R * R; p++) {
      const i = p % R, j = (p / R) | 0, o = p * 4;
      const x = (i + 0.5) / R, y = (j + 0.5) / R;
      let c = B.at(x, y);
      // the ground right beside the form: a dark seam between pieces that touch (occlusion)
      if (seam && G.D[p] > 0) c = mixc(c, seam.c, seam.a * Math.exp(-G.D[p] / seam.w));
      const m = G.M[p];
      if (m > 0) c = mixc(c, fn(p, G, x, y, B), m);
      d[o] = c[0]; d[o + 1] = c[1]; d[o + 2] = c[2]; d[o + 3] = 255;
    }
  }, k, min);
}

/** A soft shadow of the form in a colour (multiply on light grounds, normal on dark), offset from the light. */
export function tintedShadow(ctx, N, S, form, col, strength = 0.5, off = 0.04, blur = 0.05, op = null) {
  const R = Math.max(48, Math.round(N / 4));
  const [c, x] = canvasOf(R);
  const img = x.createImageData(R, R);
  const L = S.lightInfo?.L || [-0.5, -0.5, 0.7];
  const ox = -L[0] * off, oy = -L[1] * off + off * 0.5;
  for (let j = 0; j < R; j++) for (let i = 0; i < R; i++) {
    const dd = form.d((i + 0.5) / R - ox, (j + 0.5) / R - oy);
    const o = (j * R + i) * 4;
    img.data[o] = col[0]; img.data[o + 1] = col[1]; img.data[o + 2] = col[2];
    img.data[o + 3] = clamp(0.5 - dd * 14) * 255;
  }
  x.putImageData(img, 0, 0);
  const b = blurred(c, N, blur);
  ctx.save();
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.globalAlpha = strength;
  ctx.globalCompositeOperation = op || (S.light ? 'multiply' : 'source-over');
  ctx.drawImage(b, 0, 0, N, N);
  ctx.restore();
}

/** Light helpers: the key light L (and the second light of neon moods), half vectors for the view (0, 0, 1). */
export function lights(S) {
  const li = S.lightInfo || { L: norm3(-0.5, -0.6, 0.65), rim: 0.3, soft: 0.6, fill: 0.3, mood: 'soft' };
  const L = li.L, H = norm3(L[0], L[1], L[2] + 1);
  const L2 = li.L2 || null, H2 = L2 ? norm3(L2[0], L2[1], L2[2] + 1) : null;
  return { li, L, H, L2, H2 };
}
export const dot3 = (n, v) => n[0] * v[0] + n[1] * v[1] + n[2] * v[2];

/**
 * A studio reflection looked up by the surface normal: env(rx, ry, rz) sampled once on a grid of
 * normals and read back bilinearly (the per pixel atan2 and boxes were half of chrome's time).
 */
export function envByNormal(env, n = 128) {
  const T = new Float32Array(n * n * 3);
  for (let j = 0; j < n; j++) for (let i = 0; i < n; i++) {
    let nx = (i / (n - 1)) * 2 - 1, ny = (j / (n - 1)) * 2 - 1;
    const l = Math.hypot(nx, ny);
    if (l > 0.999) { nx *= 0.999 / l; ny *= 0.999 / l; }
    const nz = Math.sqrt(1 - nx * nx - ny * ny), c = env(2 * nz * nx, 2 * nz * ny, 2 * nz * nz - 1), o = (j * n + i) * 3;
    T[o] = c[0]; T[o + 1] = c[1]; T[o + 2] = c[2];
  }
  return (nx, ny) => {
    const fx = clamp((nx + 1) * 0.5, 0, 1) * (n - 1.001), fy = clamp((ny + 1) * 0.5, 0, 1) * (n - 1.001);
    const i = fx | 0, j = fy | 0, u = fx - i, v = fy - j, o = (j * n + i) * 3, o2 = o + n * 3;
    const c = [0, 0, 0];
    for (let ch = 0; ch < 3; ch++) c[ch] = mix(mix(T[o + ch], T[o + 3 + ch], u), mix(T[o2 + ch], T[o2 + 3 + ch], u), v);
    return c;
  };
}

/**
 * The key light's fall across the whole cover, 0 (far side) .. 1 (the side it comes from). One
 * light for the frame: a bleed's big surface turns from lit to shade, and a field of copies is
 * lit as one sheet instead of each copy alike.
 */
export function falloff(S, k = 1.1) {
  const L = S.lightInfo?.L || [-0.5, -0.6, 0.62], n = Math.hypot(L[0], L[1]) || 1, lx = L[0] / n, ly = L[1] / n;
  return (x, y) => clamp(0.5 + k * ((x - 0.5) * lx + (y - 0.5) * ly));
}
