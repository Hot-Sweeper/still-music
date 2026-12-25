// neon: a neon sign of the form on a dark wall. Glass tubes follow the outline (and, for full
// shapes, one or two lines inside it), each with a white hot core, its colour around it, a haze
// that lights the wall, and short dark gaps where a tube ends and the next begins. Two colours
// under the neon light mood; otherwise one bright colour from the palette.
import { clamp, mixc, fromOklch, oklch, pixelPass, fract, TAU, bloom } from '../kit.js';
import { grab } from './_g1.js';

const bright = (c, L = 0.74) => { const [, C, H] = oklch(c); return fromOklch(L, Math.max(C, 0.15) * 1.35, H); };
const THIN = new Set(['ring', 'links', 'spiral', 'squiggle', 'wave', 'arch', 'pill']);

function render(ctx, N, S, form) {
  const { pal, rnd, comp, V } = S;
  const li = S.lightInfo || {};
  ctx.fillStyle = 'rgba(0,0,0,0.35)';
  ctx.fillRect(0, 0, 1, 1);
  const c1 = bright(rnd() < 0.5 ? pal.acc : pal.c[3]);
  const c2 = bright(li.two ? pal.acc2 : rnd() < 0.5 ? pal.acc2 : c1, 0.72);
  // A bleed is one sign bigger than the wall: nested tubes fill it (a thin shape simply has no
  // room for the inner ones, so they vanish). Repeats keep one tube per copy.
  // A tile's cell is big enough for a second tube inside every full shape (it vanishes where a
  // shape has no room); a field keeps one tube per copy, or the wall drowns in light.
  const big = comp.kind === 'bleed' || comp.kind === 'symmetric';
  const inner = big ? 2 + (rnd() < 0.5 ? 1 : 0) : THIN.has(form.name) ? 0 : comp.kind === 'tile' ? 1 : 0;
  const step = big ? 0.05 : comp.kind === 'field' ? 0.022 : 0.03;
  const tubes = [[0, c1]];
  for (let i = 1; i <= inner; i++) tubes.push([-step * i - 0.004, li.two || (big ? i % 2 === 1 : rnd() < 0.5) ? c2 : c1]);
  const dense = comp.kind === 'field';
  const w = (0.0055 + 0.002 * (1 - V.aggr)) * (dense ? 0.75 : 1); // a field's copies are small: finer tubes
  const gaps = 2 + Math.floor(rnd() * 3), phase = rnd();
  const hz = big ? 0.022 : 0.014;
  const B = grab(ctx, N);
  pixelPass(ctx, N, (d, R) => {
    for (let j = 0; j < R; j++) for (let i = 0; i < R; i++) {
      const x = (i + 0.5) / R, y = (j + 0.5) / R, o = (j * R + i) * 4;
      const dd = form.d(x, y);
      let c = B.at(x, y);
      const ang = Math.atan2(y - comp.y, x - comp.x) / TAU;
      for (let t = 0; t < tubes.length; t++) {
        const [off, col] = tubes[t];
        const e = Math.abs(dd - off);
        if (e > 0.25) continue;
        const gap = fract(ang * gaps + phase + t * 0.37) < 0.018 ? 0.15 : 1;
        const core = Math.exp(-((e / (w * 0.55)) ** 2)) * gap;
        const body = Math.exp(-((e / (w * 1.5)) ** 2)) * gap;
        // a short haze only: dense repeats must keep a real dark wall between the tubes
        const halo = Math.exp(-e / hz) * (dense ? 0.28 : 0.4) + Math.exp(-e / (hz * 2.6)) * 0.08;
        c = [c[0] + col[0] * (body * 0.9 + halo) + 255 * core * 0.85, c[1] + col[1] * (body * 0.9 + halo) + 255 * core * 0.85, c[2] + col[2] * (body * 0.9 + halo) + 255 * core * 0.85];
      }
      d[o] = c[0]; d[o + 1] = c[1]; d[o + 2] = c[2]; d[o + 3] = 255;
    }
  }, 0.65, 170);
  bloom(ctx, N, big ? 0.35 : 0.22);
}

export default { name: 'neon', ground: 'dark', relief: 1, backdrops: ['flat', 'grid', 'paper', 'stars', 'rays'], render };
