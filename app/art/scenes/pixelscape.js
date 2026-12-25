// pixelscape: a whole pixel art picture, never an icon on a ground. A real grid of square cells
// (about 32 to 64 across, chosen per seed), drawn cell by cell from a small hue shifted ramp of
// the palette (shadows cooler, lights warmer, at most eight colours a scene), then scaled up with
// nearest neighbour only. Hand pixel rules: one light per scene, clean stepped edges, ordered
// dithering only where two sky bands meet and in a moon's halo, nothing else speckled.
// Scenes: a night skyline with lit windows and a moon, layered mountains at sunset, a sea with a
// sun and its broken reflection, a starfield with a big planet cropped by the frame, rolling hills
// under clouds, a city in the rain.
//
// The layout lives in cover units, so the picture is the same at every size; the cell size is a
// whole number of pixels (k = round(N / G)) and the grid is cropped by under one cell at the edges.
import { clamp, mix, rng, oklch, fromOklch, mixLab, BAYER4, canvasOf } from '../kit.js';

const toward = (H, T, a) => { const d = ((T - H + 540) % 360) - 180; return (H + clamp(d, -a, a) + 360) % 360; };
/** A colour at lightness L with its hue turned towards blue (sh < 0) or amber (sh > 0). */
const tone = (c, L, sh = 0, cm = 1) => { const [, C, H] = oklch(c); return fromOklch(L, Math.max(C, 0.03) * cm, sh < 0 ? toward(H, 262, -sh) : toward(H, 72, sh)); };
const Lof = (c) => oklch(c)[0];
const hash2 = (a, b, s) => { let t = (Math.imul(a, 374761393) + Math.imul(b, 668265263) + Math.imul(s, 1103515245)) | 0; t = Math.imul(t ^ (t >>> 13), 1274126177); return ((t ^ (t >>> 16)) >>> 0) / 4294967296; };

/** The palette's five tones as a hue shifted ramp with a clear dark and a clear light. */
function rampOf(pal, light) {
  const T = light ? [0.3, 0.46, 0.62, 0.8, 0.95] : [0.15, 0.25, 0.39, 0.6, 0.88];
  const sh = [-26, -15, -4, 10, 20];
  return pal.c.map((c, i) => tone(c, mix(Lof(c), T[i], 0.75), sh[i], i === 4 ? 0.75 : 1));
}

function gridOf(N, Gn) {
  const k = Math.max(1, Math.round(N / Gn)), G = Math.ceil(N / k), o = Math.floor((G * k - N) / 2);
  return {
    N, k, G, o, cs: k / N, buf: new Uint8Array(G * G),
    U: (i) => ((i + 0.5) * k - o) / N, // a cell's centre in cover units
    C: (u) => Math.floor((u * N + o) / k), // the cell holding a point
  };
}
const inG = (g, i, j) => i >= 0 && j >= 0 && i < g.G && j < g.G;
const put = (g, i, j, c) => { if (inG(g, i, j)) g.buf[j * g.G + i] = c; };
const at = (g, i, j) => g.buf[clamp(j, 0, g.G - 1) * g.G + clamp(i, 0, g.G - 1)];
const bay = (i, j) => BAYER4[(i & 3) + ((j & 3) << 2)];

/** Sky bands, top down: [[v, colour], ...]. Each edge steps up and down a cell in long runs, so
 *  the bands read as hand placed, never as a ruled line or a row of dots. */
function sky(g, stops) {
  const { G, U, C } = g;
  for (let i = 0; i < G; i++) {
    const u = U(i), edge = stops.map(([v], b) => (b === 0 ? -1 : C(v) + Math.round(1.15 * Math.sin(u * (7 + 3 * b) + v * 23 + b * 2.1))));
    for (let j = 0; j < G; j++) {
      let b = 0;
      while (b + 1 < stops.length && j >= edge[b + 1]) b++;
      g.buf[j * G + i] = stops[b][1];
    }
  }
}

/** Calls fn for every cell whose centre lies in the disc, with the centre's offset in radii. */
function disc(g, cx, cy, r, fn) {
  const { C, U } = g;
  for (let j = C(cy - r) - 1; j <= C(cy + r) + 1; j++) for (let i = C(cx - r) - 1; i <= C(cx + r) + 1; i++) {
    if (!inG(g, i, j)) continue;
    const nx = (U(i) - cx) / r, ny = (U(j) - cy) / r;
    if (nx * nx + ny * ny < 1) fn(i, j, nx, ny);
  }
}

