// bauhaus: Swiss and Bauhaus geometry. A flush grid of tiles, each a flat field holding one figure
// (a quarter disc, a half disc, a disc, a ring, quarter arcs, a triangle, bars or a lens), in four
// or five flat palette colours on paper or in the dark. Calm songs get a few large tiles, busy
// ones a finer grid; tile composition repeats two figures like a printed pattern.
import { clamp, sig, TAU, rgba, mixc, mixLab, lum } from '../kit.js';

const FIG = ['quarter', 'half', 'disc', 'ring', 'arcs', 'tri', 'bars', 'lens', 'quarter', 'half'];

function figure(ctx, kind, x, y, s, rot, col, bg) {
  ctx.save();
  ctx.translate(x + s / 2, y + s / 2);
  ctx.rotate(rot * Math.PI / 2);
  ctx.translate(-s / 2, -s / 2);
  ctx.fillStyle = rgba(col);
  ctx.beginPath();
  switch (kind) {
    case 'quarter': ctx.moveTo(0, 0); ctx.arc(0, 0, s, 0, Math.PI / 2); ctx.closePath(); break;
    case 'half': ctx.moveTo(0, s); ctx.arc(s / 2, s, s / 2, Math.PI, TAU); ctx.closePath(); break;
    case 'disc': ctx.arc(s / 2, s / 2, s * 0.38, 0, TAU); break;
    case 'ring': ctx.arc(s / 2, s / 2, s * 0.42, 0, TAU); ctx.arc(s / 2, s / 2, s * 0.2, 0, TAU, true); break;
    case 'arcs':
      for (const [r0, r1] of [[s, s * 0.78], [s * 0.56, s * 0.34]]) { ctx.moveTo(r0, 0); ctx.arc(0, 0, r0, 0, Math.PI / 2); ctx.lineTo(0, r1); ctx.arc(0, 0, r1, Math.PI / 2, 0, true); ctx.closePath(); }
      break;
    case 'tri': ctx.moveTo(0, 0); ctx.lineTo(s, 0); ctx.lineTo(0, s); ctx.closePath(); break;
    case 'bars': for (let k = 0; k < 3; k++) ctx.rect(0, (k * 2 + 0.5) * s / 6, s, s / 6); break;
    case 'lens': ctx.arc(0, s, s, -Math.PI / 2, 0); ctx.arc(s, 0, s, Math.PI / 2, Math.PI); ctx.closePath(); break;
  }
  ctx.fill('evenodd');
  ctx.restore();
}

function draw(ctx, N, S) {
  const { z, V, pal, light, comp, rnd } = S;
  const ground = light ? pal.paper : pal.c[0];
  const fg = light ? pal.ink : mixc(pal.c[4], pal.paper, 0.4);
  const cols = [pal.c[2], pal.acc, pal.acc2, light ? pal.c[3] : pal.c[3]];
  const pool = [ground, ground, fg, ...cols];
  const n = Math.round(clamp(2 + 2.6 * (0.4 * V.T + 0.4 * V.chaos + 0.3 * V.digital + 0.2 * V.Pu - 0.4 * V.calm) + 0.6 * sig(z[9]), 2, 4));
  const inset = 0; // always full bleed: the grid is the whole cover (framed covers get their mat from the engine)
  const s = (1 - 2 * inset) / n;
  ctx.fillStyle = rgba(ground);
  ctx.fillRect(0, 0, 1, 1);
  const pattern = comp.kind === 'tile';
  const figA = FIG[Math.floor(rnd() * FIG.length)], figB = FIG[Math.floor(rnd() * FIG.length)];
  const prev = [];
  for (let j = 0; j < n; j++) for (let i = 0; i < n; i++) {
    const x = inset + i * s, y = inset + j * s;
    // a tile's field: not the same as the one above or to the left
    let bg;
    for (let t = 0; t < 6; t++) {
      bg = pool[Math.floor(rnd() * pool.length)];
      if (pattern) bg = (i + j) % 2 ? ground : cols[0];
      if (pattern || ((i === 0 || prev[j * n + i - 1] !== bg) && (j === 0 || prev[(j - 1) * n + i] !== bg))) break;
    }
    prev[j * n + i] = bg;
    ctx.fillStyle = rgba(bg);
    const e = 0.8 / N;
    ctx.fillRect(x - e, y - e, s + 2 * e, s + 2 * e);
    const kind = pattern ? ((i + j) % 2 ? figA : figB) : rnd() < 0.12 ? null : FIG[Math.floor(rnd() * FIG.length)];
    if (!kind) continue;
    // the figure in the colour that stands out most from its field (never the field itself)
    const options = [fg, ...cols, ground].filter((c) => c !== bg);
    let col = options[Math.floor(rnd() * options.length)];
    if (Math.abs(lum(col) - lum(bg)) < 0.12) col = options.reduce((a, c) => (Math.abs(lum(c) - lum(bg)) > Math.abs(lum(a) - lum(bg)) ? c : a));
    const rot = pattern ? (i + j * 3) % 4 : Math.floor(rnd() * 4);
    figure(ctx, kind, x, y, s, rot, col, bg);
  }
  if (inset) {
    // a thin rule under the grid, a printer's mark
    ctx.fillStyle = rgba(fg);
    ctx.fillRect(inset, 1 - inset * 0.55, s * 1.2, Math.max(1.5 / N, 0.004));
  }
}

export default { name: 'bauhaus', ground: 'any', comps: ['bleed', 'tile', 'framed', 'symmetric'], print: true, avoid: ['mosaic'], draw };
