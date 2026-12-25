// Still Music cover art: the shared toolkit (numbers, noise, colour, canvas, light, finish).
//
// Everything here is a pure function of its arguments: no Date, no Math.random, no DOM. All
// randomness comes from mulberry32 with fixed seeds, noise from fixed permutations, so the same
// inputs draw the same pixels in any worker. Coordinates are 0..1 of the cover unless noted.

export const TAU = Math.PI * 2;
export const clamp = (x, a = 0, b = 1) => (x < a ? a : x > b ? b : x);
export const mix = (a, b, t) => a + (b - a) * t;
export const smooth = (a, b, x) => { const t = clamp((x - a) / (b - a)); return t * t * (3 - 2 * t); };
export const sig = (x) => 1 / (1 + Math.exp(-1.7 * x)); // soft 0..1 for an N(0,1) input
export const fract = (x) => x - Math.floor(x);

/** mulberry32: small deterministic PRNG, 0..1. */
export function mulberry(a) {
  a |= 0;
  return () => {
    a = (a + 0x6d2b79f5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}
/** FNV-1a hash of a string. */
export function hashStr(s) {
  let h = 2166136261;
  for (let i = 0; i < s.length; i++) h = Math.imul(h ^ s.charCodeAt(i), 16777619);
  return h >>> 0;
}
/** A small random kit from a seed: r() 0..1, range, int, pick, normal, chance. */
export function rng(seed) {
  const r = mulberry(typeof seed === 'number' ? seed : hashStr(String(seed)));
  const k = () => r();
  k.range = (a, b) => a + (b - a) * r();
  k.int = (a, b) => a + Math.floor(r() * (b - a + 1));
  k.pick = (arr) => arr[Math.floor(r() * arr.length)];
  k.normal = () => Math.sqrt(-2 * Math.log(r() + 1e-12)) * Math.cos(TAU * r());
  k.chance = (p) => r() < p;
  /** Index from weights (any non negative numbers). */
  k.weighted = (w) => {
    let s = 0;
    for (const x of w) s += Math.max(0, x);
    let u = r() * s;
    for (let i = 0; i < w.length; i++) { u -= Math.max(0, w[i]); if (u <= 0) return i; }
    return w.length - 1;
  };
  return k;
}

// ---------------------------------------------------------------- noise
const PERM = (() => {
  const r = mulberry(1234);
  const p = Array.from({ length: 256 }, (_, i) => i);
  for (let i = 255; i > 0; i--) { const j = Math.floor(r() * (i + 1)); const t = p[i]; p[i] = p[j]; p[j] = t; }
  return Uint8Array.from([...p, ...p]);
})();
const GX = new Float32Array(256), GY = new Float32Array(256);
{
  const r = mulberry(4321);
  for (let i = 0; i < 256; i++) { const a = r() * TAU; GX[i] = Math.cos(a); GY[i] = Math.sin(a); }
}
/** Gradient (Perlin) noise, about -0.7..0.7, smooth and isotropic enough for art. */
export function perlin(x, y) {
  const xi = Math.floor(x), yi = Math.floor(y), xf = x - xi, yf = y - yi;
  const X = xi & 255, Y = yi & 255;
  const a = PERM[X + PERM[Y]], b = PERM[X + 1 + PERM[Y]], c = PERM[X + PERM[Y + 1]], d = PERM[X + 1 + PERM[Y + 1]];
  const u = xf * xf * xf * (xf * (xf * 6 - 15) + 10), v = yf * yf * yf * (yf * (yf * 6 - 15) + 10);
  const na = GX[a] * xf + GY[a] * yf, nb = GX[b] * (xf - 1) + GY[b] * yf;
  const nc = GX[c] * xf + GY[c] * (yf - 1), nd = GX[d] * (xf - 1) + GY[d] * (yf - 1);
  const x1 = na + (nb - na) * u, x2 = nc + (nd - nc) * u;
  return x1 + (x2 - x1) * v;
}
/** Noise in 0..1 (perlin remapped). */
export const noise = (x, y) => 0.5 + perlin(x, y) * 0.72;
/** Fractal sum, about 0..1. Each octave is turned a little so the grid never shows. */
export function fbm(x, y, oct = 4, lac = 2.03, gain = 0.5) {
  let s = 0, a = 0.5, w = 0;
  for (let i = 0; i < oct; i++) {
    s += a * perlin(x, y); w += a;
    const nx = x * 0.8 - y * 0.6, ny = x * 0.6 + y * 0.8;
    x = nx * lac + 3.1; y = ny * lac + 1.7; a *= gain;
  }
  return 0.5 + (s / w) * 0.9;
}
/** Ridged fractal: sharp creases, 0..1. */
export function ridged(x, y, oct = 4) {
  let s = 0, a = 0.5, w = 0;
  for (let i = 0; i < oct; i++) {
    const n = 1 - Math.abs(perlin(x, y) * 1.4);
    s += a * n * n; w += a;
    const nx = x * 0.8 - y * 0.6, ny = x * 0.6 + y * 0.8;
    x = nx * 2.1 + 5.3; y = ny * 2.1 + 2.9; a *= 0.5;
  }
  return s / w;
}
/** Curl of the noise field at (x, y): a divergence free direction (for smoke and flow). */
export function curl(x, y, e = 0.01) {
  const dx = (perlin(x + e, y) - perlin(x - e, y)) / (2 * e);
  const dy = (perlin(x, y + e) - perlin(x, y - e)) / (2 * e);
  return [dy, -dx];
}
/** Domain warp: fbm read at a point pushed by two more fbm fields. Returns 0..1. */
export function warp(x, y, amt = 1, oct = 3) {
  const qx = fbm(x, y, oct), qy = fbm(x + 5.2, y + 1.3, oct);
  return fbm(x + amt * (qx - 0.5) * 4, y + amt * (qy - 0.5) * 4, oct);
}
/** Narrow band noise: a sum of plane waves of one wavelength (Turing like stripes and spots). */
export function waves(seed, count = 9) {
  const r = mulberry(seed);
  const W = Array.from({ length: count }, (_, i) => {
    const a = (i / count) * Math.PI + r() * 0.3;
    return [Math.cos(a), Math.sin(a), r() * TAU];
  });
  return (x, y, f) => {
    let s = 0;
    for (const [cx, cy, ph] of W) s += Math.cos((x * cx + y * cy) * f + ph);
    return s / Math.sqrt(count * 0.5);
  };
}

// ---------------------------------------------------------------- colour
export const hex = (h) => [parseInt(h.slice(1, 3), 16), parseInt(h.slice(3, 5), 16), parseInt(h.slice(5, 7), 16)];
export const toHex = (c) => '#' + c.map((x) => Math.round(clamp(x, 0, 255)).toString(16).padStart(2, '0')).join('');
export const rgba = (c, a = 1) => `rgba(${Math.round(clamp(c[0], 0, 255))},${Math.round(clamp(c[1], 0, 255))},${Math.round(clamp(c[2], 0, 255))},${a})`;
export const mixc = (a, b, t) => [mix(a[0], b[0], t), mix(a[1], b[1], t), mix(a[2], b[2], t)];
export const lum = (c) => (0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]) / 255;
export const scale = (c, k) => [c[0] * k, c[1] * k, c[2] * k];
export const add = (a, b, k = 1) => [a[0] + b[0] * k, a[1] + b[1] * k, a[2] + b[2] * k];

const lin = (x) => { x /= 255; return x <= 0.04045 ? x / 12.92 : Math.pow((x + 0.055) / 1.055, 2.4); };
const gam = (x) => 255 * (x <= 0.0031308 ? 12.92 * x : 1.055 * Math.pow(x, 1 / 2.4) - 0.055);
/** sRGB 0..255 to OKLab. */
export function oklab([r, g, b]) {
  r = lin(r); g = lin(g); b = lin(b);
  const l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b);
  const m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b);
  const s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b);
  return [0.2104542553 * l + 0.793617785 * m - 0.0040720468 * s, 1.9779984951 * l - 2.428592205 * m + 0.4505937099 * s, 0.0259040371 * l + 0.7827717662 * m - 0.808675766 * s];
}
/** OKLab to sRGB 0..255 (clipped). */
export function fromOklab([L, a, b]) {
  const l = (L + 0.3963377774 * a + 0.2158037573 * b) ** 3;
  const m = (L - 0.1055613458 * a - 0.0638541728 * b) ** 3;
  const s = (L - 0.0894841775 * a - 1.291485548 * b) ** 3;
  return [
    gam(4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s),
    gam(-1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s),
    gam(-0.0041960863 * l - 0.7034186147 * m + 1.707614701 * s),
  ].map((x) => clamp(x, 0, 255));
}
/** OKLCh: lightness 0..1, chroma 0..0.37, hue in degrees. */
export const oklch = (c) => { const [L, a, b] = oklab(c); return [L, Math.hypot(a, b), ((Math.atan2(b, a) * 180) / Math.PI + 360) % 360]; };
/** OKLCh to sRGB, chroma reduced until it fits the gamut (keeps hue and lightness). */
export function fromOklch(L, C, H) {
  const h = (H * Math.PI) / 180;
  for (let i = 0; i < 12; i++) {
    const c = C * Math.pow(0.85, i);
    const lab = [L, c * Math.cos(h), c * Math.sin(h)];
    const l = (lab[0] + 0.3963377774 * lab[1] + 0.2158037573 * lab[2]) ** 3;
    const m = (lab[0] - 0.1055613458 * lab[1] - 0.0638541728 * lab[2]) ** 3;
    const s = (lab[0] - 0.0894841775 * lab[1] - 1.291485548 * lab[2]) ** 3;
    const r = 4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s;
    const g = -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s;
    const b = -0.0041960863 * l - 0.7034186147 * m + 1.707614701 * s;
    if (r >= -0.002 && r <= 1.002 && g >= -0.002 && g <= 1.002 && b >= -0.002 && b <= 1.002) return fromOklab(lab);
  }
  return fromOklab([L, 0, 0]);
}
/** Mix two colours in OKLab (even, no muddy middles). */
export const mixLab = (a, b, t) => { const p = oklab(a), q = oklab(b); return fromOklab([mix(p[0], q[0], t), mix(p[1], q[1], t), mix(p[2], q[2], t)]); };
/** A 256 step ramp through colour stops [[t, rgb], ...] mixed in OKLab. Returns Uint8ClampedArray(768). */
export function ramp(stops) {
  const lut = new Uint8ClampedArray(768);
  const labs = stops.map(([t, c]) => [t, oklab(c)]);
  for (let k = 0; k < 256; k++) {
    const t = k / 255;
    let i = 0;
    while (i < labs.length - 2 && t > labs[i + 1][0]) i++;
    const [t0, a] = labs[i], [t1, b] = labs[i + 1];
    const f = clamp((t - t0) / ((t1 - t0) || 1));
    const c = fromOklab([mix(a[0], b[0], f), mix(a[1], b[1], f), mix(a[2], b[2], f)]);
    lut[k * 3] = c[0]; lut[k * 3 + 1] = c[1]; lut[k * 3 + 2] = c[2];
  }
  return lut;
}
export const fromLut = (lut, t) => { const k = Math.round(clamp(t) * 255) * 3; return [lut[k], lut[k + 1], lut[k + 2]]; };

