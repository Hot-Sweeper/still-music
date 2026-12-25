// moire: op art. Line fields that bend and swell (Bridget Riley's waves), two ring gratings laid
// over each other so moire fringes appear where they beat, crossed line gratings, or a twisting
// tunnel. Black and white (paper and ink) with one colour where the song asks for it. Busy songs
// get more lines and stronger bends; calm ones a few wide, slow ones.
import { clamp, sig, TAU, fbm, mixc } from '../kit.js';
import { put, pass } from './_g5.js';

/** Anti-aliased stripe: 1 inside the first `duty` of each period of u, from u and its per pixel change g. */
function stripe(u, g, duty) {
  const f = u - Math.floor(u);
  const a = f / g, b = (duty - f) / g, c = (1 - f) / g; // distances to the edges, in pixels
  if (f < duty) return clamp(Math.min(a + 0.5, b + 0.5));
  return clamp(Math.max(0.5 - (f - duty) / g, 0.5 - c));
}

function draw(ctx, N, S) {
  const { z, V, pal, light, comp, rnd } = S;
  const modes = ['riley', 'rings', 'lines', 'tunnel'];
  const wts = [0.4 + V.calm * 0.4 + V.dreamy * 0.3, 0.3 + V.digital * 0.4 + V.retro * 0.2, 0.25 + V.chaos * 0.4, 0.2 + V.dark * 0.3 + V.chaos * 0.3];
  let u0 = rnd() * wts.reduce((a, b) => a + b, 0), mode = modes[0];
  for (let i = 0; i < 4; i++) { u0 -= wts[i]; if (u0 <= 0) { mode = modes[i]; break; } }
  const paper = light ? pal.paper : pal.c[0];
  const ink = light ? pal.ink : mixc(pal.c[4], [255, 255, 255], 0.3);
  const acc = light ? pal.acc : pal.acc;
  const useAcc = rnd() < 0.75;
  const dense = clamp(0.35 + 0.3 * V.T + 0.3 * V.chaos + 0.2 * V.digital - 0.3 * V.calm + 0.15 * sig(z[9]));
  const cx = comp.kind === 'bleed' ? 0.5 + 0.2 * Math.tanh(z[0]) : comp.x, cy = comp.kind === 'bleed' ? 0.5 + 0.2 * Math.tanh(z[1]) : comp.y;
  const rot = comp.flip ? Math.PI / 2 : 0;
  const cr = Math.cos(rot + z[2] * 0.15), sr = Math.sin(rot + z[2] * 0.15);
  const ox = z[3] * 3, oy = z[4] * 3;
  // pattern functions: return [u1, duty1, u2, duty2 or null, accent mask 0..1]
  let F;
  if (mode === 'riley') {
    const n = 14 + Math.round(22 * dense), fx = 1 + Math.round(2 * rnd()), amp = (0.25 + 0.6 * sig(z[5])) / n * 3.2;
    F = (x, y) => {
      const X = (x - 0.5) * cr + (y - 0.5) * sr + 0.5, Y = -(x - 0.5) * sr + (y - 0.5) * cr + 0.5;
      const a = amp * (0.3 + 1.4 * Math.sin(Math.PI * X) ** 2) * (0.6 + 0.8 * fbm(X * 1.3 + ox, Y * 1.3 + oy, 2));
      const u = (Y + a * Math.sin(TAU * fx * X + Y * 4 + ox)) * n;
      const duty = 0.18 + 0.64 * (0.5 + 0.5 * Math.sin(Math.PI * (X * 1.4 + 0.2 * Y) + oy));
      const am = clamp((0.12 - Math.abs(X - cx)) / 0.004 + 0.5);
      return [u, duty, 0, null, am];
    };
  } else if (mode === 'rings') {
    const n = 10 + Math.round(18 * dense), d = 0.04 + 0.08 * sig(z[6]), a = z[7];
    const dx = Math.cos(a) * d, dy = Math.sin(a) * d;
    F = (x, y) => {
      const r1 = Math.hypot(x - cx - dx, y - cy - dy), r2 = Math.hypot(x - cx + dx, y - cy + dy);
      return [r1 * n * 2, 0.5, r2 * n * 2, 0.5, clamp((0.2 - Math.hypot(x - cx, y - cy)) / 0.003 + 0.5)];
    };
  } else if (mode === 'lines') {
    const n = 22 + Math.round(26 * dense), da = 0.05 + 0.12 * sig(z[8]), bend = 0.02 + 0.06 * V.chaos;
    const c2 = Math.cos(da), s2 = Math.sin(da);
    F = (x, y) => {
      const X = (x - 0.5) * cr + (y - 0.5) * sr, Y = -(x - 0.5) * sr + (y - 0.5) * cr;
      const Y2 = -X * s2 + Y * c2 + bend * Math.sin(X * 7 + ox);
      return [Y * n, 0.5, Y2 * n, 0.5, clamp((0.22 - Math.hypot(x - cx, y - cy)) / 0.003 + 0.5)];
    };
  } else {
    const n = 6 + Math.round(8 * dense), twist = (0.6 + 1.6 * sig(z[9])) * (comp.flip ? -1 : 1), k = 8 + 2 * Math.round(4 * rnd());
    const m = Math.max(1, Math.round(Math.abs(twist) * n)) * Math.sign(twist);
    F = (x, y) => {
      const dx = x - cx, dy = y - cy, r = Math.hypot(dx, dy) + 1e-4, a = Math.atan2(dy, dx);
      const u = Math.log(r) * n * 0.9 + m * a / TAU; // m whole: no seam where the angle wraps
      const v = (a / TAU) * k + Math.log(r) * twist * 2;
      return [u, 0.5, v, 0.5, clamp((0.09 - r) / 0.003 + 0.5)];
    };
  }
  // stripes repeat every whole unit, so a whole jump (where an angle wraps) is no edge
  const wrap = (q) => q - Math.round(q);
  pass(ctx, N, (d, R) => {
    const W = R + 1, U1 = new Float32Array(W * W), U2 = new Float32Array(W * W), A = new Float32Array(W * W), D1 = new Float32Array(W * W);
    let two = false;
    for (let j = 0; j < W; j++) for (let i = 0; i < W; i++) {
      const k = j * W + i, r = F(i / R, j / R);
      U1[k] = r[0]; D1[k] = r[1]; U2[k] = r[2]; A[k] = r[4];
      if (r[3] != null) two = true;
    }
    for (let j = 0; j < R; j++) for (let i = 0; i < R; i++) {
      const k = j * W + i;
      const g1 = Math.hypot(wrap(U1[k + 1] - U1[k]), wrap(U1[k + W] - U1[k])) + 1e-5;
      let cov = stripe(U1[k], g1, D1[k]);
      if (two) {
        const g2 = Math.hypot(wrap(U2[k + 1] - U2[k]), wrap(U2[k + W] - U2[k])) + 1e-5;
        const b = stripe(U2[k], g2, 0.5);
        cov = cov + b - 2 * cov * b; // exclusive or: the moire lives where they beat
      }
      const am = useAcc ? A[k] : 0;
      const on = mixc(ink, acc, am);
      put(d, (j * R + i) * 4, mixc(paper, on, cov));
    }
  }, 1, 160);
}

export default { name: 'moire', ground: 'any', comps: ['centre', 'thirds', 'bleed', 'framed', 'symmetric'], print: true, avoid: ['screen', 'lines', 'mosaic', 'dither'], draw };
