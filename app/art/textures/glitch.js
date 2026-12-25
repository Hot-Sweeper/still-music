// glitch: a broken signal. Horizontal slices slip sideways, a few carry their red and blue apart,
// one strip of rows is smeared down over a block (a stuck buffer), and a few macroblocks fall to
// coarse squares. Fragmented, never destroyed: most of the picture stays where it was.
import { clamp } from '../kit.js';
import { grab, put, snapshot, device } from './_g6.js';

function apply(ctx, N, S, amt) {
  const R = S.rnd;
  const src = snapshot(ctx, N);
  // Slices in cover units: their places and shifts do not depend on the size.
  const n = 3 + Math.round(3 * amt), slices = []; // gentle: the picture stays readable
  for (let s = 0; s < n; s++) {
    const y = R(), h = 0.008 + 0.07 * Math.pow(R(), 2), dx = (R() - 0.5) * (0.02 + 0.06 * amt);
    slices.push({ y, h, dx, split: R() < 0.5 ? (0.003 + 0.006 * amt) * (R() < 0.5 ? -1 : 1) : 0 });
  }
  device(ctx, () => {
    for (const s of slices) {
      const y0 = Math.round(s.y * N), h = Math.max(1, Math.round(s.h * N)), dx = Math.round(s.dx * N);
      ctx.drawImage(src, 0, y0, N, h, dx, y0, N, h);
      if (dx > 0) ctx.drawImage(src, N - dx, y0, dx, h, 0, y0, dx, h); // wrap around
      else if (dx < 0) ctx.drawImage(src, 0, y0, -dx, h, N + dx, y0, -dx, h);
    }
    // A stuck strip: one row stretched down over a block.
    if (R() < 0.3 + 0.2 * amt) {
      const x0 = R() * 0.6, w = 0.2 + 0.25 * R(), y0 = R() * 0.7, h = 0.02 + 0.05 * amt * R();
      ctx.drawImage(src, Math.round(x0 * N), Math.round(y0 * N), Math.max(1, Math.round(w * N)), 1, Math.round(x0 * N), Math.round(y0 * N), Math.round(w * N), Math.round(h * N));
    }
    // Macroblocks: a few squares at a coarse resolution.
    const blocks = Math.round(2 * amt);
    ctx.imageSmoothingEnabled = false;
    for (let b = 0; b < blocks; b++) {
      const bs = 0.06 + 0.1 * R(), bx = Math.floor(R() * (1 - bs) * 16) / 16, by = Math.floor(R() * (1 - bs) * 16) / 16;
      const cells = 4 + Math.floor(R() * 4);
      const sx = Math.round(bx * N), sy = Math.round(by * N), sz = Math.max(2, Math.round(bs * N));
      const tiny = new OffscreenCanvas(cells, cells), tx = tiny.getContext('2d');
      tx.imageSmoothingQuality = 'high';
      tx.drawImage(src, sx, sy, sz, sz, 0, 0, cells, cells);
      ctx.drawImage(tiny, 0, 0, cells, cells, sx + Math.round((R() - 0.5) * 0.03 * N), sy, sz, sz);
    }
    ctx.imageSmoothingEnabled = true;
  });
  // Channel splits inside the split slices.
  const img = grab(ctx, N), d = img.data, cur = new Uint8ClampedArray(d);
  for (const s of slices) {
    if (!s.split) continue;
    const y0 = clamp(Math.round(s.y * N), 0, N), y1 = clamp(Math.round((s.y + s.h * 1.6) * N), 0, N), sh = Math.round(s.split * N);
    for (let j = y0; j < y1; j++) for (let i = 0; i < N; i++) {
      const o = (j * N + i) * 4;
      const ir = clamp(i - sh, 0, N - 1), ib = clamp(i + sh, 0, N - 1);
      d[o] = cur[(j * N + ir) * 4];
      d[o + 2] = cur[(j * N + ib) * 4 + 2];
    }
  }
  put(ctx, img);
}

export default { name: 'glitch', on: 'any', apply };
