// Glass: a pane between us and the picture. By seed one of three:
//   fluted  vertical ribs, each refracting its own strip of the picture mirrored and shifted,
//           with a fine highlight line on the lit side of every rib
//   frosted a band or panel of frosted glass: the picture behind it strongly blurred and lifted,
//           a crisp edge with a thin bright line
//   blocks  a grid of square glass blocks, each a lens that magnifies its cell, with soft bevels
import { clamp, smooth, rgba, canvasOf } from '../kit.js';
import { snap, blurSmall, over, rgbAt, lightDir, PIXEL, PRINT, PAPER, LINEWORK } from './_optics.js';

/** An N x 1 strip (one value per column) stretched over the frame. */
function strip(ctx, N, fn, op) {
  const [c, x] = canvasOf(N, false, 1);
  const img = x.createImageData(N, 1), d = img.data;
  for (let i = 0; i < N; i++) { const [r, g, b, a] = fn((i + 0.5) / N); d[i * 4] = r; d[i * 4 + 1] = g; d[i * 4 + 2] = b; d[i * 4 + 3] = clamp(a) * 255 + 0.5; }
  x.putImageData(img, 0, 0);
  ctx.save();
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.imageSmoothingEnabled = false;
  ctx.globalCompositeOperation = op;
  ctx.drawImage(c, 0, 0, N, 1, 0, 0, N, N);
  ctx.restore();
  return c;
}

function fluted(ctx, N, S, amount) {
  const R = S.rnd;
  const F = 7 + 2 * Math.floor(R() * 5); // 7..15 ribs across
  const w = 1 / F, mag = 0.7 + 0.5 * amount, shift = (R() - 0.5) * 0.6 * w;
  const lit = lightDir(S)[0] < 0 ? -1 : 1;
  const tOf = (u) => { const v = u / w, k = Math.floor(v); return [k, 2 * (v - k) - 1]; };
  // each column reads one (fractional) column of the picture
  const src = ctx.getImageData(0, 0, N, N), d = src.data;
  const img = ctx.createImageData(N, N), o = img.data;
  for (let x = 0; x < N; x++) {
    const [k, t] = tOf((x + 0.5) / N);
    let sx = ((k + 0.5) * w - (t + 0.3 * t * t * t) * 0.5 * w * mag + shift) * N - 0.5;
    sx = sx < 0 ? 0 : sx > N - 1.001 ? N - 1.001 : sx;
    const i0 = sx | 0, u = sx - i0;
    for (let y = 0, a = i0 * 4, b = x * 4; y < N; y++, a += N * 4, b += N * 4) {
      o[b] = d[a] + (d[a + 4] - d[a]) * u + 0.5; o[b + 1] = d[a + 1] + (d[a + 5] - d[a + 1]) * u + 0.5;
      o[b + 2] = d[a + 2] + (d[a + 6] - d[a + 2]) * u + 0.5; o[b + 3] = 255;
    }
  }
  ctx.putImageData(img, 0, 0);
  // the rib bends hardest at its edges: blur there
  const soft = blurSmall(ctx.canvas, N, 0.0025 + 0.002 * amount);
  const [lc, lx] = canvasOf(N);
  lx.imageSmoothingQuality = 'high';
  lx.drawImage(soft, 0, 0, N, N);
  lx.globalCompositeOperation = 'destination-in';
  strip(lx, N, (u) => [255, 255, 255, smooth(0.5, 1, Math.abs(tOf(u)[1])) * 0.75], 'destination-in');
  ctx.save(); ctx.setTransform(1, 0, 0, 1, 0, 0); ctx.drawImage(lc, 0, 0); ctx.restore();
  // shade toward the far edge of each rib, a fine highlight line on its lit side, a broad sheen
  strip(ctx, N, (u) => { const t = tOf(u)[1]; return [0, 0, 0, 0.12 * smooth(0.7, 1, Math.abs(t)) * (t * lit < 0 ? 1 : 0.35)]; }, 'source-over');
  const px = 1 / (N * w) * 2; // one pixel in rib units
  const hw = Math.max(0.05, px * 0.9);
  strip(ctx, N, (u) => {
    const t = tOf(u)[1];
    const line = Math.exp(-(((t - 0.74 * lit) / hw) ** 2)) * Math.min(1, (hw / px) * 0.8);
    const sheen = Math.exp(-(((t - 0.15 * lit) / 0.5) ** 2)) * 0.25;
    return [255, 255, 255, line * (0.22 + 0.2 * amount) + sheen * (0.1 + 0.1 * amount)];
  }, 'screen');
}

