/* The page light (Settings, Cover light, Pages), the phone's PageGlow.kt on the
   computer: a playlist's, album's, artist's or mix's page is lit by its header's
   art the way the full player is lit by its cover. The art blurred until only its
   light is left, toned so the words on it keep their contrast (Deep's darker,
   richer light in OLED), drawn toward one mood (the lead cover's strongest hue at
   each pixel's own lightness, so two hues never blur into brown and four covers
   never make a rainbow), in an ellipse round the header's cover that falls on a
   long eased curve into the panel.

   Pure numbers and pixels here (tested in desktop/test/pageglow.test.mjs); app.js
   reads the covers, makes the 96 px picture once per page and look, and places it
   with CSS (app.css .view.panel::before), so a still page costs nothing. */

/** The art is drawn this many pixels a side (four covers two by two) before the picture is made. */
export const SHEET = 48;
/** Then averaged down to this and blurred hard, grown to SIZE and blurred again, so stretching shows no crease. */
const SMALL = 32, BLUR_SMALL = 3, BLUR_SMALL_PASSES = 3;
export const SIZE = 96;
const BLUR_SMOOTH = 3, BLUR_SMOOTH_PASSES = 2;
/** Its shape, two layers of one picture: a halo round the header's cover, HALO cover widths to each side, falling
    on the phone's curve (CORE, FALL); and under it a band hanging from the page's top, at BAND of the halo's light,
    BAND_X page widths to each side (gone before the sides), gone TAIL px under the header, in the first songs. */
export const HALO = 0.95, BAND = 0.5, BAND_X = 0.6, TAIL = 140, CORE = 0.22, FALL = 1.6;
/** Light theme: the glow at this much. Grey, black or white art glows NEUTRAL, colourful art fully. */
export const LIGHT_K = 0.45;
const NEUTRAL = 0.5;
/** Mood: how far each colour is drawn toward the lead's strongest one. */
const MOOD = 0.7;
/** Toning, as the full player's (NowBackdrop.kt BackdropMath). */
const SATURATE = 1.5, DEEP_SATURATE = 1.9, GAIN = 0.85, CONTRAST = 4.5, MARGIN = 0.3, DEEP_TITLE = 7, DEEP_LIGHT = 0.8;

const clamp = (x, lo = 0, hi = 1) => Math.min(hi, Math.max(lo, x));
export const smooth = (a, b, x) => { const t = clamp((x - a) / (b - a)); return t * t * (3 - 2 * t); };
/** The light at r (1 = the ellipse's rim). */
export const fall = (r) => (1 - smooth(CORE, 1, r)) ** FALL;
export const linear = (c) => (c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4);
export const srgb = (l) => (l <= 0.0031308 ? l * 12.92 : 1.055 * l ** (1 / 2.4) - 0.055);
export const luminance = (r, g, b) => 0.2126 * r + 0.7152 * g + 0.0722 * b;
const lum = ([r, g, b]) => luminance(linear(r), linear(g), linear(b));
const byte = (v) => Math.round(clamp(v) * 255);

/**
 * How the picture is toned for a theme: dark with a ceiling (the brightest any part may be so the
 * words keep 4.5:1), light with a floor. `text` and `muted` are sRGB [r, g, b] in 0..1.
 */
export function look({ dark, deep, text, muted }) {
  const quiet = text.map((c, i) => muted[i] + (c - muted[i]) * 0.5); // the full player's quiet words
  const words = [text, quiet].map(lum);
  if (!dark) return { dark: false, deep: false, limit: clamp(Math.max(...words.map((l) => (CONTRAST + MARGIN) * (l + 0.05) - 0.05))) };
  const ceiling = clamp(Math.min(...words.map((l) => (l + 0.05) / (CONTRAST + MARGIN) - 0.05)));
  if (!deep) return { dark: true, deep: false, limit: ceiling };
  const title = (lum(text) + 0.05) / (DEEP_TITLE + MARGIN) - 0.05;
  return { dark: true, deep: true, limit: clamp(Math.min(title, ceiling) * DEEP_LIGHT) };
}
export const lookKey = (lk) => `${lk.dark ? 'd' : 'l'}${Math.round(lk.limit * 1000)}${lk.deep ? 'x' : ''}`;

