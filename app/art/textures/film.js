// film: a photographic print of the cover. Lifted, slightly warm blacks; halation (a red orange
// bloom around the highlights, as light scatters back through the film base); a soft light leak
// from one edge; and film grain coarser than the finish grain, strongest in the mid tones.
import { canvasOf, clamp, rgba } from '../kit.js';
import { grab, put, cellNoise, device } from './_g6.js';

function apply(ctx, N, S, amt) {
  const R = S.rnd;
  device(ctx, () => {
    // Halation: the bright parts, small, tinted red orange, blurred, added back.
    const s = 48;
    const [c, x] = canvasOf(s, true);
    x.imageSmoothingQuality = 'high';
    x.drawImage(ctx.canvas, 0, 0, s, s);
    const im = x.getImageData(0, 0, s, s), d = im.data;
    for (let o = 0; o < d.length; o += 4) {
      const L = (0.2126 * d[o] + 0.7152 * d[o + 1] + 0.0722 * d[o + 2]) / 255;
      const h = clamp((L - 0.55) / 0.45);
      d[o] = 255 * h; d[o + 1] = 70 * h; d[o + 2] = 25 * h;
    }
    x.putImageData(im, 0, 0);
    const [b, bx] = canvasOf(12);
    bx.imageSmoothingQuality = 'high';
    bx.drawImage(c, 0, 0, 12, 12);
    ctx.globalCompositeOperation = 'lighter';
    ctx.imageSmoothingQuality = 'high';
    ctx.globalAlpha = 0.25 + 0.3 * amt;
    ctx.drawImage(c, 0, 0, N, N);
    ctx.globalAlpha = 0.35 + 0.4 * amt;
    ctx.drawImage(b, 0, 0, N, N);
    // A light leak from one edge, warm, screened over.
    const side = Math.floor(R() * 4), at = 0.2 + 0.6 * R();
    const lx = side === 0 ? 0 : side === 1 ? N : at * N, ly = side === 2 ? 0 : side === 3 ? N : at * N;
    const g = ctx.createRadialGradient(lx, ly, 0, lx, ly, N * (0.55 + 0.25 * R()));
    g.addColorStop(0, rgba([255, 120, 50], 0.55 * amt));
    g.addColorStop(0.45, rgba([255, 80, 40], 0.2 * amt));
    g.addColorStop(1, rgba([255, 60, 40], 0));
    ctx.globalCompositeOperation = 'screen';
    ctx.globalAlpha = 1;
    ctx.fillStyle = g;
    ctx.fillRect(0, 0, N, N);
    ctx.globalCompositeOperation = 'source-over';
  });
  // Faded, warm blacks and grain (in cover units: 220 grains across, averaged on small covers).
  const img = grab(ctx, N), d = img.data;
  const lift = 22 * amt, cells = 220, fine = Math.min(1, N / cells), amp = 34 * amt * Math.sqrt(fine);
  const seed = S.seed | 0;
  for (let j = 0; j < N; j++) {
    const y = (j + 0.5) / N;
    for (let i = 0; i < N; i++) {
      const o = (j * N + i) * 4;
      let r = d[o], g = d[o + 1], b = d[o + 2];
      r = lift * 1.1 + r * (1 - lift / 255); g = lift + g * (1 - lift / 255); b = lift * 0.85 + b * (1 - lift / 255);
      const L = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255;
      const n = (cellNoise((i + 0.5) / N, y, cells, seed) - 0.5) * amp * (0.35 + 2.6 * L * (1 - L));
      d[o] = r + n; d[o + 1] = g + n; d[o + 2] = b + n * 1.1;
    }
  }
  put(ctx, img);
}

export default { name: 'film', on: 'any', apply };
