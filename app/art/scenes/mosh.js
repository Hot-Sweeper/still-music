// mosh: a clean datamosh. One crisp full frame poster (flat bands stepping through the palette's
// values, a large disc carrying the ramp reversed) broken in a few deliberate places only: horizontal slices pushed sideways
// with a clean red/blue split, one band of rows dragged down like a stalled stream, and a short
// run of macroblocks flattened to their colour. Everything else is left untouched. Every break is
// placed in cover units, so a thumbnail breaks the same way as the full cover.
import { clamp, sig, TAU, rgba, mixLab, canvasOf, unit } from '../kit.js';

function base(N, S, cx, cy, r) {
  const { z, pal, light, rnd } = S;
  const [c, x] = canvasOf(N, true);
  unit(x, N);
  // a full frame poster: flat horizontal bands stepping through the palette's values (light from
  // the top), and a large disc cut through them that carries the same ramp the other way round
  const stops = light ? [pal.paper, pal.c[3], pal.acc, pal.c[2], pal.ink] : [pal.c[0], pal.c[1], pal.c[2], pal.acc, pal.c[4]];
  const ramp = (t) => { const f = clamp(t) * (stops.length - 1), i = Math.min(stops.length - 2, Math.floor(f)); return mixLab(stops[i], stops[i + 1], f - i); };
  const n = 6 + Math.round(3 * rnd());
  const e = 1.5 / N;
  for (let i = 0; i < n; i++) {
    x.fillStyle = rgba(ramp(light ? i / (n - 1) * 0.8 : 0.15 + (i / (n - 1)) * 0.85));
    x.fillRect(0, i / n - e, 1, 1 / n + 2 * e);
  }
  x.save();
  x.beginPath(); x.arc(cx, cy, r, 0, TAU); x.clip();
  const m = n + 2 + Math.round(2 * Math.abs(z[4]));
  for (let i = 0; i < m; i++) {
    const t = i / (m - 1);
    x.fillStyle = rgba(ramp(light ? 0.95 - t * 0.75 : 1 - t * 0.8));
    x.fillRect(cx - r - e, cy - r + (2 * r * i) / m - e, 2 * r + 2 * e, (2 * r) / m + 2 * e);
  }
  x.restore();
  return x.getImageData(0, 0, N, N).data;
}

function draw(ctx, N, S) {
  const { z, V, comp, rnd } = S;
  const bleed = comp.kind === 'bleed';
  const cx = bleed ? 0.5 + 0.08 * Math.tanh(z[3]) : comp.x, cy = bleed ? 0.66 : comp.y;
  const r = bleed ? 0.46 : comp.kind === 'thirds' ? 0.27 : 0.33;
  const src = base(N, S, cx, cy, r);
  const broken = clamp(0.3 + 0.35 * V.chaos + 0.2 * V.Pn + 0.15 * V.aggr + 0.1 * sig(z[2]) - 0.2 * V.calm, 0.2, 0.9);
  // slices: a few, across the object, each pushed sideways with a clean channel split
  const slices = [];
  const ns = 2 + Math.round(3 * broken);
  for (let i = 0; i < ns; i++) {
    const y = cy - r * 1.1 + rnd() * r * 2.2, h = r * (0.04 + 0.3 * rnd() * rnd());
    const dx = (rnd() < 0.5 ? -1 : 1) * r * (0.12 + 0.7 * rnd() * broken);
    slices.push([y, h, dx, 0.003 + 0.009 * rnd()]);
  }
  // one band of rows dragged down from a single row of the object (a stalled stream)
  let drag = null;
  if (rnd() < 0.4 + 0.5 * broken) {
    const w = r * (0.08 + 0.25 * rnd()), x0 = cx - r * 0.8 + rnd() * (1.6 * r - w);
    const row = cy - r * 0.3 + rnd() * r * 0.8;
    drag = [x0, x0 + w, row, row + r * (0.25 + 0.7 * rnd() * broken)];
  }
  // a short run of macroblocks flattened to their average colour, on the object's edge
  const G = 24, blocks = new Map();
  if (rnd() < 0.35 + 0.5 * broken) {
    const a = rnd() * TAU, bx = Math.floor((cx + Math.cos(a) * r) * G), by = Math.floor((cy + Math.sin(a) * r) * G);
    const n = 2 + Math.floor(rnd() * 4 * broken + 1);
    for (let i = 0; i < n; i++) blocks.set((by + (i % 2) * (rnd() < 0.4 ? 1 : 0)) * G + bx + i, true);
  }
  const at = (x, y, ch) => {
    const px = clamp(Math.floor(x * N), 0, N - 1), py = clamp(Math.floor(y * N), 0, N - 1);
    return src[(py * N + px) * 4 + ch];
  };
  const flat = new Map();
  for (const k of blocks.keys()) {
    const bi = k % G, bj = Math.floor(k / G), c = [0, 0, 0];
    for (let ch = 0; ch < 3; ch++) {
      let s = 0;
      for (const [u, v] of [[0.25, 0.25], [0.75, 0.25], [0.25, 0.75], [0.75, 0.75]]) s += at((bi + u) / G, (bj + v) / G, ch);
      c[ch] = s / 4;
    }
    flat.set(k, c);
  }
  const img = ctx.getImageData(0, 0, N, N), d = img.data;
  for (let py = 0; py < N; py++) {
    const y = (py + 0.5) / N;
    let shift = 0, split = 0;
    for (const [sy, sh, dx, s] of slices) if (y >= sy && y < sy + sh) { shift += dx; split += s; }
    for (let px = 0; px < N; px++) {
      const o = (py * N + px) * 4;
      let x = (px + 0.5) / N;
      const k = Math.floor(y * G) * G + Math.floor(x * G);
      if (flat.has(k)) { const c = flat.get(k); d[o] = c[0]; d[o + 1] = c[1]; d[o + 2] = c[2]; d[o + 3] = 255; continue; }
      let sy = y;
      if (drag && x >= drag[0] && x < drag[1] && y > drag[2] && y < drag[3]) sy = drag[2];
      x = x - shift;
      d[o] = at(x - split, sy, 0);
      d[o + 1] = at(x, sy, 1);
      d[o + 2] = at(x + split, sy, 2);
      d[o + 3] = 255;
    }
  }
  ctx.putImageData(img, 0, 0);
}

export default { name: 'mosh', optics: false, ground: 'any', comps: ['centre', 'bleed', 'thirds', 'framed'], avoid: ['glitch', 'mosaic', 'reeded', 'vhs', 'crt', 'screen'], draw };