function frosted(ctx, N, S, amount) {
  const R = S.rnd, c = S.comp || {};
  const sym = c.kind === 'symmetric';
  // the pane: a vertical band, a horizontal band, or a panel bleeding off two sides
  const r = R();
  let x0, x1, y0, y1;
  if (r < 0.4 || sym) {
    const w = 0.3 + 0.18 * R();
    if (sym) x0 = 0.5 - w / 2;
    else x0 = R() < 0.5 ? 0.08 + 0.2 * R() : 1 - w - 0.08 - 0.2 * R();
    x1 = x0 + w; y0 = -1; y1 = 2;
    if (!sym && R() < 0.35) { if (x0 < 0.5) { x0 = -1; x1 = w + 0.1; } else { x1 = 2; x0 = 1 - w - 0.1; } }
  } else if (r < 0.7) {
    const h = 0.28 + 0.16 * R();
    y0 = R() < 0.5 ? 1 - h : 0.1 + 0.15 * R(); y1 = y0 + h; x0 = -1; x1 = 2;
    if (y1 > 0.97) y1 = 2;
  } else {
    const w = 0.45 + 0.2 * R(), h = 0.45 + 0.2 * R(), right = R() < 0.5, low = R() < 0.6;
    x0 = right ? 1 - w : -1; x1 = right ? 2 : w; y0 = low ? 1 - h : -1; y1 = low ? 2 : h;
  }
  const blur = blurSmall(ctx.canvas, N, 0.02 + 0.02 * amount);
  const lift = S.light ? S.pal.paper : S.pal.c[4];
  const la = S.light ? 0.2 + 0.1 * amount : 0.08 + 0.07 * amount;
  const [lx, ly] = lightDir(S);
  ctx.save();
  ctx.setTransform(N, 0, 0, N, 0, 0);
  ctx.beginPath(); ctx.rect(x0, y0, x1 - x0, y1 - y0); ctx.save(); ctx.clip();
  ctx.imageSmoothingQuality = 'high';
  ctx.drawImage(blur, 0, 0, 1, 1);
  ctx.fillStyle = rgba(lift, la); ctx.fillRect(0, 0, 1, 1);
  ctx.restore();
  // the edges that sit inside the frame: a fine bright line where they face the light, a dark hairline where not
  const lw = Math.max(1, N / 420) / N;
  const edges = [[x0, 0, x0, 1, -1, 0], [x1, 0, x1, 1, 1, 0], [0, y0, 1, y0, 0, -1], [0, y1, 1, y1, 0, 1]];
  for (const [ax, ay, bx, by, nx, ny] of edges) {
    if ((nx && (ax <= 0 || ax >= 1)) || (ny && (ay <= 0 || ay >= 1))) continue;
    const x = clamp(ax, 0, 1), y = clamp(ay, 0, 1);
    const ex = nx ? x : 0, ey = ny ? y : 0, fx = nx ? x : 1, fy = ny ? y : 1;
    // keep the line inside the pane's span along the other axis
    const sx0 = nx ? ex : clamp(x0, 0, 1), sx1 = nx ? fx : clamp(x1, 0, 1), sy0 = ny ? ey : clamp(y0, 0, 1), sy1 = ny ? fy : clamp(y1, 0, 1);
    const facing = -(nx * lx + ny * ly);
    ctx.lineWidth = lw;
    ctx.strokeStyle = facing > -0.2 ? `rgba(255,255,255,${0.35 + 0.3 * Math.max(0, facing)})` : 'rgba(0,0,0,0.25)';
    ctx.globalCompositeOperation = facing > -0.2 ? 'screen' : 'source-over';
    ctx.beginPath();
    ctx.moveTo(sx0 - nx * lw * 0.7, sy0 - ny * lw * 0.7); ctx.lineTo(sx1 - nx * lw * 0.7, sy1 - ny * lw * 0.7);
    ctx.stroke();
  }
  ctx.restore();
}

