// Still Music cover art: forms. A form is a 2D signed distance shape (negative inside, in cover
// units) that object materials (materials/*.js) light, print or cut. Its height comes from the
// distance: a rounded bevel `thick` wide, then a plateau, so every form is "inflated" evenly and
// any material can find normals. The composition places it: one form centred or on a third, a
// macro crop that bleeds off the edges, scattered or radial copies, a tiled repeat, a diagonal.
//
// makeForm(name, S) -> { d(x, y), part(x, y) (which piece, for materials that colour pieces),
//                        thick, name }
// sampleForm(form, R, relief) -> grid of D (distance), H (height 0..1), M (coverage, anti-aliased),
//                                NX, NY, NZ (unit normals), P (piece index) at R x R.

import { clamp, mix, TAU, perlin, sig } from './kit.js';

export const FORMS = ['blob', 'ring', 'pill', 'arch', 'flower', 'squiggle', 'spiral', 'crescent', 'shard', 'stack', 'geo', 'wave', 'splash', 'links', 'drop', 'planet'];

// ---------------------------------------------------------------- primitives (local units)
const len = Math.hypot;
export const smin = (a, b, k) => { const h = clamp(0.5 + (0.5 * (b - a)) / k); return mix(b, a, h) - k * h * (1 - h); };
const circle = (x, y, r) => len(x, y) - r;
function capsule(x, y, ax, ay, bx, by, r) {
  const px = x - ax, py = y - ay, bax = bx - ax, bay = by - ay;
  const h = clamp((px * bax + py * bay) / (bax * bax + bay * bay));
  return len(px - bax * h, py - bay * h) - r;
}
function box(x, y, w, h, r = 0) {
  const qx = Math.abs(x) - w + r, qy = Math.abs(y) - h + r;
  return len(Math.max(qx, 0), Math.max(qy, 0)) + Math.min(Math.max(qx, qy), 0) - r;
}
/** Regular polygon with n sides, circumradius r (exact enough for art). */
function ngon(x, y, r, n, rot = 0) {
  const a = Math.atan2(y, x) - rot, s = TAU / n;
  const k = Math.cos(Math.PI / n);
  const ang = ((a % s) + s) % s - s / 2;
  return len(x, y) * Math.cos(ang) - r * k;
}