/** A filled layer under a ridge top(u): paint(i, j, u, v, depth in cells below the ridge). */
function layer(g, top, paint) {
  const { G, U, C } = g;
  for (let i = 0; i < G; i++) {
    const u = U(i), t = C(top(u));
    for (let j = Math.max(0, t); j < G; j++) paint(i, j, u, U(j), j - t);
  }
}

/** Fixed count stars in cover units (the same at every size): small ones and a few crosses. */
function stars(g, R, n, vmax, dim, bright, keep) {
  const list = [];
  for (let s = 0; s < n; s++) list.push([R(), R() * vmax, R()]);
  for (const [u, v, b] of list) {
    const i = g.C(u), j = g.C(v);
    if (!inG(g, i, j) || !keep(at(g, i, j))) continue;
    if (b > 0.94 && g.G >= 40) { put(g, i, j, bright); for (const [a, c] of [[1, 0], [-1, 0], [0, 1], [0, -1]]) if (keep(at(g, i + a, j + c))) put(g, i + a, j + c, dim); }
    else put(g, i, j, b > 0.7 ? bright : dim);
  }
}

// ------------------------------------------------------------------------------------- scenes

function city(g, S, r, R, rain) {
  const { pal, comp } = S, ls = comp.flip ? 1 : -1;
  const ink = tone(pal.c[0], Math.max(0.07, Lof(r[0]) - 0.06), -30);
  const lit = tone(pal.acc, clamp(Math.max(Lof(pal.acc), 0.76), 0, 0.86), 14);
  const col = rain
    ? [r[1], mixLab(r[1], r[2], 0.5), mixLab(r[2], pal.acc, 0.3), mixLab(r[0], r[1], 0.55), ink, lit, tone(r[2], Lof(r[1]) + 0.1, -10, 0.6), tone(pal.acc2, 0.68, 0)]
    : [r[0], r[1], mixLab(r[2], pal.acc2, 0.4), mixLab(r[1], r[2], 0.45), ink, lit, tone(r[4], 0.9, 20, 0.5), tone(r[3], 0.46, 0, 0.35)];
  const [SKY0, SKY1, GLOW, FAR, NEAR, LIT, X6, X7] = [0, 1, 2, 3, 4, 5, 6, 7];
  const hz = clamp(S.comp.horizon, 0.5, 0.62);
  sky(g, [[0, SKY0], [rain ? 0.3 : 0.36, SKY1], [hz - 0.04, GLOW]]);
  let moon = null;
  if (!rain) {
    stars(g, R, 38, hz - 0.14, X7, X6, (c) => c === SKY0 || c === SKY1);
    moon = { x: 0.5 + ls * (0.2 + 0.1 * R()), y: 0.17 + 0.07 * R(), r: 0.055 + 0.025 * R() };
    // a glow: one or two flat steps of the next sky tone around the moon
    const glowR = R() < 0.3 ? 0 : 1.45 + 0.6 * R();
    if (glowR) {
      const step = (c) => (c === SKY0 ? SKY1 : c === SKY1 ? GLOW : c);
      disc(g, moon.x, moon.y, moon.r * glowR, (i, j) => put(g, i, j, step(at(g, i, j))));
    }
    const cr = [[R() - 0.5, R() - 0.5, 0.22 + 0.1 * R()], [R() - 0.5, R() - 0.5, 0.15 + 0.08 * R()], [R() - 0.5, R() - 0.5, 0.12]];
    disc(g, moon.x, moon.y, moon.r, (i, j, nx, ny) => {
      let c = X6;
      for (const [a, b, s] of cr) if (Math.hypot(nx - a * 1.1, ny - b * 1.1) < s) c = X7;
      if (nx * -ls + ny * 0.3 > 0.78) c = X7; // the side away from the light
      put(g, i, j, c);
    });
  }
  // far buildings: plain blocks
  const far = [];
  for (let x = -0.04; x < 1.04;) { const w = 0.04 + 0.07 * R(); far.push([x, x + w, hz - 0.1 + 0.16 * R()]); x += w; }
  // near buildings: taller, with windows, a lit rim facing the light
  const near = [];
  for (let x = -0.03; x < 1.03;) {
    const w = 0.08 + 0.1 * R(), gap = R() < 0.3 ? 0.02 + 0.03 * R() : 0;
    near.push({ x0: x, x1: x + w, top: hz + 0.02 + 0.22 * R() * R() - (R() < 0.25 ? 0.12 : 0), p: 0.18 + 0.25 * R(), kind: Math.floor(R() * 3), ant: R() < 0.3, sign: rain && R() < 0.35, sr: R() });
    x += w + gap;
  }
  const colOf = (list, u) => { for (let b = 0; b < list.length; b++) { const B = list[b]; const x0 = B[0] ?? B.x0, x1 = B[1] ?? B.x1; if (u >= x0 && u < x1) return b; } return -1; };
  layer(g, (u) => { const b = colOf(far, u); return b < 0 ? 2 : far[b][2]; }, (i, j) => put(g, i, j, FAR));
  near.forEach((B, b) => {
    const i0 = g.C(B.x0), i1 = g.C(B.x1) - 1, t = g.C(B.top), wc = i1 - i0 + 1;
    for (let i = Math.max(0, i0); i <= Math.min(g.G - 1, i1); i++) {
      const lc = i - i0;
      for (let j = Math.max(0, t); j < g.G; j++) {
        const lr = j - t;
        let c = NEAR;
        if (lr === 0 || lc === (ls > 0 ? wc - 1 : 0)) c = FAR; // rim light
        else if (lc >= 1 && lc < wc - 1 && lr >= 2) {
          const win = B.kind === 0 ? lc % 2 === 1 && lr % 2 === 0 : B.kind === 1 ? lc % 3 !== 0 && lr % 3 === 0 : lc % 2 === 1 && lr % 3 !== 0;
          if (win) {
            const floor = B.kind === 1 ? lr / 3 : lr >> 1, bright = hash2(b, floor | 0, 7) < 0.22 ? 0.75 : B.p;
            if (hash2(b * 97 + lc, floor | 0, 3) < bright) c = LIT;
          }
        }
        put(g, i, j, c);
      }
    }
    if (B.ant && wc >= 3) { const ic = i0 + (wc >> 1); for (let a = 1; a <= 3; a++) put(g, ic, t - a, NEAR); put(g, ic, t - 4, LIT); }
    if (B.sign && wc >= 4) { const ic = ls > 0 ? i0 + 1 : i1 - 1, j0 = t + 2 + Math.floor(B.sr * 4); for (let a = 0; a < 5; a++) put(g, ic, j0 + a, X7); }
  });
  if (!rain && R() < 0.45) {
    // a harbour: the lit cells mirrored on every other row, and the moon's path on the water
    const js = g.C(0.8 + 0.06 * R());
    for (let j = js; j < g.G; j++) for (let i = 0; i < g.G; i++) {
      const d = j - js, src = at(g, i, js - 1 - d), mw = moon.r * (0.5 + 0.12 * d * g.cs / 0.02) + 0.01 * hash2(j, 5, 9);
      let c = d === 0 ? FAR : (src === LIT) && d % 2 === 1 ? LIT : SKY0;
      if (d > 0 && d % 2 === 0 && Math.abs(g.U(i) - moon.x) < mw) c = d < 6 ? X6 : X7;
      put(g, i, j, c);
    }
  }
  if (rain) {
    // a wet street: the lit cells above, mirrored and broken into every other row
    const js = g.C(0.88);
    for (let j = js; j < g.G; j++) for (let i = 0; i < g.G; i++) {
      const d = j - js, src = at(g, i, js - 1 - d);
      put(g, i, j, d === 0 ? FAR : (src === LIT || src === X7) && d % 2 === 1 ? src : NEAR);
    }
    // the rain: short leaning streaks, all one way
    for (let s = 0; s < 70; s++) {
      const i = g.C(R()), j = g.C(R() * 0.86), L = R() < 0.6 ? 2 : 3;
      for (let a = 0; a < L; a++) { const ii = i + (a >= 2 ? -ls : 0), c = at(g, ii, j + a); if (c !== LIT && c !== X7) put(g, ii, j + a, X6); }
    }
  }
  return col;
}

