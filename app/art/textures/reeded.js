// reeded: the cover behind fluted glass. Vertical flutes (a fixed number across) each act as a
// small cylinder lens: the picture under a flute is squeezed and shifted, a little blurred, with
// a bright highlight along one side of each flute and a thin dark seam between them.
import { clamp, mix, blurred } from '../kit.js';
import { grab, put, snapshot } from './_g6.js';

function apply(ctx, N, S, amt) {
  const R = S.rnd;
  const F = 12 + Math.floor(R() * 4) * 3; // flutes across
  const w = N / F;
  const soft = blurred(snapshot(ctx, N), N, 0.012);
  const sd = soft.getContext('2d').getImageData(0, 0, N, N).data;
  const img = grab(ctx, N), d = img.data;
  const src = new Uint8ClampedArray(d);
  const spread = 1.0 + 0.35 * amt; // each flute shows a flipped, squeezed view this many flutes wide
  const lightSide = R() < 0.5 ? -1 : 1;
  const map = new Float32Array(N), hi = new Float32Array(N), seam = new Float32Array(N);
  for (let i = 0; i < N; i++) {
    const f = (i + 0.5) / w, k = Math.floor(f), u = (f - k) * 2 - 1; // -1..1 across the flute
    // refraction: a convex flute shows a squeezed, mirrored view of a wider strip behind it
    const sx = (k + 0.5 - (u + 0.25 * u * u * u) * spread * 0.5) * w;
    map[i] = clamp(sx, 0, N - 1);
    hi[i] = Math.exp(-((u - 0.5 * lightSide) ** 2) / 0.06) * 0.22 + Math.exp(-((u + 0.85 * lightSide) ** 2) / 0.03) * 0.06;
    seam[i] = 1 - 0.22 * Math.exp(-((Math.abs(u) - 1) ** 2) / (0.006 + 2 / (w * w))) - 0.1 * u * u;
  }
  const blend = 0.25 + 0.2 * amt;
  for (let j = 0; j < N; j++) {
    const row = j * N;
    for (let i = 0; i < N; i++) {
      const x = map[i], i0 = Math.floor(x), t = x - i0, i1 = Math.min(N - 1, i0 + 1);
      const a = (row + i0) * 4, b = (row + i1) * 4, o = (row + i) * 4;
      const h = hi[i] * 255, s = seam[i];
      for (let c = 0; c < 3; c++) {
        const sharp = mix(src[a + c], src[b + c], t), blur = mix(sd[a + c], sd[b + c], t);
        d[o + c] = mix(sharp, blur, blend) * s + h * (0.35 + 0.25 * amt) * (0.4 + (sharp + blur) / 510);
      }
    }
  }
  put(ctx, img);
}

export default { name: 'reeded', on: 'any', apply };