// ---------------------------------------------------------------- canvas
export function canvasOf(n, read = false, h = n) {
  const c = new OffscreenCanvas(Math.max(1, Math.round(n)), Math.max(1, Math.round(h)));
  return [c, c.getContext('2d', read ? { willReadFrequently: true } : undefined)];
}
/** The unit transform: draw in 0..1 on an N px canvas. */
export const unit = (ctx, N) => ctx.setTransform(N, 0, 0, N, 0, 0);
/** Pixel math at R = clamp(N * k, min, N), smoothly scaled onto ctx. fn(data, R) writes RGBA. */
export function pixelPass(ctx, N, fn, k = 0.5, min = 128) {
  const R = Math.round(Math.min(N, Math.max(min, N * k)));
  const [c, x] = canvasOf(R);
  const img = x.createImageData(R, R);
  fn(img.data, R);
  x.putImageData(img, 0, 0);
  ctx.save();
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.imageSmoothingEnabled = true;
  ctx.imageSmoothingQuality = 'high';
  ctx.drawImage(c, 0, 0, N, N);
  ctx.restore();
}
/** A blurred copy of a canvas (downsample, then smooth upscale): r is the blur as a share of the size. */
export function blurred(src, N, r = 0.03) {
  const s = Math.max(2, Math.round(N * Math.min(0.5, 0.35 / Math.max(0.004, r) / 10)));
  const s2 = Math.max(2, Math.round(s / 2));
  const [a, xa] = canvasOf(s), [b, xb] = canvasOf(s2), [o, xo] = canvasOf(N);
  xa.imageSmoothingQuality = xb.imageSmoothingQuality = xo.imageSmoothingQuality = 'high';
  xa.drawImage(src, 0, 0, s, s);
  xb.drawImage(a, 0, 0, s2, s2);
  xa.clearRect(0, 0, s, s);
  xa.drawImage(b, 0, 0, s, s);
  xo.drawImage(a, 0, 0, N, N);
  return o;
}
/** Soft glow: a wide and a narrow blur of the bright parts added back. */
export function bloom(ctx, N, strength = 0.5, wide = 1) {
  const a = Math.max(4, Math.round(N / 4)), b = Math.max(2, Math.round(N / (14 / wide)));
  const [ca, xa] = canvasOf(a), [cb, xb] = canvasOf(b);
  xa.imageSmoothingQuality = xb.imageSmoothingQuality = 'high';
  xa.drawImage(ctx.canvas, 0, 0, a, a);
  xb.drawImage(ca, 0, 0, b, b);
  xa.clearRect(0, 0, a, a);
  xa.drawImage(cb, 0, 0, a, a);
  ctx.save();
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.globalCompositeOperation = 'lighter';
  ctx.globalAlpha = strength;
  ctx.imageSmoothingQuality = 'high';
  ctx.drawImage(ca, 0, 0, N, N);
  ctx.restore();
}
/** Linear gradient fill of the whole unit square, top to bottom (or along angle a). */
export function fillGrad(ctx, stops, a = Math.PI / 2) {
  const dx = Math.cos(a) * 0.5, dy = Math.sin(a) * 0.5;
  const g = ctx.createLinearGradient(0.5 - dx, 0.5 - dy, 0.5 + dx, 0.5 + dy);
  for (const [t, c, al] of stops) g.addColorStop(t, rgba(c, al ?? 1));
  ctx.fillStyle = g;
  ctx.fillRect(-0.01, -0.01, 1.02, 1.02);
}
/** A radial glow at (x, y). */
export function glow(ctx, x, y, r, c, a = 1, op = 'source-over') {
  const g = ctx.createRadialGradient(x, y, 0, x, y, r);
  g.addColorStop(0, rgba(c, a));
  g.addColorStop(0.35, rgba(c, a * 0.45));
  g.addColorStop(1, rgba(c, 0));
  const was = ctx.globalCompositeOperation;
  ctx.globalCompositeOperation = op;
  ctx.fillStyle = g;
  ctx.fillRect(x - r, y - r, 2 * r, 2 * r);
  ctx.globalCompositeOperation = was;
}
/** A smooth closed blob path through n points around (x, y), radius r, wobble w. */
export function blobPath(ctx, x, y, r, w, n, R, squash = 1, rot = 0) {
  const pts = [];
  for (let i = 0; i < n; i++) {
    const a = rot + (i / n) * TAU;
    const rr = r * (1 + w * (R() * 2 - 1));
    pts.push([x + Math.cos(a) * rr, y + Math.sin(a) * rr * squash]);
  }
  ctx.beginPath();
  for (let i = 0; i <= n; i++) {
    const p = pts[i % n], q = pts[(i + 1) % n];
    const mx = (p[0] + q[0]) / 2, my = (p[1] + q[1]) / 2;
    if (i === 0) ctx.moveTo(mx, my); else ctx.quadraticCurveTo(p[0], p[1], mx, my);
  }
  ctx.closePath();
  return pts;
}

