// milkyway: the Milky Way as one luminous band across the whole sky: rising or falling on a
// diagonal, a low arch, or steep and nearly upright, chosen by the seed. A bright bulge where we
// look at the galactic centre, dark dust rifts splitting it, small glowing nebula pockets in the
// accent colour and fine stars packed into the band. Horizon songs stand on something: a mountain
// ridge with a paler far range, a calm sea that mirrors the band faintly, or a line of trees.
import { clamp, smooth, sig, fbm, ridged, pixelPass, mixc, mixLab, rgba, glow, bloom, rng } from '../kit.js';
import { accum, drawAccum } from './_g4.js';

function draw(ctx, N, S) {
  const { z, V, pal, comp } = S;
  const kind = comp.kind, flip = comp.flip ? -1 : 1;
  const ground = kind === 'horizon';
  const M = rng(S.seed ^ 0x6d77);
  const land = !ground ? 'none' : z[12] < -0.4 ? 'sea' : z[12] < 0.4 ? 'ridge' : 'trees';
  const sea = land === 'sea';
  const hy = ground ? clamp(comp.horizon + 0.2, 0.72, 0.84) : 2;
  // the band's course: both diagonals, a low arch, or steep
  const mode = kind === 'diagonal' ? Math.floor(M() * 2) : Math.floor(M() * 4);
  const side = M() < 0.5 ? -1 : 1;
  const ang = mode === 0 ? -0.72 + 0.2 * (M() - 0.5) : mode === 1 ? 0.72 + 0.2 * (M() - 0.5) : mode === 2 ? 0.12 * side : 1.22 * side;
  const arch = mode === 2 ? 0.55 + 0.25 * M() : 0; // ends of the arch drop towards the horizon
  const ca = Math.cos(ang), sa = Math.sin(ang);
  const bx = 0.5 + 0.06 * Math.tanh(z[9]), by = mode === 2 ? (ground ? hy * 0.34 : 0.3) : ground ? hy * 0.52 : 0.5;
  const bw = 0.14 + 0.05 * sig(z[7]) + 0.03 * V.dreamy; // half width of the band
  const u0 = 0.18 * Math.tanh(z[10]); // where along the band the bright centre sits
  const ox = z[8] * 3 + 5, oy = z[11] * 3 + 2;
  const sky0 = mixc(pal.c[0], [0, 0, 0], 0.6), sky1 = mixLab(mixc(pal.c[0], [0, 0, 0], 0.3), pal.c[1], 0.25);
  const core = mixLab(pal.c[4], pal.acc2, 0.25), mid = mixLab(pal.c[3], pal.c[4], 0.3), rim = mixLab(pal.c[2], pal.acc, 0.3);
  const neb = pal.acc, air = mixLab(pal.c[2], pal.acc2, 0.4);
  // nebula pockets along the band
  const P = rng(S.seed ^ 0x9eb1), pockets = [];
  for (let i = 0; i < 4; i++) pockets.push([(P() - 0.5) * 1.1, (P() - 0.5) * bw * 1.2, 0.025 + 0.03 * P()]);
  const bend = (u) => (fbm(u * 2 + ox, 3.1, 2) - 0.5) * 0.07 + arch * u * u;
  const rift = (u, dv, wv) => {
    const r1 = Math.exp(-((dv - wv * 0.15) ** 2) / (wv * wv * 0.07)) * smooth(0.38, 0.6, fbm(u * 3.5 + 9, dv * 6 + ox, 4));
    const r2 = Math.exp(-((dv + wv * 0.45) ** 2) / (wv * wv * 0.03)) * smooth(0.45, 0.62, fbm(u * 5 - 4, dv * 8 - ox, 3));
    return clamp(r1 + 0.7 * r2);
  };
  const water = mixc(pal.c[0], [0, 0, 0], 0.7);
  const skyAt = (x, y) => {
    const u = (x - bx) * ca + (y - by) * sa, v = -(x - bx) * sa + (y - by) * ca;
    const dv = v - bend(u);
    const bulge = 0.6 + 0.55 * Math.exp(-((u - u0) ** 2) / 0.05);
    const wv = bw * (0.85 + 0.4 * Math.exp(-((u - u0) ** 2) / 0.05));
    const cloud = 0.7 + 0.6 * fbm(u * 4 + ox, dv * 7 + oy, 4);
    const band = Math.exp(-(dv * dv) / (wv * wv)) * cloud * bulge;
    const halo = Math.exp(-(dv * dv) / (wv * wv * 7)) * 0.22 * bulge;
    const dust = rift(u, dv, wv); // dust rifts: lanes broken into clouds, with clean edges
    let nb = 0;
    for (const [pu, pv, pr] of pockets) {
      const q = ((u - pu) ** 2 + (dv - pv) ** 2) / (pr * pr);
      if (q < 9) nb += Math.exp(-q) * (0.6 + 0.6 * fbm(x * 18 + pu * 9, y * 18, 2));
    }
    const b = band * (1 - 0.88 * dust);
    const bg = mixc(sky0, sky1, clamp(ground ? y / hy : 0.3 + 0.4 * y));
    const c = mixc(mid, core, clamp(band * 0.9 - 0.2));
    const k = 0.62 * b, n2 = nb * 0.55 * (1 - dust);
    const ag = ground ? Math.exp(-((hy - y) ** 2) / 0.003) * 0.22 : 0;
    return [0, 1, 2].map((q) => bg[q] + c[q] * k + rim[q] * halo + neb[q] * n2 + air[q] * ag);
  };
  pixelPass(ctx, N, (d, R) => {
    for (let j = 0; j < R; j++) for (let i = 0; i < R; i++) {
      const x = (i + 0.5) / R, y = (j + 0.5) / R;
      let c;
      if (sea && y > hy) {
        // calm water: the sky mirrored, broken by long low ripples, dimming towards us
        const dd = y - hy;
        const rip = Math.sin(dd * 140 / (0.3 + dd) + fbm(x * 5 + ox, dd * 30, 2) * 6) * 0.004 * (0.3 + dd * 4);
        const r = skyAt(x + rip * 0.5, hy - dd - rip);
        const f = 0.55 * (1 - 0.55 * dd / (1 - hy));
        c = [water[0] + r[0] * f, water[1] + r[1] * f, water[2] + r[2] * f];
      } else c = skyAt(x, y);
      const o = (j * R + i) * 4;
      d[o] = c[0]; d[o + 1] = c[1]; d[o + 2] = c[2]; d[o + 3] = 255;
    }
  }, 0.5, 128);
  // the stars: most packed into the band, thinning out with distance from it
  const R = rng(S.seed ^ 0x3117);
  const A = accum(Math.max(160, Math.min(N, 720)));
  for (let i = 0; i < 3000; i++) {
    let x, y;
    if (R() < 0.7) {
      const u = (R() - 0.5) * 1.9, v = (R() + R() + R() + R() - 2) * bw * 0.75;
      const wv = bw * (0.85 + 0.4 * Math.exp(-((u - u0) ** 2) / 0.05));
      if (R() < rift(u, v, wv) * 0.9) continue; // the rifts hide the stars behind them
      x = bx + u * ca - (v + bend(u)) * sa; y = by + u * sa + (v + bend(u)) * ca;
    } else { x = R(); y = R(); }
    if (x < 0 || x > 1 || y < 0 || y > hy) continue;
    const m = Math.pow(R(), 7); // few bright, many faint
    const col = R() < 0.12 ? mixc(pal.acc, [255, 255, 255], 0.3) : R() < 0.5 ? mixc(pal.c[4], [255, 255, 255], 0.4) : [255, 250, 245];
    A.splat(x, y, col, 0.7 + 5 * m);
  }
  drawAccum(ctx, N, A, 0.4, 0.3);
  // a handful of bright stars with halos
  const F = rng(S.seed ^ 0x51a7);
  for (let i = 0; i < 6; i++) {
    const x = F(), y = F() * Math.min(1, hy - 0.04);
    glow(ctx, x, y, 0.012 + 0.014 * F(), [255, 250, 240], 0.6, 'lighter');
  }
  if (ground && !sea) {
    const dark = mixc(pal.c[0], [0, 0, 0], 0.82), far = mixLab(dark, mixLab(sky1, air, 0.3), 0.5);
    const fill = (col, hAt) => {
      ctx.fillStyle = rgba(col);
      ctx.beginPath(); ctx.moveTo(-0.01, 1.01);
      for (let k = 0; k <= 400; k++) { const x = k / 400; ctx.lineTo(x, hy - hAt(x)); }
      ctx.lineTo(1.01, 1.01); ctx.closePath(); ctx.fill();
    };
    if (land === 'ridge') {
      // a paler far range behind a sharp dark ridge
      fill(far, (x) => 0.04 + 0.13 * Math.pow(ridged(x * 2.2 + ox + 7, 1.3, 4), 1.8));
      fill(dark, (x) => 0.005 + 0.07 * Math.pow(ridged(x * 1.6 + ox, 4.1, 5), 2.2));
    } else {
      // a low hill with a line of conifers along it
      const T = rng(S.seed ^ 0x7ee5), trees = [];
      for (let i = 0; i < 90; i++) trees.push([T(), 0.012 + 0.03 * Math.pow(T(), 1.5)]);
      const hill = (x) => 0.012 + 0.03 * fbm(x * 1.8 + ox, 2.2, 3);
      fill(dark, (x) => {
        let h = hill(x);
        for (const [tx, th] of trees) {
          const dx = Math.abs(x - tx), tw = th * 0.32;
          if (dx < tw) h = Math.max(h, hill(tx) + th * (1 - dx / tw));
        }
        return h;
      });
    }
  }
  bloom(ctx, N, 0.35);
}

export default { name: 'milkyway', ground: 'dark', comps: ['diagonal', 'bleed', 'horizon'], avoid: ['paper', 'print'], draw };