// ---------------------------------------------------------------- shapes, about radius .3 at scale 1
// Each builder gets a seeded rng and the vibe, and returns (x, y) -> [distance, piece].
const SHAPES = {
  blob(R, V) {
    const n = 3 + Math.round(R() * 3 + V.happy * 1.5);
    const c = [[0, 0, 0.2]];
    for (let i = 1; i < n; i++) { const a = i * 2.39996 + R() * 0.8, d = 0.13 + 0.1 * R(); c.push([Math.cos(a) * d, Math.sin(a) * d * 0.9, 0.06 + 0.08 * R()]); }
    const k = 0.07 + 0.05 * R();
    return (x, y) => { let d = circle(x - c[0][0], y - c[0][1], c[0][2]); for (let i = 1; i < n; i++) d = smin(d, circle(x - c[i][0], y - c[i][1], c[i][2]), k); return [d, 0]; };
  },
  ring(R) {
    const r = 0.22 + 0.05 * R(), w = 0.055 + 0.04 * R(), sq = R() < 0.5 ? 1 : 0.6 + 0.25 * R();
    return (x, y) => [(Math.abs(len(x, y / sq) - r) - w) * Math.min(1, sq * 1.1), 0];
  },
  pill(R) {
    const n = R() < 0.5 ? 1 : 3, a = (R() - 0.5) * 1.6, w = n === 1 ? 0.12 : 0.065, L = n === 1 ? 0.2 : 0.22;
    const ca = Math.cos(a), sa = Math.sin(a);
    return (x, y) => {
      let d = Infinity, p = 0;
      for (let i = 0; i < n; i++) {
        const o = (i - (n - 1) / 2) * w * 2.35, ox = -sa * o, oy = ca * o;
        const di = capsule(x, y, ox - ca * L, oy - sa * L, ox + ca * L, oy + sa * L, w);
        if (di < d) { d = di; p = i; }
      }
      return [d, p];
    };
  },
  arch(R) {
    const n = 3 + Math.floor(R() * 3), w = 0.3 / n, gap = w * (0.12 + 0.2 * R());
    return (x, y) => {
      const yy = y - 0.12, r = len(x, yy);
      const i = Math.min(n - 1, Math.floor(r / w));
      const band = Math.abs(r - (i + 0.5) * w) - (w / 2 - gap / 2);
      const d = Math.max(Math.max(band, r - n * w), yy);
      return [d, i];
    };
  },
  flower(R) {
    const k = 3 + Math.floor(R() * 6), m = 0.15 + 0.25 * R(), r0 = 0.24, rot = R() * TAU, pinch = R() < 0.4;
    return (x, y) => {
      const a = Math.atan2(y, x) + rot, rr = len(x, y);
      const c = Math.cos(k * a);
      const r = r0 * (1 + m * (pinch ? Math.sign(c) * Math.pow(Math.abs(c), 0.5) : c));
      return [(rr - r) * 0.65, 0];
    };
  },
  squiggle(R) {
    const pts = [], n = 9, fx = 1 + Math.floor(R() * 2), fy = 2 + Math.floor(R() * 2), ph = R() * TAU, w = 0.045 + 0.03 * R();
    for (let i = 0; i <= n; i++) { const t = i / n; pts.push([0.3 * Math.sin(TAU * fx * t * 0.5 + ph) * 0.9, (t - 0.5) * 0.6 + 0.08 * Math.sin(TAU * fy * t)]); }
    const P = pts.flat(); // flat, so a lookup spreads nothing (it was five times slower than blob)
    return (x, y) => { let d = capsule(x, y, P[0], P[1], P[2], P[3], w); for (let i = 1; i < n; i++) d = smin(d, capsule(x, y, P[2 * i], P[2 * i + 1], P[2 * i + 2], P[2 * i + 3], w), 0.02); return [d, 0]; };
  },
  spiral(R) {
    const turns = 2 + Math.floor(R() * 2), rmax = 0.3, b = rmax / (turns * TAU), w = b * TAU * (0.22 + 0.12 * R()), dir = R() < 0.5 ? 1 : -1;
    return (x, y) => {
      const r = len(x, y), a = (Math.atan2(y, x) * dir + TAU) % TAU;
      // distance to the nearest arm r = b (a + 2 pi k)
      const k = Math.round((r / b - a) / TAU);
      const kk = clamp(k, 0, turns - 1);
      const ra = b * (a + TAU * kk);
      let d = Math.abs(r - ra) - w / 2;
      d = Math.max(d, r - rmax - w);
      return [d, kk];
    };
  },
  crescent(R) {
    const r = 0.28, o = 0.1 + 0.07 * R(), a = R() * TAU;
    return (x, y) => [Math.max(circle(x, y, r), -circle(x - Math.cos(a) * o, y - Math.sin(a) * o, r * 0.88)), 0];
  },
  shard(R) {
    const n = R() < 0.5 ? 3 : R() < 0.5 ? 4 : 6, rot = R() * TAU, star = n === 6 && R() < 0.6;
    return (x, y) => {
      let d = ngon(x, y, 0.3, n, rot);
      if (star) d = Math.min(d, ngon(x, y, 0.3, 3, rot + Math.PI / 3));
      return [d, 0];
    };
  },
  stack(R) {
    const n = 3 + Math.floor(R() * 2), e = [];
    let y0 = 0.25;
    for (let i = 0; i < n; i++) { const w = 0.2 - i * 0.03 + 0.04 * R(), h = 0.06 + 0.02 * R(); e.push([0.03 * (R() - 0.5), y0 - h, w, h]); y0 -= 2 * h + 0.005; }
    return (x, y) => {
      let d = Infinity, p = 0;
      e.forEach(([cx, cy, w, h], i) => { const di = (len((x - cx) / w, (y - cy) / h) - 1) * Math.min(w, h); if (di < d) { d = di; p = i; } });
      return [d, p];
    };
  },
  geo(R) {
    // Bauhaus parts: a disc, a half disc and a square, set on a small grid
    const parts = [
      (x, y) => circle(x + 0.12, y + 0.12, 0.15),
      (x, y) => Math.max(circle(x - 0.12, y + 0.02, 0.18), y - 0.02),
      (x, y) => box(x - 0.1, y - 0.15, 0.12, 0.12, 0.01),
      (x, y) => ngon(x + 0.14, y - 0.14, 0.15, 3, Math.PI / 2),
    ];
    const pick = [0, 1, 2, 3].sort(() => 0).filter(() => R() < 0.8).slice(0, 3);
    if (pick.length < 2) pick.push(0, 2);
    return (x, y) => { let d = Infinity, p = 0; for (const i of pick) { const di = parts[i](x, y); if (di < d) { d = di; p = i; } } return [d, p]; };
  },
  wave(R) {
    const f = 1.5 + R() * 2, A = 0.06 + 0.06 * R(), w = 0.05 + 0.03 * R(), n = R() < 0.5 ? 1 : 3, ph = R() * TAU;
    return (x, y) => {
      let d = Infinity, p = 0;
      for (let i = 0; i < n; i++) {
        const yy = y - (i - (n - 1) / 2) * w * 2.8;
        const di = Math.max((Math.abs(yy - A * Math.sin(x * f * TAU + ph + i * 0.6)) - w) * 0.75, Math.abs(x) - 0.36);
        if (di < d) { d = di; p = i; }
      }
      return [d, p];
    };
  },
  splash(R) {
    const o = R() * 50, amp = 0.18 + 0.15 * R();
    return (x, y) => {
      const a = Math.atan2(y, x), r = len(x, y);
      const n = perlin(Math.cos(a) * 1.6 + o, Math.sin(a) * 1.6 + o) + 0.5 * perlin(Math.cos(a) * 4 + o, Math.sin(a) * 4 - o);
      return [(r - 0.25 * (1 + amp * n * 1.6)) * 0.8, 0];
    };
  },
  links(R) {
    const r = 0.15, w = 0.04 + 0.02 * R(), o = 0.1 + 0.03 * R(), a = R() * Math.PI;
    const ca = Math.cos(a), sa = Math.sin(a);
    return (x, y) => {
      const d1 = Math.abs(len(x - ca * o, y - sa * o) - r) - w, d2 = Math.abs(len(x + ca * o, y + sa * o) - r) - w;
      // where they cross, one ring lies over the other: the first above the axis, the second below
      if (d1 < 0 && d2 < 0) return -sa * x + ca * y > 0 ? [d1, 0] : [d2, 1];
      return d1 < d2 ? [d1, 0] : [d2, 1];
    };
  },
  drop(R) {
    const r = 0.18, h = 0.22 + 0.06 * R();
    return (x, y) => {
      const c = circle(x, y - 0.07, r);
      const t = Math.max(ngon(x, (y - 0.07 + h) * 0.9, 0.12, 3, -Math.PI / 2), -1);
      return [smin(c, t, 0.1), 0];
    };
  },
  planet(R) {
    const r = 0.17, rr = 0.3, sq = 0.22 + 0.15 * R(), a = (R() - 0.5) * 0.8, w = 0.018 + 0.012 * R();
    const ca = Math.cos(a), sa = Math.sin(a);
    return (x, y) => {
      const ball = circle(x, y, r);
      const u = x * ca + y * sa, v = (-x * sa + y * ca) / sq;
      const ring = (Math.abs(len(u, v) - rr) - w / sq) * sq;
      // the ring passes behind the ball on its upper half
      const behind = v < 0 && ball < 0;
      return behind || ball < ring ? [ball, 0] : [ring, 1];
    };
  },
};