function mountains(g, S, r, R) {
  const { pal, comp } = S, ls = comp.flip ? 1 : -1, light = S.light;
  const hz = clamp(comp.horizon, 0.5, 0.64);
  const sun = light ? tone(pal.acc, 0.93, 22, 0.8) : tone(pal.acc, 0.9, 22, 0.9);
  const col = [
    light ? r[2] : r[1], // 0 sky top
    mixLab(light ? r[3] : r[2], pal.acc2, 0.5), // 1 sky middle
    tone(mixLab(r[3], pal.acc, 0.6), light ? 0.86 : 0.74, 12), // 2 sky at the horizon
    sun, // 3 sun
    tone(mixLab(r[2], pal.acc2, 0.45), light ? 0.62 : 0.5, 0), // 4 far range
    tone(r[2], light ? 0.5 : 0.38, 6), // 5 lit faces
    tone(r[1], light ? 0.38 : 0.27, -12), // 6 shadow faces (and the near range's lit faces)
    tone(r[0], light ? 0.24 : 0.15, -24), // 7 near shadow
  ];
  sky(g, [[0, 0], [hz * 0.42, 1], [hz * 0.78, 2]]);
  const sx = 0.5 + ls * (0.16 + 0.14 * R()), sr = 0.08 + 0.04 * R();
  disc(g, sx, hz - 0.1 - 0.06 * R(), sr, (i, j) => put(g, i, j, 3));
  // three ranges of straight sided peaks: far flat, then two shaded ones
  const range = (base, h, n) => {
    const P = [];
    for (let p = 0; p < n; p++) P.push({ x: (p + 0.2 + 0.6 * R()) / n * 1.2 - 0.1, y: base - h * (0.5 + 0.5 * R()), sl: 0.55 + 0.6 * R(), sr: 0.55 + 0.6 * R(), lean: -ls * (0.35 + 0.45 * R()) });
    const top = (u) => { let m = 2, o = 0; P.forEach((q, k) => { const y = q.y + Math.abs(u - q.x) * (u < q.x ? q.sl : q.sr); if (y < m) { m = y; o = k; } }); return [Math.min(m, base + 0.04), o]; };
    return { P, top };
  };
  const A = range(hz, 0.2, 3), B = range(hz + 0.1, 0.18, 3 + Math.floor(R() * 2)), Cn = range(hz + 0.24, 0.16, 2 + Math.floor(R() * 2));
  layer(g, (u) => A.top(u)[0], (i, j) => put(g, i, j, 4));
  const shaded = (Rg, lit, dark, rim) => layer(g, (u) => Rg.top(u)[0], (i, j, u, v, d) => {
    const q = Rg.P[Rg.top(u)[1]];
    const sunny = (u - (q.x + (v - q.y) * q.lean)) * ls > 0;
    put(g, i, j, sunny ? (d === 0 && rim != null ? rim : lit) : dark);
  });
  shaded(B, 5, 6, null);
  shaded(Cn, 6, 7, 5);
  return col;
}

