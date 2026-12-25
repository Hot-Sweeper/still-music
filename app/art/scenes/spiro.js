// spiro: line drawings made by a rule. A spirograph (hypotrochoid) traced many times with a slow
// drift, or string art: chords stretched between nails on a circle (i to i * k), whose envelope
// draws a cardioid, a nephroid or a rose. Thin glowing lines on dark, or ink and one colour on paper.
import { clamp, mix, sig, mixc, rgba, fillGrad, glow, bloom, TAU } from '../kit.js';

function draw(ctx, N, S) {
  const { z, V, pal, comp, light, rnd } = S;
  const kind = comp.kind;
  const cx = kind === 'bleed' ? 0.5 + (comp.flip ? 0.2 : -0.2) : comp.x, cy = kind === 'bleed' ? 0.62 : comp.y;
  const size = kind === 'bleed' ? 0.66 : 0.56;
  const bg0 = light ? pal.paper : mixc(pal.c[0], [0, 0, 0], 0.35);
  fillGrad(ctx, [[0, light ? mixc(pal.paper, [255, 255, 255], 0.25) : mixc(pal.c[1], pal.c[0], 0.6)], [1, bg0]]);
  if (!light) glow(ctx, cx, cy, size * 1.5, pal.c[1], 0.6);
  const cols = light ? [pal.ink, pal.acc, pal.c[2]] : [pal.c[3], pal.acc, pal.c[4], pal.acc2];
  ctx.lineJoin = 'round';
  if (!light) ctx.globalCompositeOperation = 'lighter';
  const lw = (light ? 0.9 : 0.8) / 256;
  const strings = V.retro + V.organic + V.calm > V.dreamy + V.lux + 0.4 ? rnd() < 0.6 : rnd() < 0.3;
  if (strings) {
    // string art: n nails, chords i -> i * k (mod n), a second layer turned
    const n = 120 + 40 * Math.floor(rnd() * 3);
    const k = [2, 3, 4, 5, 7, 9][Math.floor(rnd() * 6)];
    const layers = 1 + (V.E > 0.7 ? 1 : 0);
    for (let L = 0; L < layers; L++) {
      const kk = k + L, rot = -Math.PI / 2 + L * (TAU / (n * 2)) + z[3] * 0.2;
      const r = size * (1 - L * 0.12);
      ctx.strokeStyle = rgba(cols[L % cols.length], light ? 0.45 : 0.32);
      ctx.lineWidth = lw;
      ctx.beginPath();
      for (let i = 0; i < n; i++) {
        const a = rot + (i / n) * TAU, b = rot + ((i * kk) % n / n) * TAU;
        ctx.moveTo(cx + Math.cos(a) * r, cy + Math.sin(a) * r);
        ctx.lineTo(cx + Math.cos(b) * r, cy + Math.sin(b) * r);
      }
      ctx.stroke();
    }
    // the ring of nails
    ctx.globalCompositeOperation = 'source-over';
    ctx.strokeStyle = rgba(light ? pal.ink : pal.c[4], light ? 0.7 : 0.5);
    ctx.lineWidth = lw * 1.4;
    ctx.beginPath(); ctx.arc(cx, cy, size * 1.02, 0, TAU); ctx.stroke();
  } else {
    // a hypotrochoid, traced a few times with a drifting pen
    const Rr = 1, r = [0.3, 0.375, 0.4, 0.45, 0.55, 0.6, 0.7, 0.72][Math.floor(rnd() * 8)] + (rnd() < 0.5 ? 0.0125 : 0);
    let dd = 0.5 + 0.6 * sig(z[4]);
    // keep a real hole in the middle: a tiny dense knot at the centre reads as a lone dot
    if (Math.abs(Rr - r - dd) < 0.3 * (Rr - r + dd)) dd = (Rr - r) * 0.45;
    // turns until the curve closes, capped
    const gcd = (a, b) => (b ? gcd(b, a % b) : a);
    const a = Math.round(r * 400), turns = Math.min(40, a / gcd(a, 400));
    const scale = size / (Rr - r + dd);
    const passes = Math.min(3, Math.max(1 + Math.round(V.E + V.chaos), Math.round(6 / turns)));
    const dens = clamp(16 / (turns * Math.sqrt(passes)), 0.32, 1);
    for (let p = 0; p < passes; p++) {
      const d = dd * (1 - p * (0.3 / passes)), ph = p * (0.25 / passes);
      ctx.strokeStyle = rgba(cols[p % cols.length], (light ? 0.75 : 0.6) * dens);
      ctx.lineWidth = lw * (p ? 0.8 : 1.2);
      ctx.beginPath();
      const steps = Math.min(6000, 160 * turns);
      for (let s = 0; s <= steps; s++) {
        const t = (s / steps) * turns * TAU;
        const x = (Rr - r) * Math.cos(t + ph) + d * Math.cos(((Rr - r) / r) * t + ph);
        const y = (Rr - r) * Math.sin(t + ph) - d * Math.sin(((Rr - r) / r) * t + ph);
        if (s) ctx.lineTo(cx + x * scale, cy + y * scale); else ctx.moveTo(cx + x * scale, cy + y * scale);
      }
      ctx.stroke();
    }
  }
  ctx.globalCompositeOperation = 'source-over';
  if (!light) bloom(ctx, N, 0.4);
}

export default { name: 'spiro', ground: 'any', comps: ['bleed', 'centre'], print: true, draw };