/**
 * A form from its name and the cover state: the shape, placed by the composition.
 * comp kinds read here: bleed, tile and field (the only ones objects get), and the older centre,
 * thirds, scattered, radial, diagonal and horizon (kept for the gallery's before sheets).
 */
export function makeForm(name, S) {
  const { comp, rnd, V } = S;
  const build = SHAPES[name] || SHAPES.blob;
  const shape = build(rnd, V);
  const rot = (rnd() - 0.5) * (name === 'arch' || name === 'stack' || name === 'drop' ? 0.3 : 1.2);
  const cr = Math.cos(rot), sr = Math.sin(rot);
  const place = (cx, cy, s, ca = cr, sa = sr) => (x, y) => {
    const dx = (x - cx) / s, dy = (y - cy) / s;
    const [d, p] = shape(dx * ca + dy * sa, -dx * sa + dy * ca);
    return [d * s, p];
  };
  let f;
  const k = comp.kind;
  if (k === 'scattered' || k === 'radial') {
    const n = k === 'radial' ? 5 + Math.floor(rnd() * 4) : 4 + Math.floor(rnd() * 4);
    const inst = [];
    for (let i = 0; i < n; i++) {
      if (k === 'radial') { const a = (i / n) * TAU + rnd() * 0.1; inst.push(place(0.5 + Math.cos(a) * 0.3, 0.5 + Math.sin(a) * 0.3, 0.32, Math.cos(a + Math.PI / 2), Math.sin(a + Math.PI / 2))); }
      else { const a = i * 2.39996 + rnd(), d = 0.08 + 0.32 * Math.sqrt((i + 0.4) / n), s = (i === 0 ? 0.55 : 0.22 + 0.2 * rnd()); const ra = rnd() * TAU; inst.push(place(0.5 + Math.cos(a) * d, 0.5 + Math.sin(a) * d, s, Math.cos(ra), Math.sin(ra))); }
    }
    f = (x, y) => { let best = [Infinity, 0]; inst.forEach((g, i) => { const r = g(x, y); if (r[0] < best[0]) best = [r[0], i]; }); return best; };
  } else if (k === 'tile') {
    // a few big cells, each holding the form cropped by its cell edges, turned a quarter each step
    const n = 2 + Math.floor(rnd() * 2), cell = 1 / n, ts = (cell * 0.5 / extentOf(shape)) * 1.3;
    f = (x, y) => {
      const i = Math.min(n - 1, Math.max(0, Math.floor(x / cell))), j = Math.min(n - 1, Math.max(0, Math.floor(y / cell)));
      const a = ((i + j) % 2) * Math.PI / 2 + rot;
      const g = place((i + 0.5) * cell, (j + 0.5) * cell, ts, Math.cos(a), Math.sin(a)); // big enough that each cell crops it
      const [d, p] = g(x, y);
      return [d, (i + j * n + p) % 4];
    };
  } else if (k === 'field') {
    // The form repeated edge to edge, rows offset like brick, each copy turned its own way and
    // overlapping its neighbours a little: a surface made of the form, never a form on a ground.
    const n = 3 + Math.floor(rnd() * 3), cell = 1 / n, off = rnd() < 0.6 ? 0.5 : 0;
    const s = (cell * 0.5 / extentOf(shape)) * (1.1 + 0.15 * rnd());
    const turn = rnd() < 0.5 ? 0 : 1; // 0: all one way (a pattern), 1: turned per cell (a heap)
    const seedOf = (i, j) => { let t = (i * 374761393 + j * 668265263) ^ 0x5bd1e995; t = Math.imul(t ^ (t >>> 13), 1274126177); return ((t ^ (t >>> 16)) >>> 0) / 4294967296; };
    // copies are visited own cell first, and one is skipped when even its reach cannot beat the
    // best distance so far: inside a copy that is nearly always one or two lookups, not nine
    const reach = s * extentOf(shape) * (turn ? 1.08 : 1) + 1e-4;
    const NB = [[0, 0], [-1, 0], [1, 0], [0, -1], [0, 1], [-1, -1], [1, -1], [-1, 1], [1, 1]];
    f = (x, y) => {
      let best = [Infinity, 0];
      const j0 = Math.floor(y / cell);
      const sx0 = (((j0 % 2) + 2) % 2) * off * cell, i0 = Math.floor((x - sx0) / cell);
      for (const [di, dj] of NB) {
        const j = j0 + dj, sx = (((j % 2) + 2) % 2) * off * cell;
        // the row above or below is shifted: find its own nearest column
        const i = (dj ? Math.floor((x - sx) / cell) : i0) + di;
        const cx = sx + (i + 0.5) * cell, cy = (j + 0.5) * cell;
        if (Math.hypot(x - cx, y - cy) - reach > best[0]) continue;
        const h = seedOf(i, j), a = rot + (turn ? h * TAU : ((i + j) & 1) * Math.PI);
        const g = place(cx, cy, s * (turn ? 0.92 + 0.16 * h : 1), Math.cos(a), Math.sin(a));
        const r = g(x, y);
        if (r[0] < best[0]) best = [r[0], (((i + 2 * j) % 4) + 4) % 4];
      }
      return best;
    };
  } else if (k === 'bleed') {
    // One form far bigger than the frame, cropped on two or three sides, so the frame is the
    // shape. Sized by the shape's own reach, then placed where it covers 35 to 85 % of the frame
    // (of the left half when it is folded into a symmetric cover): never a sliver, never a hole.
    const e = extentOf(shape);
    let s = (comp.s / 1.35) * (0.78 + 0.18 * rnd()) / e;
    const a = rot, ca = Math.cos(a), sa = Math.sin(a);
    const x1 = comp.sym ? 0.5 : 1;
    let best = null, bestErr = Infinity;
    // a round form that fills everything at this size gets smaller until its edge shows
    for (let round = 0; round < 3 && bestErr > 0; round++, s *= 0.8) {
      for (let t = 0; t < 24; t++) {
        const cx = t === 0 ? 0.5 + 0.16 * (comp.flip ? 1 : -1) : comp.sym ? 0.2 + 0.45 * rnd() : 0.15 + 0.7 * rnd(), cy = t === 0 ? 0.6 : 0.15 + 0.7 * rnd();
        const g = place(cx, cy, s, ca, sa);
        let inside = 0, all = 0;
        for (let j = 0; j < 16; j++) for (let i = 0; i < 16; i++) { const x = ((i + 0.5) / 16) * x1, y = (j + 0.5) / 16; all++; if (g(x, y)[0] < 0) inside++; }
        const cov = inside / all, err = cov < 0.35 ? 0.35 - cov : cov > 0.8 ? cov - 0.8 : 0;
        if (err < bestErr) { bestErr = err; best = g; }
        if (err === 0) break;
      }
    }
    f = best;
  } else {
    // the older lone placements (centre, thirds, diagonal, horizon): only the gallery's before sheets
    const s = k === 'thirds' ? 0.75 : k === 'diagonal' ? 1.15 : k === 'horizon' ? 0.85 : 1.2;
    const cx = comp.x, cy = k === 'horizon' ? comp.horizon - 0.3 * s * 0.85 : comp.y;
    const a = k === 'diagonal' ? Math.PI / 4 * (comp.flip ? 1 : -1) : rot;
    f = place(cx, cy, s, Math.cos(a), Math.sin(a));
  }
  return { name, d: (x, y) => f(x, y)[0], dp: f, thick: 0.05 + 0.05 * sig(S.z[20]) };
}