function blocks(ctx, N, S, amount, pixel) {
  const R = S.rnd;
  const n = pixel ? 3 + Math.floor(R() * 2) : 3 + Math.floor(R() * 4); // 3..6 across
  const w = 1 / n, mag = 0.5 + 0.12 * (1 - amount);
  const src = ctx.getImageData(0, 0, N, N), d = src.data;
  const img = ctx.createImageData(N, N), o = img.data, t = [0, 0, 0];
  for (let y = 0, i = 0; y < N; y++) {
    const py = (y + 0.5) / N, cj = Math.floor(py / w), v = (py / w - cj) * 2 - 1;
    for (let x = 0; x < N; x++, i += 4) {
      const px = (x + 0.5) / N, ci = Math.floor(px / w), u = (px / w - ci) * 2 - 1;
      const r2 = u * u + v * v, m = mag + 0.16 * r2 * r2 + 0.18 * r2; // a soft convex lens
      rgbAt(d, N, ((ci + 0.5) * w + u * 0.5 * w * m) * N - 0.5, ((cj + 0.5) * w + v * 0.5 * w * m) * N - 0.5, t, 0);
      o[i] = t[0] + 0.5; o[i + 1] = t[1] + 0.5; o[i + 2] = t[2] + 0.5; o[i + 3] = 255;
    }
  }
  ctx.putImageData(img, 0, 0);
  if (!pixel) over(ctx, N, blurSmall(ctx.canvas, N, 0.003), { alpha: 0.3 });
  // bevels: each block's rim catches or loses the light (no mortar lines: the bevels draw the grid)
  const [lx, ly] = lightDir(S);
  const bev = 0.16 * w * 0.5, k = 0.16 + 0.1 * amount;
  ctx.save();
  ctx.setTransform(N, 0, 0, N, 0, 0);
  for (let j = 0; j < n; j++) for (let i = 0; i < n; i++) {
    const X = i * w, Y = j * w;
    const sides = [
      [-1, 0, [X, Y, X + bev, Y + bev, X + bev, Y + w - bev, X, Y + w], X, 0, X + bev, 0],
      [1, 0, [X + w, Y, X + w - bev, Y + bev, X + w - bev, Y + w - bev, X + w, Y + w], X + w, 0, X + w - bev, 0],
      [0, -1, [X, Y, X + bev, Y + bev, X + w - bev, Y + bev, X + w, Y], 0, Y, 0, Y + bev],
      [0, 1, [X, Y + w, X + bev, Y + w - bev, X + w - bev, Y + w - bev, X + w, Y + w], 0, Y + w, 0, Y + w - bev],
    ];
    for (const [nx, ny, P, gx0, gy0, gx1, gy1] of sides) {
      const f = -(nx * lx + ny * ly), a = Math.abs(f) * k;
      if (a < 0.01) continue;
      const col = f > 0 ? '255,255,255' : '0,0,0';
      const g = ctx.createLinearGradient(nx ? gx0 : X, ny ? gy0 : Y, nx ? gx1 : X, ny ? gy1 : Y);
      g.addColorStop(0, `rgba(${col},${a})`); g.addColorStop(1, `rgba(${col},0)`);
      ctx.fillStyle = g;
      ctx.globalCompositeOperation = f > 0 ? 'screen' : 'source-over';
      ctx.beginPath(); ctx.moveTo(P[0], P[1]); for (let q = 2; q < 8; q += 2) ctx.lineTo(P[q], P[q + 1]); ctx.closePath(); ctx.fill();
    }
  }
  ctx.restore();
}

function apply(ctx, N, S, amount) {
  const fam = S.plan && S.plan.family, pixel = PIXEL.has(fam);
  const r = S.rnd();
  if (pixel || (r < 0.12 && !PAPER.has(fam))) blocks(ctx, N, S, amount, pixel);
  else if (r < 0.58 || LINEWORK.has(fam)) fluted(ctx, N, S, amount); // frosted line work is a grey slab
  else frosted(ctx, N, S, amount);
}

export default {
  name: 'glass',
  on: 'any',
  vibe: { lux: 0.7, calm: 0.4, dreamy: 0.4, digital: 0.2, urban: 0.2, prior: 0.04 },
  // print and paper stay as they are; pixel art only gets the glass blocks
  fits: (info) => !PRINT.has(info.family) && !PAPER.has(info.family),
  apply,
};