/** Box blur of radius r, `passes` times along both axes; the edges hold their own colour. */
function blur(ch, n, r, passes) {
  const tmp = new Float32Array(n), span = 2 * r + 1;
  for (let p = 0; p < passes; p++) {
    for (let axis = 0; axis < 2; axis++) {
      for (let line = 0; line < n; line++) {
        const at = (k) => (axis === 0 ? line * n + k : k * n + line);
        let sum = 0;
        for (let k = -r; k <= r; k++) sum += ch[at(clamp(k, 0, n - 1))];
        for (let k = 0; k < n; k++) {
          tmp[k] = sum / span;
          sum += ch[at(Math.min(k + r + 1, n - 1))] - ch[at(Math.max(k - r, 0))];
        }
        for (let k = 0; k < n; k++) ch[at(k)] = tmp[k];
      }
    }
  }
}
/** n by n grown to m by m, bilinear. */
function grow(ch, n, m) {
  const out = new Float32Array(m * m), s = n / m;
  for (let y = 0; y < m; y++) {
    const fy = clamp((y + 0.5) * s - 0.5, 0, n - 1), y0 = Math.floor(fy), y1 = Math.min(y0 + 1, n - 1), ty = fy - y0;
    for (let x = 0; x < m; x++) {
      const fx = clamp((x + 0.5) * s - 0.5, 0, n - 1), x0 = Math.floor(fx), x1 = Math.min(x0 + 1, n - 1), tx = fx - x0;
      const a = ch[y0 * n + x0] + (ch[y0 * n + x1] - ch[y0 * n + x0]) * tx;
      const b = ch[y1 * n + x0] + (ch[y1 * n + x1] - ch[y1 * n + x0]) * tx;
      out[y * m + x] = a + (b - a) * ty;
    }
  }
  return out;
}
/** A fixed, even scatter in 0..1 for pixel i (a whisper of dither against bands). */
function dither(i) {
  let x = Math.imul(i, -0x61c88647);
  x ^= x >>> 15; x = Math.imul(x, 0x2c1b3c6d); x ^= x >>> 12;
  return (x >>> 8) / 16777216;
}

/**
 * The picture from a cover's pixels (RGBA, side by side): averaged down, blurred, grown, blurred
 * again, richer, toned for `lk`. SIZE by SIZE RGBA pixels, opaque.
 */