/** How far a unit shape reaches from its origin (the largest radius it covers), sampled. */
function extentOf(shape) {
  let r = 0.05;
  for (let j = 0; j < 40; j++) for (let i = 0; i < 40; i++) {
    const x = (i + 0.5) / 20 - 1, y = (j + 0.5) / 20 - 1;
    if (shape(x, y)[0] < 0) r = Math.max(r, Math.hypot(x, y));
  }
  return r;
}

/** Separable box blur of an R x R field, radius r, in place. */
function boxBlur(F, R, r) {
  const tmp = new Float32Array(R), w = 2 * r + 1;
  for (let pass = 0; pass < 2; pass++) {
    for (let a = 0; a < R; a++) {
      const at = (b) => (pass ? b * R + a : a * R + b);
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

/** The form on an R x R grid with heights, coverage and normals. relief: how high the bevel stands. */
export function sampleForm(form, R, relief = 1) {
  const n = R * R, D = new Float32Array(n), H = new Float32Array(n), M = new Float32Array(n), P = new Uint8Array(n);
  const NX = new Float32Array(n), NY = new Float32Array(n), NZ = new Float32Array(n), DOME = new Float32Array(n);
  const px = 1 / R, th = form.thick;
  for (let j = 0; j < R; j++) for (let i = 0; i < R; i++) {
    const k = j * R + i;
    const [d, p] = form.dp((i + 0.5) * px, (j + 0.5) * px);
    D[k] = d; P[k] = p;
    M[k] = clamp(0.5 - d / px);
    // a rounded bevel at the edge (the low dome over the inside is added below, smoothed)
    const t = clamp(-d / th), t2 = clamp(-d / (th * 3.5));
    H[k] = 0.6 * Math.sqrt(1 - (1 - t) * (1 - t));
    DOME[k] = 0.4 * Math.sqrt(1 - (1 - t2) * (1 - t2));
  }
  // The dome follows the distance, which creases along the middle of every shape (a ridge down a
  // pill, a pyramid on a polygon): blurred twice, it swells smoothly instead.
  const r = Math.max(1, Math.round(th * R * 0.8));
  boxBlur(DOME, R, r); boxBlur(DOME, R, r);
  for (let k = 0; k < n; k++) H[k] += DOME[k] * (H[k] / 0.6); // fades to nothing at the edge
  const hs = relief * th * R; // height in pixels per unit H
  for (let j = 0; j < R; j++) for (let i = 0; i < R; i++) {
    const k = j * R + i;
    const l = H[j * R + Math.max(0, i - 1)], r = H[j * R + Math.min(R - 1, i + 1)];
    const u = H[Math.max(0, j - 1) * R + i], dn = H[Math.min(R - 1, j + 1) * R + i];
    let nx = -(r - l) * 0.5 * hs, ny = -(dn - u) * 0.5 * hs, nz = 1;
    const m = Math.hypot(nx, ny, nz);
    NX[k] = nx / m; NY[k] = ny / m; NZ[k] = nz / m;
  }
  return { R, D, H, M, P, NX, NY, NZ };
}
