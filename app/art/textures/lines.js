// lines: a line screen, like an engraving or a banknote. The picture is rebuilt as parallel lines
// (a fixed number across) whose width follows the tone, and which bend a little with the picture's
// own brightness, so flat areas stay straight and edges ripple (a moire feel). Ink lines on paper
// for light covers; lit lines on black for dark ones, coloured by the picture.
import { clamp, mix, blurred } from '../kit.js';
import { grab, put, snapshot } from './_g6.js';

function apply(ctx, N, S, amt) {
  const { pal, light } = S;
  const R = S.rnd;
  const soft = blurred(snapshot(ctx, N), N, 0.01);
  const sd = soft.getContext('2d').getImageData(0, 0, N, N).data;
  const img = grab(ctx, N), d = img.data;
  const src = new Uint8ClampedArray(d);
  const count = Math.round(78 - 22 * amt); // lines across
  const a = (R() < 0.5 ? 1 : -1) * (0.3 + 0.5 * R()) + (R() < 0.3 ? Math.PI / 2 : 0);
  const ca = Math.cos(a), sa = Math.sin(a);
  const bend = 0.5 + 0.9 * amt; // how far a line moves with the tone, in line spacings
  const aa = Math.max(0.04, count / N); // edge softness in line units
  const blend = (0.6 + 0.4 * amt) * clamp((N / count - 0.9) / 1.6); // fades out where lines would be under a pixel
  const ink = light ? pal.ink : null, paper = light ? pal.paper : [0, 0, 0];
  for (let j = 0; j < N; j++) {
    const y = (j + 0.5) / N;
    for (let i = 0; i < N; i++) {
      const o = (j * N + i) * 4, x = (i + 0.5) / N;
      const Ls = (0.2126 * sd[o] + 0.7152 * sd[o + 1] + 0.0722 * sd[o + 2]) / 255;
      const L = (0.2126 * src[o] + 0.7152 * src[o + 1] + 0.0722 * src[o + 2]) / 255;
      const v = (x * ca + y * sa) * count + Ls * bend;
      const dist = Math.abs(v - Math.floor(v) - 0.5); // 0 mid line, 0.5 between
      // line half width: dark tones (light covers) or bright tones (dark covers) give thick lines
      const tone = light ? 1 - L : L;
      const hw = 0.04 + 0.44 * Math.sqrt(clamp(tone));
      const cov = clamp((hw - dist) / aa + 0.5);
      let r, g, b;
      if (light) {
        // ink takes the picture's own colour, darkened; the paper keeps a little of it too
        const ir = mix(ink[0], src[o] * 0.55, 0.6), ig = mix(ink[1], src[o + 1] * 0.55, 0.6), ib = mix(ink[2], src[o + 2] * 0.55, 0.6);
        const pr = mix(paper[0], src[o], 0.35), pg = mix(paper[1], src[o + 1], 0.35), pb = mix(paper[2], src[o + 2], 0.35);
        r = mix(pr, ir, cov); g = mix(pg, ig, cov); b = mix(pb, ib, cov);
      }
      else { const k = cov * (1.15 + 0.3 * (1 - L)); r = src[o] * k; g = src[o + 1] * k; b = src[o + 2] * k; }
      d[o] = mix(src[o], r, blend); d[o + 1] = mix(src[o + 1], g, blend); d[o + 2] = mix(src[o + 2], b, blend);
    }
  }
  put(ctx, img);
}

export default { name: 'lines', on: 'any', apply };
