// The paired device sends only song IDs, derived votes and eligibility.
// Keep the request in memory for the lifetime of one worker.
import { Worker, isMainThread, workerData, parentPort } from 'node:worker_threads';
import { unpackVec } from '../app/home.js';
import { prepareCore } from '../app/sound.js';
import { recommend } from '../app/recommend.js';

export function rankLibrary(rows, interest = []) {
  const valid = [];
  for (const row of rows) {
    try {
      const c = unpackVec(row.clap), e = unpackVec(row.eg);
      if (c?.length === 512 && e?.length === 768 && c.every(Number.isFinite) && e.every(Number.isFinite))
        valid.push({ ...row, clap: c, eg: e });
    } catch { /* A damaged vector needs to be heard again. */ }
  }
  if (!valid.length) return { picks: [], scores: [] };
  const { v } = prepareCore(valid.map(t => t.clap), valid.map(t => t.eg));
  return recommend(valid.map((t, i) => ({ ...t, v: v[i] })), { interest: new Map(interest) });
}

if (!isMainThread && workerData?.rankMusic) parentPort.postMessage(rankLibrary(workerData.rows, workerData.interest));

/** `artists`: [[artist, interest]] from the shared profile (opening an artist), optional. */
export async function rankAtHome(lib, signals, candidates = [], artists = []) {
  const interest = (Array.isArray(artists) ? artists : []).filter(a => Array.isArray(a) && typeof a[0] === 'string' &&
    a[0].length <= 150 && Number.isFinite(a[1]) && Math.abs(a[1]) <= 16).slice(0, 5000).map(([k, x]) => [k, x]);
  const rows = [], seen = new Set();
  for (const signal of signals) {
    if (!Array.isArray(signal)) continue;
    const [id, weight, fresh] = signal;
    if (typeof id !== 'string' || seen.has(id) || !Number.isFinite(weight) || Math.abs(weight) > 4) continue;
    const t = Object.hasOwn(lib.tracks, id) && lib.tracks[id];
    if (!t?.clap || !t.eg || lib.archived?.[id]?.on) continue;
    seen.add(id);
    rows.push({ id, title: t.title, artist: String(t.artist || '').trim().toLowerCase(), clap: t.clap, eg: t.eg, weight, fresh: fresh === true });
  }
  // Temporary source vectors are identified by their position, never by a URL or artist.
  if (Array.isArray(candidates) && candidates.length) {
    for (const row of rows) row.fresh = false;
    for (const [i, pair] of candidates.slice(0, 48).entries()) {
      if (!Array.isArray(pair) || !pair.every(x => typeof x === 'string' && x.length <= 4200)) continue;
      rows.push({ id: 'preview:' + i, clap: pair[0], eg: pair[1], weight: 0, fresh: true });
    }
  }
  if (!rows.length) return { picks: [], scores: [] };
  return new Promise((resolve, reject) => {
    const job = new Worker(new URL(import.meta.url), { workerData: { rankMusic: true, rows, interest } });
    job.once('message', resolve);
    job.once('error', reject);
    job.once('exit', () => reject(new Error('Recommendation worker stopped')));
  });
}