export function picture(px, side, lk) {
  const n = SMALL, r = new Float32Array(n * n), g = new Float32Array(n * n), b = new Float32Array(n * n), count = new Float32Array(n * n);
  for (let y = 0; y < side; y++) {
    const row = Math.floor(y * n / side) * n;
    for (let x = 0; x < side; x++) {
      const p = (y * side + x) * 4, i = row + Math.floor(x * n / side), a = px[p + 3] / 255;
      // Transparent parts count as black (the cover sits on black).
      r[i] += px[p] * a; g[i] += px[p + 1] * a; b[i] += px[p + 2] * a; count[i]++;
    }
  }
  for (let i = 0; i < n * n; i++) { const c = Math.max(count[i], 1) * 255; r[i] /= c; g[i] /= c; b[i] /= c; }
  for (const ch of [r, g, b]) blur(ch, n, BLUR_SMALL, BLUR_SMALL_PASSES);
  const m = SIZE, big = [grow(r, n, m), grow(g, n, m), grow(b, n, m)];
  for (const ch of big) blur(ch, m, BLUR_SMOOTH, BLUR_SMOOTH_PASSES);
  const sat = lk.deep ? DEEP_SATURATE : SATURATE;
  const out = new Uint8ClampedArray(m * m * 4);
  for (let i = 0; i < m * m; i++) {
    let lr = linear(clamp(big[0][i])), lg = linear(clamp(big[1][i])), lb = linear(clamp(big[2][i]));
    let l = luminance(lr, lg, lb);
    lr = clamp(l + (lr - l) * sat); lg = clamp(l + (lg - l) * sat); lb = clamp(l + (lb - l) * sat);
    l = luminance(lr, lg, lb);
    if (lk.dark) {
      // Held under the ceiling on a soft shoulder; the hue stays (all three channels by the same share).
      const k = l > 0 && lk.limit > 0 ? lk.limit * (1 - Math.exp(-GAIN * l / lk.limit)) / l : 0;
      lr *= k; lg *= k; lb *= k;
    } else {
      // Nothing darker than the floor: half a white veil, half the cover's own hue lifted to the same light.
      const f = lk.limit, to = f + (1 - f) * l;
      const vr = f + (1 - f) * lr, vg = f + (1 - f) * lg, vb = f + (1 - f) * lb;
      let hr = vr, hg = vg, hb = vb;
      if (l > 0.0005) {
        const k = to / l;
        hr = Math.min(lr * k, 1); hg = Math.min(lg * k, 1); hb = Math.min(lb * k, 1);
        const got = luminance(hr, hg, hb);
        if (got < to) { const w = (to - got) / (1 - got); hr += (1 - hr) * w; hg += (1 - hg) * w; hb += (1 - hb) * w; }
      }
      lr = (vr + hr) / 2; lg = (vg + hg) / 2; lb = (vb + hb) / 2;
    }
    const d = (dither(i) - 0.5) / 255;
    out[i * 4] = byte(srgb(lr) + d); out[i * 4 + 1] = byte(srgb(lg) + d); out[i * 4 + 2] = byte(srgb(lb) + d); out[i * 4 + 3] = 255;
  }
  return out;
}

/** How colourful RGBA pixels are: their mean chroma (0 grey, 1 pure colour everywhere). */
export function chroma(px) {
  let sum = 0;
  for (let p = 0; p < px.length; p += 4) sum += (Math.max(px[p], px[p + 1], px[p + 2]) - Math.min(px[p], px[p + 1], px[p + 2])) / 255;
  return sum / Math.max(px.length / 4, 1);
}
/** How much the art glows: NEUTRAL for grey, black or white art, 1 for colourful art. */
export const strength = (px) => NEUTRAL + (1 - NEUTRAL) * smooth(0.04, 0.16, chroma(px));
/** Which cover leads: the first, unless it is nearly grey and another has colour. */
export function lead(covers) {
  if (covers.length <= 1) return 0;
  const c = covers.map(chroma);
  const best = c.indexOf(Math.max(...c));
  return c[0] < 0.08 && c[best] > 2 * c[0] ? best : 0;
}
/** The art's strongest colour by hue (neighbouring hues as one), weighted by colour and light; null for grey art. */
export function swatch(px) {
  const bins = 18, w = new Float32Array(bins), sr = new Float32Array(bins), sg = new Float32Array(bins), sb = new Float32Array(bins);
  for (let p = 0; p < px.length; p += 4) {
    const r = px[p] / 255, g = px[p + 1] / 255, b = px[p + 2] / 255;
    const hi = Math.max(r, g, b), c = hi - Math.min(r, g, b);
    if (hi < 0.2 || c < 0.18) continue;
    const hue = ((Math.atan2(1.7320508 * (g - b), 2 * r - g - b) / (2 * Math.PI)) + 1) % 1;
    const i = clamp(Math.floor(hue * bins), 0, bins - 1), wt = c * hi;
    w[i] += wt; sr[i] += r * wt; sg[i] += g * wt; sb[i] += b * wt;
  }
  let best = -1, most = 0;
  for (let j = 0; j < bins; j++) {
    const v = w[j] + 0.5 * (w[(j + bins - 1) % bins] + w[(j + 1) % bins]);
    if (v > most) { most = v; best = j; }
  }
  if (best < 0) return null;
  const around = [(best + bins - 1) % bins, best, (best + 1) % bins];
  const ww = around.reduce((s, j) => s + w[j], 0);
  return [around.reduce((s, j) => s + sr[j], 0) / ww, around.reduce((s, j) => s + sg[j], 0) / ww, around.reduce((s, j) => s + sb[j], 0) / ww];
}
/** Yellow darkened is olive: a yellow (38 to 78 degrees) leans toward amber, as gold does in shade. */
export function warm([r, g, b]) {
  const hi = Math.max(r, g, b), lo = Math.min(r, g, b), c = hi - lo;
  if (c <= 0.0001) return [r, g, b];
  let h = 60 * (hi === r ? (((g - b) / c) % 6 + 6) % 6 : hi === g ? (b - r) / c + 2 : (r - g) / c + 4);
  if (h < 38 || h > 78) return [r, g, b];
  h -= 0.85 * (h - 38) * (1 - smooth(60, 78, h));
  const x = c * (1 - Math.abs(((h / 60) % 2) - 1));
  const [r1, g1, b1] = Math.floor(h / 60) === 0 ? [c, x, 0] : [x, c, 0];
  return [r1 + lo, g1 + lo, b1 + lo];
}
/** Mood: the picture's colours drawn MOOD of the way toward the lead colour, made as rich as the picture and as light as each pixel. */
export function mood(pic, color, lk) {
  const sat = lk.deep ? DEEP_SATURATE : SATURATE;
  let [lr, lg, lb] = warm(color).map(linear);
  const l0 = luminance(lr, lg, lb);
  lr = clamp(l0 + (lr - l0) * sat); lg = clamp(l0 + (lg - l0) * sat); lb = clamp(l0 + (lb - l0) * sat);
  const ll = Math.max(luminance(lr, lg, lb), 1e-4);
  const out = new Uint8ClampedArray(pic.length);
  for (let p = 0; p < pic.length; p += 4) {
    const r = linear(pic[p] / 255), g = linear(pic[p + 1] / 255), b = linear(pic[p + 2] / 255);
    const k = luminance(r, g, b) / ll;
    const ch = (a, t) => byte(srgb(a + (Math.min(t * k, 1) - a) * MOOD));
    out[p] = ch(r, lr); out[p + 1] = ch(g, lg); out[p + 2] = ch(b, lb); out[p + 3] = 255;
  }
  return out;
}