function sea(g, S, r, R) {
  const { pal, comp } = S, ls = comp.flip ? 1 : -1, light = S.light;
  const hz = clamp(comp.horizon, 0.46, 0.6);
  const sunC = light ? tone(pal.acc, 0.8, 18) : tone(pal.c[4], 0.92, 22, 0.6);
  const col = [
    light ? r[3] : r[0], // 0 sky top
    light ? mixLab(r[4], pal.acc2, 0.2) : r[1], // 1 sky
    light ? tone(r[4], 0.96, 15) : mixLab(r[2], pal.acc2, 0.35), // 2 horizon
    sunC, // 3 sun or moon
    tone(mixLab(r[2], pal.acc2, 0.3), light ? 0.58 : 0.36, -6), // 4 sea far
    tone(r[1], light ? 0.44 : 0.25, -16), // 5 sea
    tone(r[0], light ? 0.32 : 0.15, -26), // 6 deep
    light ? tone(pal.acc, 0.88, 22, 0.7) : tone(pal.acc, 0.7, 16), // 7 glints
  ];
  sky(g, [[0, 0], [hz * 0.45, 1], [hz * 0.82, 2]]);
  if (!light) stars(g, R, 30, hz * 0.6, 1, 2, (c) => c === 0);
  const sx = 0.5 + ls * (0.08 + 0.16 * R()), sr = 0.07 + 0.05 * R(), sy = hz - sr * (0.2 + 0.9 * R());
  disc(g, sx, sy, sr, (i, j) => put(g, i, j, 3));
  // a long thin cloud across the sky
  if (R() < 0.6) {
    const cy = hz * (0.3 + 0.35 * R()), cx = 0.5 - ls * 0.15 + 0.2 * (R() - 0.5), w = 0.2 + 0.15 * R();
    for (let row = 0; row < 2; row++) { const jj = g.C(cy) + row, a = g.C(cx - w * (1 - row * 0.35)), b = g.C(cx + w * (1 - row * 0.2)); for (let i = a; i <= b; i++) put(g, i, jj, 2); }
  }
  // the sea in three bands, hard edged, darker towards the viewer
  const jh = g.C(hz);
  for (let j = jh; j < g.G; j++) for (let i = 0; i < g.G; i++) { const v = g.U(j); put(g, i, j, v < hz + 0.1 ? 4 : v < hz + 0.26 ? 5 : 6); }
  // the reflection: dashes under the sun on every other row, widening towards the viewer
  for (let j = jh + 1; j < g.G; j += 2) {
    const t = (g.U(j) - hz) / (1 - hz), hw = sr * (0.55 + 0.6 * t) * (0.7 + 0.5 * hash2(j, 1, 11)) + 0.006;
    const a = g.C(sx - hw + 0.02 * (hash2(j, 2, 11) - 0.5)), b = g.C(sx + hw);
    for (let i = a; i <= b; i++) put(g, i, j, t < 0.3 ? 3 : 7);
  }
  // a few small wave crests catching the light
  for (let s = 0; s < 14; s++) {
    const v = hz + 0.04 + (1 - hz - 0.06) * R(), u = R(), L = 1 + Math.floor(R() * 3), j = g.C(v);
    if (Math.abs(u - sx) < sr * 1.8) continue;
    for (let a = 0; a < L; a++) put(g, g.C(u) + a, j, at(g, g.C(u), j) === 6 ? 5 : 4 === at(g, g.C(u), j) ? 2 : 4);
  }
  return col;
}

