// Times each family in a worker, as the app draws covers (paint only, then the WebP encode the app does).
import { paint } from '../app/soundart.js';

const median = (a) => a.sort((x, y) => x - y)[a.length >> 1];
self.onmessage = async ({ data: { fams, songs } }) => {
  const out = [];
  for (let i = 0; i < fams.length; i++) {
    const t = (size, n) => {
      const ms = [];
      for (let k = 0; k < n; k++) { const f = { ...songs[i], seed: songs[i].seed + ':t' + k }; const a = performance.now(); paint(f, size, { family: fams[i] }); ms.push(performance.now() - a); }
      return median(ms);
    };
    t(256, 1); // warm up
    const t40 = t(40, 5), t256 = t(256, 7), t700 = t(700, 5);
    const a = performance.now();
    await paint(songs[i], 256, { family: fams[i] }).canvas.convertToBlob({ type: 'image/webp', quality: 0.92 });
    out.push({ fam: fams[i], t40, t256, t700, withEncode256: performance.now() - a });
  }
  self.postMessage(out);
};