// ---------------------------------------------------------------- light
/** Normalised 3 vector. */
export const norm3 = (x, y, z) => { const n = Math.hypot(x, y, z) || 1; return [x / n, y / n, z / n]; };
/** A light direction from an angle in the picture (radians, 0 = from the right) and a height 0..1. */
export const lightFrom = (a, h = 0.6) => norm3(Math.cos(a) * (1 - h), Math.sin(a) * (1 - h), h);
/**
 * A studio environment for reflective things, read by a reflected direction (x right, y down,
 * z towards the viewer): a sky ramp above, a lit floor below, a bright horizon line with a dark
 * band under it, and soft boxes. Returns rgb 0..255 (may exceed 255 in the lights).
 */
export function studioEnv(pal, turn = 0, boxes = 3, lift = 0) {
  const zen = mixc(mixc(pal.c[1], pal.c[0], 0.3), pal.c[2], lift), hor = mixc(pal.c[3], pal.acc2 || pal.c[3], 0.2);
  const near = mixc(pal.c[0], pal.c[1], lift), far = mixc(mixc(pal.c[2], pal.c[1], 0.4), pal.c[3], lift * 0.7);
  const white = mixc(pal.c[4], [255, 255, 255], 0.5), acc = pal.acc;
  const B = [
    [-0.75, -0.2, 0.25, 0.85, white, 1.3], // big key box, upper left
    [0.9, 1.25, -0.05, 0.7, white, 1.0], // strip on the right
    [-0.15, 0.25, 0.55, 0.75, acc, 0.9], // a coloured bar high up
    [2.4, 3.3, 0.1, 0.5, white, 0.8], // behind the viewer
  ].slice(0, boxes + 1);
  const box = (v, a, b, e) => clamp((v - a) / e) * clamp((b - v) / e);
  return (rx, ry, rz) => {
    const el = -ry, az = Math.atan2(rx, rz) + turn;
    let c;
    if (el > 0) c = mixc(hor, zen, Math.pow(Math.min(1, el), 0.5));
    else c = mixc(near, far, Math.pow(Math.min(1, -el), 0.7));
    const band = Math.exp(-((el + 0.06) ** 2) / 0.003);
    c = scale(c, 1 - 0.55 * band);
    c = add(c, white, Math.exp(-(el * el) / 0.0012) * 1.1);
    for (const [a0, a1, e0, e1, col, k] of B) {
      let a = az;
      while (a < a0 - Math.PI) a += TAU;
      while (a > a1 + Math.PI) a -= TAU;
      const m = box(a, a0, a1, 0.06) * box(el, e0, e1, 0.04);
      if (m > 0) c = add(c, col, m * k);
    }
    return c;
  };
}
/** Thin film interference tint for a view angle (iridescence): rgb multipliers about 0..1.4. */
export function thinFilm(cosT, thick) {
  const d = thick * (1.2 + 1.3 * (1 - cosT));
  return [0.65 + 0.5 * Math.cos(TAU * (d * 1.0)), 0.65 + 0.5 * Math.cos(TAU * (d * 1.18 + 0.33)), 0.65 + 0.5 * Math.cos(TAU * (d * 1.4 + 0.66))];
}