function planet(g, S, r, R) {
  const { pal, comp } = S, ls = comp.flip ? 1 : -1;
  const pc = mixLab(pal.acc2, pal.c[3], 0.3);
  const col = [
    r[0], // 0 space
    tone(mixLab(r[0], pal.acc2, 0.4), Lof(r[0]) + 0.05, -10), // 1 a faint band of the galaxy
    tone(pc, 0.2, -24), // 2 night side
    tone(pc, 0.36, -10), // 3 planet shade
    tone(pc, 0.55, 2), // 4 planet
    tone(mixLab(pc, pal.acc, 0.35), 0.74, 14), // 5 planet lit
    tone(pal.c[4], 0.93, 20, 0.45), // 6 highlight and bright stars
    tone(r[3], 0.46, 0, 0.3), // 7 dim stars
  ];
  // a faint diagonal band of the galaxy, its edges stepped
  const tilt = 0.4 + 0.5 * R(), off = 0.3 + 0.4 * R();
  for (let j = 0; j < g.G; j++) for (let i = 0; i < g.G; i++) {
    const d = Math.abs((g.U(i) - 0.5) * tilt * ls + (g.U(j) - off)), w = 0.07 + 0.025 * Math.sin(g.U(i) * 5 + off * 9);
    g.buf[j * g.G + i] = d < w ? 1 : 0;
  }
  stars(g, R, 55, 1, 7, 6, (c) => c <= 1);
  const L = [ls * 0.62, -0.55, 0.56], ax = 0.25 + 0.3 * R(), ca = Math.cos(ax), sa = Math.sin(ax);
  const horizon = R() < 0.4;
  // the planet: big and cropped by the frame, lit from the side the sky is on; or, seen from its
  // moon, a planet over a curved horizon
  const pr = horizon ? 0.17 + 0.07 * R() : 0.5 + 0.25 * R();
  const px = horizon ? 0.5 - ls * (0.12 + 0.12 * R()) : 0.5 - ls * (0.32 + 0.12 * R());
  const py = horizon ? 0.3 + 0.08 * R() : 0.72 + 0.2 * R();
  const ring = R() < (horizon ? 0.6 : 0.5), rr = 1.28 + 0.12 * R(), rk = 0.24 + 0.1 * R();
  const bands = [R() * 0.5 - 0.6, R() * 0.4 - 0.1, R() * 0.4 + 0.35];
  const inRing = (dx, dy, w) => { const x = dx * ca + dy * sa, y = (-dx * sa + dy * ca) / rk, rad = Math.hypot(x, y); return rad >= rr && rad <= rr + w ? [x, y, rad] : null; };
  disc(g, px, py, pr, (i, j, nx, ny) => {
    const nz = Math.sqrt(Math.max(0, 1 - nx * nx - ny * ny)), ndl = nx * L[0] + ny * L[1] + nz * L[2];
    let t = ndl < -0.05 ? 0 : ndl < 0.32 ? 1 : ndl < 0.72 ? 2 : ndl < 0.965 ? 3 : 4;
    const lat = -nx * sa + ny * ca;
    if (t > 0 && t < 4 && bands.some((b) => Math.abs(lat - b) < 0.06)) t -= 1; // latitude bands, one tone down
    if (ring && t > 0 && inRing(nx + L[0] * 0.45, ny + L[1] * 0.45, 0.3)) t = Math.max(1, t - 2); // the ring's shadow
    put(g, i, j, [2, 3, 4, 5, 6][t]);
  });
  if (ring) {
    // a flat ring around the planet, in front below the equator, hidden behind it above
    const { G, U } = g;
    for (let j = 0; j < G; j++) for (let i = 0; i < G; i++) {
      const dx = (U(i) - px) / pr, dy = (U(j) - py) / pr, q = inRing(dx, dy, 0.3);
      if (!q || (dx * dx + dy * dy < 1 && q[1] < 0)) continue;
      put(g, i, j, q[2] > rr + 0.18 ? 3 : q[0] * ls > 0 ? 5 : 4);
    }
  }
  if (horizon) {
    // the near moon's surface: a wide curve, a lit rim along its edge, darker steps below
    const hr = 1.8 + 0.6 * R(), hx = 0.5 + ls * 0.15, hy = 0.66 + 0.1 * R() + hr;
    const craters = [];
    for (let c = 0; c < 4; c++) craters.push([R(), 0.8 + 0.18 * R(), 0.02 + 0.025 * R()]);
    layer(g, (u) => hy - Math.sqrt(Math.max(0, hr * hr - (u - hx) ** 2)), (i, j, u, v, d) => {
      let c = d === 0 ? 5 : d < 3 ? 4 : d < 7 ? 3 : 2;
      for (const [cx, cy, cr] of craters) if (Math.hypot((u - cx) * 0.6, v - cy) < cr) c = (u - cx) * ls > 0 ? Math.min(c + 1, 5) : Math.max(c - 1, 2);
      put(g, i, j, c);
    });
    return col;
  }
  // a small moon on the open side
  const mx = 0.5 + ls * (0.2 + 0.15 * R()), my = 0.2 + 0.2 * R(), mr = 0.035 + 0.02 * R();
  disc(g, mx, my, mr, (i, j, nx, ny) => put(g, i, j, nx * L[0] + ny * L[1] > 0.1 ? 6 : nx * L[0] + ny * L[1] > -0.45 ? 4 : 3));
  return col;
}