/** Up to four covers (RGBA, SHEET a side each) in one SHEET square: one fills it, four sit two by two (as the mosaic). */
export function sheet(covers) {
  if (covers.length < 4) return covers[0];
  const n = SHEET, half = n / 2, out = new Uint8ClampedArray(n * n * 4);
  for (let i = 0; i < 4; i++) {
    const ox = (i % 2) * half, oy = Math.floor(i / 2) * half;
    for (let y = 0; y < half; y++) for (let x = 0; x < half; x++) {
      const s = ((y * 2) * n + x * 2) * 4, d = ((oy + y) * n + ox + x) * 4;
      for (let k = 0; k < 4; k++) out[d + k] = covers[i][s + k];
    }
  }
  return out;
}

/**
 * The page's light from its header's covers (RGBA, SHEET a side each; the mosaic's four, or one):
 * the lead cover's picture toned for `lk`, in one mood. { pixels (SIZE square RGBA), strength }.
 */
export function make(covers, lk) {
  if (!covers.length) return null;
  const shown = covers.length >= 4 ? covers.slice(0, 4) : covers.slice(0, 1);
  const lc = shown[lead(shown)];
  const pic = picture(lc, SHEET, lk);
  const color = swatch(lc);
  return { pixels: color ? mood(pic, color, lk) : pic, strength: strength(lc) };
}

/**
 * The ellipse as CSS gradient stops: the light (as mask alpha) from the cover's middle out to the rim,
 * on the long eased fall. Enough stops that the curve reads smooth.
 */
export function maskStops(n = 14) {
  const out = [];
  for (let i = 0; i <= n; i++) {
    const r = i / n;
    out.push(`rgb(0 0 0 / ${fall(r).toFixed(4)}) ${(r * 100).toFixed(1)}%`);
  }
  return out.join(', ');
}
