import { recommend } from './recommend.js';
// The sums behind the sound features, off the page: centring every song's
// vectors with its mood scores (prepareCore), and grouping songs into mixes
// (about half a second each for a big library).
import { kmeans, prepareCore } from './sound.js';
// And what plays next (upnext.js): the library stays here once sent, each question is small.
import { unpackLibrary, runPlan } from './upnext.js';
let LIB = null;

self.onmessage = ({ data }) => {
  const { id } = data;
  try {
    if (data.type === 'pick-library') {
      LIB = unpackLibrary(data);
      self.postMessage({ id, ok: true });
    } else if (data.type === 'plan') {
      if (!LIB) throw new Error('no library');
      self.postMessage({ id, plan: runPlan(data.q, LIB) });
    } else if (data.type === 'recommend') {
      const rows = data.rows.filter(t => t.clap && t.eg);
      const { v } = rows.length ? prepareCore(rows.map(t => t.clap), rows.map(t => t.eg)) : { v: [] };
      self.postMessage({ id, ...recommend(rows.map((t, i) => ({ ...t, v: v[i] })), { interest: new Map(data.interest || []) }) });
    } else if (data.type === 'prepare') {
      const { v, z } = prepareCore(data.claps, data.egs, data.words);
      self.postMessage({ id, v, z }, [...v, ...(z || [])].map((a) => a.buffer));
    } else {
      const { flat, d, k } = data;
      const vecs = Array.from({ length: flat.length / d }, (_, i) => flat.subarray(i * d, (i + 1) * d));
      const { assign, cents } = kmeans(vecs, k);
      self.postMessage({ id, assign, cents });
    }
  } catch (err) {
    self.postMessage({ id, error: String(err?.message || err) });
  }
};
