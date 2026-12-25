// aurora: folded curtains of light over a night sky. Each curtain hangs from a wavy lower edge
// (bright, sharp) and fades upwards in fine vertical rays; a horizon of still water mirrors it,
// or dark hills cut it. Calm songs get one wide soft curtain, busy ones several folded ones.
import { clamp, mix, smooth, sig, fbm, perlin, pixelPass, mixc, fillGrad, bloom, TAU } from '../kit.js';
import { stars } from './_g4.js';

function draw(ctx, N, S) {
  const { z, V, pal, comp, rnd } = S;
  const kind = comp.kind;
  const hasGround = kind === 'horizon' || kind === 'thirds' || kind === 'centre' || kind === 'framed';
  const hy = kind === 'horizon' ? clamp(comp.horizon + 0.12, 0.6, 0.8) : kind === 'thirds' ? 0.7 : kind === 'centre' ? 0.76 : 1.2;
  const water = hasGround && (V.calm + V.dreamy > 0.6 ? rnd() < 0.7 : rnd() < 0.35);
  const n = 1 + Math.round(clamp(0.6 + V.E * 1.5 + V.chaos * 1.2 + rnd() * 0.8, 1, 3)) - 1 + (kind === 'bleed' ? 1 : 0);
  const sharpRays = 18 + 40 * clamp(V.aggr * 0.8 + V.E * 0.5);
  const c0 = pal.c[0], skyTop = mixc(pal.c[0], [0, 0, 0], 0.4), skyLow = mixc(pal.c[1], pal.c[0], 0.35);
  const curtains = [];
  for (let i = 0; i < n; i++) {
    curtains.push({
      base: (kind === 'bleed' ? 0.55 : hy - 0.12) - i * (0.1 + 0.05 * rnd()) + 0.04 * z[i + 2],
      amp: 0.08 + 0.1 * rnd(), f: 0.5 + 1.1 * rnd(), ox: rnd() * 40, height: 0.25 + 0.25 * rnd() + 0.15 * V.calm,
      cx: i === 0 ? comp.x + (rnd() - 0.5) * 0.3 : rnd(), w: (i === 0 ? 0.45 : 0.25) + 0.3 * rnd(), tilt: (rnd() - 0.5) * 0.35,
      lo: i % 2 ? pal.acc : pal.c[3], hi: i % 2 ? pal.c[2] : mixc(pal.acc2, pal.c[2], 0.5), k: 1 - i * 0.22,
      fold: 0.03 + 0.04 * rnd(),
    });
  }
  fillGrad(ctx, [[0, skyTop], [Math.min(1, hy), skyLow], [1, c0]]);
  stars(ctx, N, S, 200, 0, Math.min(1, hy), 3);
  // the light: pixel math, additive over the sky
  const back = ctx.getImageData(0, 0, N, N).data;
  pixelPass(ctx, N, (d, R) => {
    const top = Math.min(R, Math.round(hy * R));
    const L = new Float32Array(R * R * 3);
    for (const c of curtains) {
      for (let i = 0; i < R; i++) {
        const x = (i + 0.5) / R;
        // the folded lower edge and the position along it (rays follow the folds)
        const fx = x + c.fold * Math.sin(x * 9 + c.ox) ;
        const edge = c.base + c.amp * (fbm(fx * c.f + c.ox, 1.3, 3) - 0.5) * 2.4 + c.tilt * (x - c.cx);
        const env = Math.exp(-Math.pow(Math.abs(x - c.cx) / c.w, 3));
        if (env < 0.01) continue;
        const ray = 0.55 + 0.45 * perlin(fx * sharpRays + c.ox, 0.5);
        const bright = 0.6 + 0.4 * fbm(fx * 2.2 + c.ox * 2, 7.1, 2);
        for (let j = 0; j < top; j++) {
          const y = (j + 0.5) / R;
          const u = edge - y; // above the edge: positive
          if (u < -0.03) continue;
          const below = smooth(-0.025, 0.0, u);
          const fade = Math.exp(-Math.max(0, u) / (c.height * 0.45));
          const t = clamp(u / c.height);
          let I = below * fade * ray * bright * c.k * 1.35 * env;
          I *= 1 + 1.2 * Math.exp(-Math.max(0, u) / 0.012); // the bright lower hem
          I *= 0.6 + 0.4 * perlin(fx * 6 + c.ox, y * 3);
          const col = mixc(c.lo, c.hi, Math.pow(t, 0.7));
          const o = (j * R + i) * 3;
          L[o] += col[0] * I; L[o + 1] += col[1] * I; L[o + 2] += col[2] * I;
        }
      }
    }
    for (let j = 0; j < R; j++) for (let i = 0; i < R; i++) {
      const bx = Math.min(N - 1, ((i + 0.5) / R) * N | 0), by = Math.min(N - 1, ((j + 0.5) / R) * N | 0);
      const bo = (by * N + bx) * 4, o = (j * R + i) * 4;
      let r = back[bo], g = back[bo + 1], b = back[bo + 2];
      if (j < top) {
        const k = (j * R + i) * 3;
        r += L[k]; g += L[k + 1]; b += L[k + 2];
      } else if (water) {
        // mirrored sky with ripples, darker
        const y = (j + 0.5) / R, depth = (y - hy) / (1 - hy);
        const off = perlin(i / R * 3, y * 40) * 0.012 * (0.3 + depth);
        const mj = Math.round(2 * top - j - 1 + perlin(i / R * 8, y * 60) * 2 * depth);
        const mi = clamp(Math.round(i + off * R), 0, R - 1);
        if (mj >= 0 && mj < top) {
          const k = (mj * R + mi) * 3, mbx = Math.min(N - 1, ((mi + 0.5) / R) * N | 0), mby = Math.min(N - 1, ((mj + 0.5) / R) * N | 0);
          const mb = (mby * N + mbx) * 4, f = 0.55 * (1 - depth * 0.6);
          r = mix(c0[0] * 0.6, back[mb] + L[k], f); g = mix(c0[1] * 0.6, back[mb + 1] + L[k + 1], f); b = mix(c0[2] * 0.6, back[mb + 2] + L[k + 2], f);
        } else { r = c0[0] * 0.6; g = c0[1] * 0.6; b = c0[2] * 0.6; }
      } else {
        // land: dark hills with a faint lit rim
        r = c0[0] * 0.5; g = c0[1] * 0.5; b = c0[2] * 0.5;
      }
      d[o] = r; d[o + 1] = g; d[o + 2] = b; d[o + 3] = 255;
    }
  }, 0.5, 128);
  if (hasGround && !water) {
    // hills against the light
    ctx.fillStyle = `rgb(${c0.map((v) => Math.round(v * 0.45)).join(',')})`;
    ctx.beginPath();
    ctx.moveTo(0, 1.01);
    for (let k = 0; k <= 80; k++) {
      const x = k / 80;
      ctx.lineTo(x, hy - 0.06 * fbm(x * 3 + z[5] * 3, 2.2, 4) - 0.02);
    }
    ctx.lineTo(1, 1.01);
    ctx.fill();
  }
  if (water) {
    ctx.fillStyle = `rgba(${pal.c[3].map(Math.round).join(',')},0.35)`;
    ctx.fillRect(0, hy - 0.0015, 1, 0.003);
  }
  bloom(ctx, N, 0.35 + 0.2 * V.dreamy);
}

export default { name: 'aurora', ground: 'dark', comps: ['horizon', 'centre', 'thirds', 'bleed', 'framed'], avoid: ['paper', 'print'], draw };
