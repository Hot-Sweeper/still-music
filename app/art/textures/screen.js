// screen: a halftone screen. The picture is rebuilt as rotated dot screens, one per process ink at
// its classic angle (cyan 15, magenta 75, yellow 0, black 45 degrees) printed on paper, or on a
// dark cover one screen of light dots on black, each dot the picture's own colour. The dots sit
// on a fixed grid in cover units, coarse enough to read at 256 px.
import { clamp, mix } from '../kit.js';
import { grab, put } from './_g6.js';

const DEG = Math.PI / 180;

// Scenes with fine detail turn to noise under a dot screen.
const FINE = new Set(['galaxy', 'milkyway', 'blocks', 'risegrid', 'origami', 'painting', 'pixelscape']);

function apply(ctx, N, S, amt) {
  const { pal, light } = S;
  if (!light || FINE.has(S.plan && S.plan.family)) return; // ink dots on paper only
  const img = grab(ctx, N), d = img.data;
  const src = new Uint8ClampedArray(d);
  const cells = Math.round(110 - 30 * amt); // dots across the cover
  const px = N / cells; // pixels per cell
  const aa = 1 / Math.max(0.75, px * 0.5); // edge softness in cell units
  const turn = (S.rnd() - 0.5) * 10 * DEG;
  const screens = light
    ? [[15, 0], [75, 1], [0, 2], [45, 3]] // C M Y K, channel index
    : [[45, 0]]; // one screen of light dots, each the picture's own colour
  const rot = screens.map(([a]) => [Math.cos(a * DEG + turn), Math.sin(a * DEG + turn)]);
  const paper = light ? pal.paper : [0, 0, 0];
  // dots smaller than a pixel only make moire: on tiny covers the screen fades out
  const blend = (0.6 + 0.4 * amt) * clamp((px - 0.9) / 1.6);
  const cov = (u, v, size) => {
    // distance to the nearest dot centre in cell units, against the dot radius
    const fu = u - Math.floor(u) - 0.5, fv = v - Math.floor(v) - 0.5;
    const dist = Math.sqrt(fu * fu + fv * fv);
    const r = Math.sqrt(clamp(size)) * 0.62;
    return clamp((r - dist) / aa + 0.5);
  };
  for (let j = 0; j < N; j++) {
    const y = (j + 0.5) / N * cells;
    for (let i = 0; i < N; i++) {
      const o = (j * N + i) * 4, x = (i + 0.5) / N * cells;
      const r0 = src[o] / 255, g0 = src[o + 1] / 255, b0 = src[o + 2] / 255;
      let r, g, b;
      if (light) {
        const K = 1 - Math.max(r0, g0, b0);
        const C = (1 - r0 - K) / (1 - K + 1e-6), M = (1 - g0 - K) / (1 - K + 1e-6), Y = (1 - b0 - K) / (1 - K + 1e-6);
        const val = [C, M, Y, K * 1.05];
        const t = [0, 0, 0, 0];
        for (let s = 0; s < 4; s++) { const [ca, sa] = rot[s]; t[s] = cov(x * ca + y * sa, -x * sa + y * ca, val[s]); }
        r = paper[0] * (1 - t[0]) * (1 - t[3]);
        g = paper[1] * (1 - t[1]) * (1 - t[3]);
        b = paper[2] * (1 - t[2]) * (1 - t[3] * 0.92);
      } else {
        const L = 0.2126 * r0 + 0.7152 * g0 + 0.0722 * b0, top = Math.max(r0, g0, b0, 0.02);
        const [ca, sa] = rot[0];
        const size = clamp((L - 0.05) / 0.8) * 1.15;
        const t = cov(x * ca + y * sa, -x * sa + y * ca, size);
        // a dot carries the light of its whole cell: small dots stay dim, big ones reach full
        const k = (255 * t / top) * Math.min(1, L / Math.max(0.05, size * 1.09), 1.4 * Math.sqrt(L));
        r = r0 * k; g = g0 * k; b = b0 * k;
      }
      d[o] = mix(src[o], r, blend); d[o + 1] = mix(src[o + 1], g, blend); d[o + 2] = mix(src[o + 2], b, blend);
    }
  }
  put(ctx, img);
}

export default { name: 'screen', on: 'light', apply };