function hills(g, S, r, R) {
  const { pal, comp } = S, ls = comp.flip ? 1 : -1, light = S.light;
  const hz = clamp(comp.horizon, 0.48, 0.62);
  const col = [
    light ? r[3] : r[1], // 0 sky
    light ? tone(r[4], 0.94, 10) : mixLab(r[2], pal.acc2, 0.3), // 1 sky low
    light ? tone(pal.paper, 0.985, 18, 0.5) : tone(r[3], 0.72, 10), // 2 cloud, sun, rims
    light ? tone(mixLab(r[3], r[4], 0.5), 0.86, -8) : tone(r[2], 0.5, -6), // 3 cloud shade
    tone(mixLab(r[3], pal.acc2, 0.4), light ? 0.68 : 0.42, 4), // 4 far hill
    tone(mixLab(r[2], pal.acc2, 0.35), light ? 0.54 : 0.32, -4), // 5 hill
    tone(mixLab(r[1], pal.acc2, 0.25), light ? 0.4 : 0.22, -14), // 6 near hill
    tone(r[0], light ? 0.28 : 0.13, -24), // 7 near shade
  ];
  sky(g, [[0, 0], [hz * 0.7, 1]]);
  if (!light) stars(g, R, 26, hz * 0.6, 3, 2, (c) => c === 0);
  disc(g, 0.5 + ls * (0.26 + 0.1 * R()), 0.14 + 0.08 * R(), 0.05 + 0.02 * R(), (i, j) => put(g, i, j, 2));
  // clouds: a flat bottom with round tops, shaded underneath and on the side away from the light
  const nc = 2 + Math.floor(R() * 2);
  for (let c = 0; c < nc; c++) {
    const cx = (c + 0.25 + 0.5 * R()) / nc, cy = 0.16 + hz * 0.32 * R(), w = 0.08 + 0.07 * R();
    const puffs = [[-w * 0.6, 0.045], [0, 0.07], [w * 0.55, 0.05], [w * (R() - 0.5), 0.04]];
    const bj = g.C(cy);
    for (const [ox, pr] of puffs) disc(g, cx + ox, cy - pr * 0.25, pr, (i, j, nx, ny) => {
      if (j > bj) return;
      put(g, i, j, j === bj || nx * -ls > 0.55 ? 3 : 2);
    });
  }
  // three rolling layers, lit along the top edge where they face the light
  const H = [[hz, 0.05, 4], [hz + 0.12, 0.07, 5], [hz + 0.27, 0.09, 6]].map(([b, a, c]) => ({ b, a, c, f: 4 + 5 * R(), p: R() * 6.3, f2: 9 + 6 * R(), p2: R() * 6.3 }));
  H.forEach((h, n) => {
    const y = (u) => h.b - h.a * (0.6 * Math.sin(u * h.f + h.p) + 0.4 * Math.sin(u * h.f2 + h.p2));
    layer(g, y, (i, j, u, v, d) => {
      const slope = (y(u + 0.01) - y(u - 0.01)) * ls; // < 0: rising towards the light
      let c = h.c;
      if (d === 0 && slope > 0.002) c = n === 0 ? 2 : h.c - 1;
      put(g, i, j, c);
    });
  });
  return col;
}