// ---------------------------------------------------------------- finish
/** Vignette, fine grain (grain also hides banding) and an optional warm or cold cast. */
export function finish(ctx, N, F) {
  const { seed = 1, vignette = 0.4, grain = 0.5, light = false } = F;
  if (vignette > 0) {
    ctx.save();
    ctx.setTransform(N, 0, 0, N, 0, 0);
    const g = ctx.createRadialGradient(0.5, 0.5, 0.28, 0.5, 0.5, 0.78);
    g.addColorStop(0, 'rgba(0,0,0,0)');
    g.addColorStop(1, light ? `rgba(60,45,30,${0.35 * vignette})` : `rgba(0,0,0,${vignette})`);
    ctx.fillStyle = g;
    ctx.fillRect(0, 0, 1, 1);
    ctx.restore();
  }
  if (grain <= 0) return;
  const img = ctx.getImageData(0, 0, N, N), d = img.data;
  let h = (seed | 0) || 1;
  const amp = (N < 96 ? 1.5 : 4) * grain; // a fine finish against banding, never a visible texture
  for (let i = 0; i < d.length; i += 4) {
    h ^= h << 13; h ^= h >>> 17; h ^= h << 5; // xorshift32
    const n = ((h >>> 24) / 255 - 0.5) * amp;
    d[i] += n; d[i + 1] += n; d[i + 2] += n;
  }
  ctx.putImageData(img, 0, 0);
}
/** Ordered dither matrix (Bayer 4x4), 0..1 thresholds. */
export const BAYER4 = [0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5].map((v) => (v + 0.5) / 16);
