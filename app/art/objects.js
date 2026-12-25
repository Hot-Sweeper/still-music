// Still Music cover art: object covers. A material (materials/*.js) lights, prints or cuts a form
// (forms.js) over a backdrop, under a light mood. This file holds the backdrops, the light moods
// and the driver that turns a material into a family the engine can pick.
//
// Backdrops: studio (a sweep with a soft floor), flat (one quiet colour), paper, split (two
// fields), rays (a sunburst), grid (fine lines), stripes (bold bands, best under glass), stars,
// mesh (soft colour glows), floor (a ground with a horizon). Light moods: soft (high, wide),
// side (low, hard, from one side), rim (from behind: edges glow), sun (low and warm), neon (two
// coloured lights from opposite sides).

import { clamp, mix, TAU, rgba, mixc, fillGrad, glow, canvasOf, lightFrom, norm3, rng, mixLab } from './kit.js';
import { makeForm } from './forms.js';

export const BACKDROPS = ['flat', 'paper', 'grid', 'stripes', 'stars'];
// The only ways an object may sit in the frame: one form far bigger than the cover (bleed), a few
// big cropped cells (tile), or the form repeated edge to edge (field). A lone form in the middle
// of a soft ground is never drawn: it reads as clip art. (Folding a bleed in two was tried and
// dropped: a thin form folded is one shape standing in the middle again. Rays went for the same
// reason: they make a stage for a subject.)
export const OBJECT_COMPS = ['bleed', 'tile', 'field'];
export const LIGHTS = ['soft', 'side', 'rim', 'sun', 'neon'];

/** Ground colours for a cover: g0 (main), g1 (second), line (for fine lines), ink. */
export function grounds(S) {
  const { pal, light } = S;
  return light
    ? { g0: pal.paper, g1: mixLab(pal.paper, pal.c[3], 0.35), line: mixc(pal.ink, pal.paper, 0.75), ink: pal.ink }
    : { g0: pal.c[0], g1: mixc(pal.c[1], pal.c[0], 0.25), line: mixc(pal.c[2], pal.c[0], 0.5), ink: pal.c[4] };
}

export const BACKDROP = {
  studio(ctx, N, S) {
    const { g0, g1 } = grounds(S);
    fillGrad(ctx, [[0, g1], [0.62, mixc(g1, g0, 0.4)], [1, g0]]);
    glow(ctx, 0.5, 0.42, 0.7, S.light ? S.pal.c[3] : S.pal.c[2], S.light ? 0.25 : 0.35);
  },
  flat(ctx, N, S) {
    const c = S.light ? S.pal.paper : mixc(S.pal.c[1], S.pal.c[0], 0.55);
    ctx.fillStyle = rgba(c); ctx.fillRect(0, 0, 1, 1);
  },
  paper(ctx, N, S) {
    const p = S.light ? S.pal.paper : mixLab(S.pal.c[0], S.pal.c[1], 0.6);
    fillGrad(ctx, [[0, mixc(p, [255, 255, 255], S.light ? 0.25 : 0.02)], [1, p]]);
  },
  split(ctx, N, S) {
    const { g0 } = grounds(S);
    const other = S.light ? mixLab(S.pal.paper, S.pal.c[3], 0.55) : mixc(S.pal.c[1], S.pal.c[2], 0.35);
    ctx.fillStyle = rgba(g0); ctx.fillRect(0, 0, 1, 1);
    ctx.fillStyle = rgba(other);
    const a = S.comp.flip;
    ctx.beginPath();
    if (S.rnd() < 0.5) ctx.rect(a ? 0.5 : 0, 0, 0.5, 1); else { ctx.moveTo(0, a ? 0 : 1); ctx.lineTo(1, a ? 1 : 0); ctx.lineTo(1, 1); ctx.lineTo(0, 1); }
    ctx.fill();
  },
  rays(ctx, N, S) {
    BACKDROP.flat(ctx, N, S);
    const n = 16 + 4 * Math.floor(S.rnd() * 4), cx = S.comp.x, cy = S.comp.y;
    ctx.fillStyle = rgba(S.light ? S.pal.c[3] : S.pal.c[1], S.light ? 0.35 : 0.8);
    for (let i = 0; i < n; i += 2) {
      const a0 = (i / n) * TAU, a1 = ((i + 1) / n) * TAU;
      ctx.beginPath(); ctx.moveTo(cx, cy); ctx.lineTo(cx + Math.cos(a0) * 2, cy + Math.sin(a0) * 2); ctx.lineTo(cx + Math.cos(a1) * 2, cy + Math.sin(a1) * 2); ctx.fill();
    }
    glow(ctx, cx, cy, 0.5, S.light ? S.pal.paper : S.pal.c[2], 0.5);
  },
  grid(ctx, N, S) {
    BACKDROP.paper(ctx, N, S);
    const { line } = grounds(S);
    const n = 8 + 4 * Math.floor(S.rnd() * 3);
    ctx.strokeStyle = rgba(line, S.light ? 0.55 : 0.6);
    ctx.lineWidth = Math.max(1, N / 400) / N;
    ctx.beginPath();
    for (let i = 1; i < n; i++) { ctx.moveTo(i / n, 0); ctx.lineTo(i / n, 1); ctx.moveTo(0, i / n); ctx.lineTo(1, i / n); }
    ctx.stroke();
  },
  stripes(ctx, N, S) {
    const n = 5 + Math.floor(S.rnd() * 6), cols = S.light ? [S.pal.paper, S.pal.c[3], S.pal.acc, S.pal.c[2]] : [S.pal.c[0], S.pal.c[2], S.pal.acc, S.pal.c[1], S.pal.c[3]];
    const vertical = S.rnd() < 0.5;
    for (let i = 0; i < n; i++) {
      ctx.fillStyle = rgba(cols[i % cols.length]);
      if (vertical) ctx.fillRect(i / n, 0, 1 / n + 0.002, 1); else ctx.fillRect(0, i / n, 1, 1 / n + 0.002);
    }
  },
  stars(ctx, N, S) {
    fillGrad(ctx, [[0, S.pal.c[0]], [1, mixc(S.pal.c[1], S.pal.c[0], 0.5)]]);
    const R = rng(S.seed ^ 0x57a5);
    for (let i = 0; i < 260; i++) {
      const x = R(), y = R(), b = Math.pow(R(), 6), r = (0.6 + 1.6 * b) / Math.max(N, 160);
      ctx.fillStyle = rgba(mixc(S.pal.c[4], S.pal.acc2, R() * 0.3), 0.25 + 0.75 * b);
      ctx.fillRect(x, y, r * 2, r * 2);
    }
    glow(ctx, 0.5, 0.5, 0.6, S.pal.c[2], 0.25);
  },
  mesh(ctx, N, S) {
    const { g0 } = grounds(S);
    ctx.fillStyle = rgba(g0); ctx.fillRect(0, 0, 1, 1);
    const R = rng(S.seed ^ 0x3e5);
    const cols = S.light ? [S.pal.c[3], S.pal.acc2, S.pal.acc, mixLab(S.pal.paper, S.pal.c[2], 0.4)] : [S.pal.c[2], S.pal.acc, S.pal.c[1], S.pal.acc2];
    for (let i = 0; i < 4; i++) glow(ctx, R(), R(), 0.45 + 0.35 * R(), cols[i], S.light ? 0.55 : 0.5);
  },
  floor(ctx, N, S) {
    const h = S.comp.horizon;
    const { g0, g1 } = grounds(S);
    fillGrad(ctx, [[0, g1], [h, mixc(g1, g0, 0.2)], [h + 0.001, g0], [1, mixc(g0, g1, 0.3)]]);
    glow(ctx, S.comp.x, h, 0.6, S.light ? S.pal.c[3] : S.pal.c[2], 0.3);
  },
};

