// dither: an old screen's few colours. The picture is read on a coarse grid (a fixed number of
// cells across, whatever the size), each cell moved to one of six to eight palette colours with
// ordered (Bayer 4x4) dithering, then shown as crisp square pixels.
import { BAYER4, clamp, mix, oklab } from '../kit.js';
import { shrink, device } from './_g6.js';

function apply(ctx, N, S, amt) {
  const { pal, light } = S;
  const G = Math.round(96 - 40 * amt); // cells across
  const base = light ? [pal.ink, pal.c[1], pal.c[2], pal.c[3], pal.paper, pal.acc, pal.acc2] : [pal.c[0], pal.c[1], pal.c[2], pal.c[3], pal.c[4], pal.acc, pal.acc2];
  const cols = base.slice(0, 6 + (amt > 0.6 ? 1 : 0));
  const labs = cols.map(oklab);
  const { canvas, ctx: x, data } = shrink(ctx, N, G);
  const img = x.createImageData(G, G), o2 = img.data;
  const spread = 0.09; // in OKLab lightness
  for (let j = 0; j < G; j++) for (let i = 0; i < G; i++) {
    const o = (j * G + i) * 4;
    const lab = oklab([data[o], data[o + 1], data[o + 2]]);
    const t = (BAYER4[(j & 3) * 4 + (i & 3)] - 0.5) * spread;
    const L = lab[0] + t, a = lab[1] * (1 + t * 2), b = lab[2] * (1 + t * 2);
    let best = 0, bd = Infinity;
    for (let c = 0; c < labs.length; c++) {
      const dl = (L - labs[c][0]) * 1.4, da = a - labs[c][1], db = b - labs[c][2];
      const dd = dl * dl + da * da + db * db;
      if (dd < bd) { bd = dd; best = c; }
    }
    const c = cols[best];
    o2[o] = c[0]; o2[o + 1] = c[1]; o2[o + 2] = c[2]; o2[o + 3] = 255;
  }
  x.putImageData(img, 0, 0);
  device(ctx, () => {
    ctx.imageSmoothingEnabled = false;
    ctx.globalAlpha = clamp(0.75 + 0.3 * amt);
    ctx.drawImage(canvas, 0, 0, N, N);
    ctx.imageSmoothingEnabled = true;
  });
}

export default { name: 'dither', on: 'any', apply };