const SCENES = { skyline: (g, S, r, R) => city(g, S, r, R, false), rain: (g, S, r, R) => city(g, S, r, R, true), mountains, sea, planet, hills };

function pick(S, R) {
  const V = S.V;
  const sc = S.light
    ? { hills: 0.6 + V.calm + 0.8 * V.happy + 0.6 * V.organic, sea: 0.5 + 0.8 * V.calm + V.dreamy + 0.4 * V.sad, mountains: 0.5 + V.warm + 0.4 * V.lux + 0.3 * V.dreamy }
    : { skyline: 0.5 + V.urban + 0.4 * V.retro + 0.3 * V.dark, rain: 0.4 + V.sad + 0.6 * V.urban + 0.5 * V.dark, planet: 0.5 + V.digital + 0.6 * V.dreamy + 0.3 * V.E, sea: 0.4 + 0.6 * V.calm + 0.6 * V.dreamy, mountains: 0.4 + 0.7 * V.warm + 0.3 * V.aggr, hills: 0.3 + 0.5 * V.calm + 0.4 * V.organic };
  let tot = 0;
  for (const k in sc) tot += (sc[k] = Math.max(0.05, sc[k]) ** 2);
  let x = R() * tot;
  for (const k in sc) if ((x -= sc[k]) <= 0) return k;
  return Object.keys(sc)[0];
}

function draw(ctx, N, S) {
  const R = rng(S.seed ^ 0x91c5);
  const type = S.pixelscape || pick(S, R);
  const Gn = type === 'skyline' || type === 'rain' ? 46 + Math.floor(R() * 18) : 32 + Math.floor(R() * 25);
  const g = gridOf(N, Gn);
  const col = SCENES[type](g, S, rampOf(S.pal, S.light), R);
  const [c, x] = canvasOf(g.G);
  const img = x.createImageData(g.G, g.G), d = img.data, B = g.buf;
  for (let p = 0; p < B.length; p++) { const q = col[B[p]]; d[p * 4] = q[0]; d[p * 4 + 1] = q[1]; d[p * 4 + 2] = q[2]; d[p * 4 + 3] = 255; }
  x.putImageData(img, 0, 0);
  ctx.save();
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.imageSmoothingEnabled = false;
  ctx.drawImage(c, -g.o, -g.o, g.G * g.k, g.G * g.k);
  ctx.restore();
}

export default {
  name: 'pixelscape', ground: 'any', comps: ['bleed'], optics: false, texture: false,
  avoid: ['dither', 'screen', 'mosaic', 'reeded', 'paper', 'film', 'print', 'lines', 'glitch', 'vhs', 'crt'],
  draw,
};
