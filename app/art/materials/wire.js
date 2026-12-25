// wire: the "unknown pleasures" look. Many horizontal lines, each lifted by the form's height
// where it crosses it (with a jagged noise that grows inside the form), drawn from the back to
// the front; the ground fills under every line, so nearer lines hide the ones behind. Thin
// bright lines on a dark ground, or ink on paper; the most lifted lines lean to the accent.
import { clamp, fbm, perlin, mixc, rgba, canvasOf, bloom } from '../kit.js';
import { grounds } from '../objects.js';
import { groundIsLight } from './_g3.js';

function render(ctx, N, S, form) {
  const { pal, rnd, z, V, comp } = S;
  const light = groundIsLight(ctx, N); // the ground decides the ink (a dark sky stays dark)
  const L = 42 + Math.floor(rnd() * 22);
  const band = !['bleed', 'tile', 'field'].includes(comp.kind) && rnd() < 0.55;
  const x0 = band ? 0.14 : -0.01, x1 = band ? 0.86 : 1.01;
  const y0 = 0.1, y1 = 0.93;
  const A = 0.1 + 0.05 * V.E + 0.03 * V.aggr; // how high a line climbs
  const jag = 0.15 + 0.25 * V.chaos + 0.15 * V.aggr;
  // how far in the form rises to full height: a broad hill for one big form, quick for small copies
  const rise = comp.kind === 'field' || comp.kind === 'tile' ? 0.09 : 0.26;
  const M = 150, ox = z[25] * 4 + 9, oy = z[26] * 4 + 3;
  const base = light ? pal.ink : mixc(pal.c[4], pal.c[3], 0.25);
  const acc = light ? mixc(pal.acc, pal.ink, 0.25) : pal.acc;
  // The ground under each line: the backdrop itself (as a pattern), so nothing shows behind it.
  const [bg, bx] = canvasOf(N);
  bx.drawImage(ctx.canvas, 0, 0);
  let fill;
  try { fill = ctx.createPattern(bg, 'no-repeat'); fill.setTransform(new DOMMatrix([1 / N, 0, 0, 1 / N, 0, 0])); } catch { fill = rgba(grounds(S).g0); }
  const lw = Math.max(0.6, N * 0.0021) / N;
  ctx.lineJoin = 'round';
  ctx.lineWidth = lw;
  const xs = new Float32Array(M + 1), ys = new Float32Array(M + 1);
  for (let i = 0; i < L; i++) {
    const yb = y0 + ((y1 - y0) * i) / (L - 1);
    let peak = 0;
    for (let m = 0; m <= M; m++) {
      const x = x0 + ((x1 - x0) * m) / M;
      const d = form.d(x, yb);
      const h = d < 0 ? Math.pow(clamp(-d / rise), 0.8) : Math.exp(-d / 0.025) * 0.12;
      const n = fbm(x * 10 + ox + i * 1.37, i * 0.41 + oy, 2) - 0.5;
      // the line rests flat at its ends and lifts where it meets the form
      const ends = band ? Math.sin(Math.PI * (m / M)) : 1;
      const lift = h * (0.85 + jag * 1.6 * n) + 0.05 * perlin(x * 9 + ox, i * 0.7) * ends;
      xs[m] = x; ys[m] = yb - A * Math.max(0, lift) * ends;
      if (h > peak) peak = h;
    }
    ctx.beginPath();
    ctx.moveTo(xs[0], ys[0]);
    for (let m = 1; m <= M; m++) ctx.lineTo(xs[m], ys[m]);
    ctx.lineTo(xs[M], yb + 0.2);
    ctx.lineTo(xs[0], yb + 0.2);
    ctx.closePath();
    ctx.fillStyle = fill;
    ctx.fill();
    ctx.beginPath();
    ctx.moveTo(xs[0], ys[0]);
    for (let m = 1; m <= M; m++) ctx.lineTo(xs[m], ys[m]);
    ctx.strokeStyle = rgba(mixc(base, acc, clamp(peak * 0.9 - 0.2) * 0.85), light ? 0.92 : 0.95);
    ctx.stroke();
  }
  if (!light) bloom(ctx, N, 0.22);
}

export default {
  name: 'wire', relief: 1, noReflect: true,
  backdrops: ['flat', 'paper', 'stars'],
  comps: ['bleed', 'tile', 'field', 'symmetric'],
  avoid: ['mosaic', 'reeded', 'screen', 'dither', 'glitch', 'vhs'],
  render,
};
