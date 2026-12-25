// scope: an oscilloscope on a phosphor tube. A Lissajous figure, a harmonograph's decaying loops,
// a rose or a waveform traced in glowing phosphor (the palette's brightest saturated tone) over a
// graticule, with an afterglow trace, scanlines and the tube's curved falloff. Centred and framed
// sit in a bezel; bleed is all screen. Busy songs get denser, faster figures.
import { clamp, sig, TAU, rgba, mixc, glow, bloom, oklch } from '../kit.js';

function draw(ctx, N, S) {
  const { z, V, pal, comp, rnd } = S;
  // phosphor: the most saturated of the bright tones
  const cand = [pal.c[3], pal.acc, pal.acc2];
  const P = cand.map((c) => [c, oklch(c)[1] + oklch(c)[0] * 0.05]).sort((a, b) => b[1] - a[1])[0][0];
  const core = mixc(P, [255, 255, 255], 0.55);
  const bezel = comp.kind !== 'bleed';
  const m = bezel ? 0.085 : 0;
  // housing and tube
  ctx.fillStyle = rgba(mixc(pal.c[1], pal.c[0], 0.55));
  ctx.fillRect(0, 0, 1, 1);
  const r = bezel ? 0.05 : 0;
  ctx.save();
  ctx.beginPath();
  if (ctx.roundRect) ctx.roundRect(m, m, 1 - 2 * m, 1 - 2 * m, r); else ctx.rect(m, m, 1 - 2 * m, 1 - 2 * m);
  ctx.clip();
  const tube = mixc(pal.c[0], [0, 0, 0], 0.5);
  ctx.fillStyle = rgba(tube);
  ctx.fillRect(0, 0, 1, 1);
  glow(ctx, 0.5, 0.5, 0.55, mixc(P, tube, 0.75), 0.6);
  // graticule
  const lw = Math.max(1, N / 500) / N;
  ctx.strokeStyle = rgba(P, 0.14);
  ctx.lineWidth = lw;
  ctx.beginPath();
  for (let i = 1; i < 10; i++) { const t = m + (i / 10) * (1 - 2 * m); ctx.moveTo(t, m); ctx.lineTo(t, 1 - m); ctx.moveTo(m, t); ctx.lineTo(1 - m, t); }
  ctx.stroke();
  ctx.strokeStyle = rgba(P, 0.28);
  ctx.beginPath();
  for (let i = 1; i < 50; i++) { const t = m + (i / 50) * (1 - 2 * m), k = i % 5 ? 0.006 : 0.012; ctx.moveTo(t, 0.5 - k); ctx.lineTo(t, 0.5 + k); ctx.moveTo(0.5 - k, t); ctx.lineTo(0.5 + k, t); }
  ctx.stroke();
  // the figure
  const busy = clamp(0.3 * V.T + 0.4 * V.chaos + 0.3 * V.Pu + 0.2 * V.digital - 0.2 * V.calm + 0.2 * sig(z[9]));
  const kinds = ['lissajous', 'harmono', 'rose', 'wave'];
  const w = [0.35 + V.retro * 0.3, 0.3 + V.dreamy * 0.4 + V.calm * 0.3, 0.2 + V.happy * 0.3, 0.2 + V.E * 0.4 + V.urban * 0.2];
  let u = rnd() * w.reduce((a, b) => a + b, 0), kind = kinds[0];
  for (let i = 0; i < 4; i++) { u -= w[i]; if (u <= 0) { kind = kinds[i]; break; } }
  const cx = comp.kind === 'thirds' ? comp.x : 0.5, cy = comp.kind === 'thirds' ? comp.y : 0.5;
  const A = (0.5 - m) * (comp.kind === 'thirds' ? 0.55 : 0.78);
  const pairs = [[1, 2], [2, 3], [3, 4], [3, 5], [4, 5], [5, 6], [1, 3], [2, 5]];
  const [fa, fb] = pairs[Math.min(pairs.length - 1, Math.floor(busy * pairs.length * 0.999))];
  const ph = z[10] * 1.3, ph2 = z[11];
  const f1 = 2 + rnd() * 0.02, f2 = 3 + Math.round(busy * 3) + (rnd() - 0.5) * 0.04, f3 = 2 + rnd() * 0.03, f4 = 3 + rnd() * 0.04;
  const k = 3 + Math.round(busy * 6), dd = 2 * k + (rnd() < 0.5 ? 0 : 1);
  const n = 2600, pts = [];
  for (let i = 0; i <= n; i++) {
    const t = i / n;
    let x, y;
    if (kind === 'lissajous') { const a = t * TAU; x = Math.sin(fa * a + ph); y = Math.sin(fb * a); }
    else if (kind === 'harmono') { const a = t * TAU * 9, e = Math.exp(-t * 1.8); x = e * (0.6 * Math.sin(f1 * a + ph) + 0.4 * Math.sin(f2 * a * 0.5 + ph2)); y = e * (0.6 * Math.sin(f3 * a) + 0.4 * Math.sin(f4 * a * 0.5 + ph)); }
    else if (kind === 'rose') { const a = t * TAU, rr = Math.cos(k * a) * (0.85 + 0.15 * Math.cos(dd * a)); x = rr * Math.cos(a); y = rr * Math.sin(a); }
    else { x = t * 2 - 1; const a = t * TAU; y = 0.55 * Math.sin(a * (3 + busy * 6) + ph) * Math.exp(-((t - 0.5) ** 2) * 3) + 0.25 * Math.sin(a * (13 + 10 * busy)) * Math.sin(a * 1.5) + 0.05 * Math.sin(a * 41); }
    pts.push([cx + x * A, cy + y * A]);
  }
  const trace = (pp, width, col, a) => {
    ctx.strokeStyle = rgba(col, a); ctx.lineWidth = width;
    ctx.beginPath(); pp.forEach(([x, y], i) => (i ? ctx.lineTo(x, y) : ctx.moveTo(x, y))); ctx.stroke();
  };
  ctx.lineJoin = 'round'; ctx.lineCap = 'round';
  ctx.globalCompositeOperation = 'lighter';
  // afterglow: the same figure a moment earlier, dimmer
  const shift = 0.015 + 0.02 * busy;
  const ghost = pts.map(([x, y]) => [x + (y - cy) * shift, y - (x - cx) * shift]);
  trace(ghost, 0.006, P, 0.12);
  trace(pts, 0.022, P, 0.06);
  trace(pts, 0.009, P, 0.22);
  trace(pts, Math.max(1.1 / N, 0.0028), core, kind === 'harmono' ? 0.45 : 0.9);
  ctx.globalCompositeOperation = 'source-over';
  // scanlines, when there are pixels enough to show them
  const pitch = 1 / 140;
  if (pitch * N >= 2.5) {
    ctx.fillStyle = 'rgba(0,0,0,0.22)';
    for (let y = 0; y < 1; y += pitch) ctx.fillRect(0, y, 1, pitch * 0.45);
  }
  // the tube's curved falloff
  const g = ctx.createRadialGradient(0.5, 0.5, 0.25, 0.5, 0.5, 0.75);
  g.addColorStop(0, 'rgba(0,0,0,0)'); g.addColorStop(1, 'rgba(0,0,0,0.6)');
  ctx.fillStyle = g; ctx.fillRect(0, 0, 1, 1);
  // a glass reflection along the top
  const gl = ctx.createLinearGradient(0, m, 0, 0.4);
  gl.addColorStop(0, 'rgba(255,255,255,0.07)'); gl.addColorStop(1, 'rgba(255,255,255,0)');
  ctx.fillStyle = gl; ctx.fillRect(m, m, 1 - 2 * m, 0.4 - m);
  ctx.restore();
  if (bezel) {
    ctx.strokeStyle = rgba(mixc(pal.c[2], pal.c[0], 0.5), 0.8);
    ctx.lineWidth = Math.max(1, N / 300) / N;
    ctx.beginPath();
    if (ctx.roundRect) ctx.roundRect(m, m, 1 - 2 * m, 1 - 2 * m, r); else ctx.rect(m, m, 1 - 2 * m, 1 - 2 * m);
    ctx.stroke();
  }
  bloom(ctx, N, 0.45);
}

export default { name: 'scope', ground: 'dark', comps: ['centre', 'bleed', 'framed'], avoid: ['crt', 'vhs', 'paper', 'print', 'reeded'], draw };