/** The light of a mood: direction L, a second (fill or coloured) light, rim strength, softness. */
export function lightOf(mood, S) {
  const R = rng(S.seed ^ 0x119);
  const side = S.comp.flip ? 1 : -1;
  const from = side > 0 ? 0 : Math.PI; // the key comes from the right or the left
  const up = (k) => from + (side > 0 ? -k : k); // raised towards the top
  switch (mood) {
    case 'side': return { mood, L: lightFrom(up(0.15 + 0.15 * R()), 0.3), rim: 0.3, soft: 0.15, fill: 0.12 };
    case 'rim': return { mood, L: lightFrom(-Math.PI / 2 + 0.25 * side, 0.12), rim: 1, soft: 0.4, fill: 0.08 };
    case 'sun': return { mood, L: lightFrom(up(0.35), 0.32), rim: 0.5, soft: 0.5, fill: 0.25, warm: 1 };
    case 'neon': return { mood, L: lightFrom(Math.PI + 0.3, 0.4), L2: lightFrom(-0.3, 0.4), rim: 0.6, soft: 0.3, fill: 0.05, two: true };
    default: return { mood: 'soft', L: lightFrom(up(0.9), 0.68), rim: 0.25, soft: 0.9, fill: 0.35 };
  }
}

/** Mirror what stands above the horizon into the floor below it, fading (a reflection). */
function reflect(ctx, N, S, alpha = 0.32) {
  const h = Math.round(S.comp.horizon * N), span = Math.min(h, N - h);
  if (span < 4) return;
  const [c, x] = canvasOf(N, false, span);
  x.translate(0, span); x.scale(1, -1);
  x.drawImage(ctx.canvas, 0, h - span, N, span, 0, 0, N, span);
  x.setTransform(1, 0, 0, 1, 0, 0);
  x.globalCompositeOperation = 'destination-in';
  const g = x.createLinearGradient(0, 0, 0, span);
  g.addColorStop(0, `rgba(0,0,0,${alpha})`); g.addColorStop(1, 'rgba(0,0,0,0)');
  x.fillStyle = g; x.fillRect(0, 0, N, span);
  ctx.save(); ctx.setTransform(1, 0, 0, 1, 0, 0); ctx.drawImage(c, 0, h); ctx.restore();
}

/** A material as a family: backdrop, form, material, then the horizon's reflection if any. */
export function objectFamily(M) {
  return {
    name: M.name, ground: M.ground || 'any', object: true, print: M.print, avoid: M.avoid, texture: M.texture, optics: M.optics,
    comps: OBJECT_COMPS.filter((c) => !M.comps || M.comps.includes(c) || c === 'field'),
    backdrops: (M.backdrops || BACKDROPS).filter((b) => BACKDROPS.includes(b)), forms: M.forms, material: M,
    draw(ctx, N, S) {
      const bd = S.comp.kind === 'horizon' ? 'floor' : S.backdrop || 'studio';
      (BACKDROP[bd] || BACKDROP.studio)(ctx, N, S);
      const form = makeForm(S.form || 'blob', S);
      M.render(ctx, N, S, form);
      if (S.comp.kind === 'horizon' && !M.noReflect) reflect(ctx, N, S, S.light ? 0.22 : 0.32);
    },
  };
}
