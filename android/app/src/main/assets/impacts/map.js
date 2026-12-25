// A song's kick map for the phone's cover bounce (Kicks.kt): the desktop's own impacts.js finds the
// kicks, tempo and punch, and its bounceOf shapes them, exactly as app.js impactsOf does; what the
// cover follows (bounceOf's prepared hits, `idx`) goes to the phone as plain numbers, so the phone
// only has to read pulseAt off it (CoverBounce.kt). No DOM: the page (host.js) and the fixture
// script (android/tools/impacts-fixtures.mjs) both use it.
import { findImpacts, bounceOf, VERSION } from './app/impacts.js';
import { levelMap } from './levels.js';

/** One decode for the cover, the playing row and the mark, including songs without kicks. */
export function songMap(pcm, rate) {
  const map = kickMap(pcm, rate);
  map.levels60 = levelMap(pcm, rate);
  return map;
}

/** The channels folded to one, as the desktop's impacts-worker.js does (a plain average). */
export function mono(chans) {
  const pcm = Float32Array.from(chans[0]);
  for (let c = 1; c < chans.length; c++) { const ch = chans[c]; for (let i = 0; i < pcm.length; i++) pcm[i] += ch[i]; }
  if (chans.length > 1) for (let i = 0; i < pcm.length; i++) pcm[i] /= chans.length;
  return pcm;
}

const round = (a, d) => Array.from(a, (v) => +v.toFixed(d));

/**
 * pcm: mono Float32Array at `rate` (22050, like the desktop). Returns
 * { v, W, bpm, punch, kick, body, n, idx }: idx is null when the song has nothing to follow
 * (the cover stays still), else bounceOf's prepared hits (impacts.js prepare): ht (s), hs, hw, hr,
 * hp, hq2, hq, hd per hit, and the reach before and after a hit.
 */
export function kickMap(pcm, rate) {
  const r = findImpacts(pcm, rate);
  const b = bounceOf(r);
  const p = b?.idx;
  return {
    v: VERSION,
    W: b?.W || 60,
    bpm: r.tempo?.bpm ?? null,
    punch: b?.punch ?? null,
    kick: b?.kick ?? 0,
    body: b?.body ?? 0,
    n: b?.n ?? 0,
    idx: p ? {
      ht: round(p.ht, 4), hs: round(p.hs, 5), hw: round(p.hw, 5), hr: round(p.hr, 5),
      hp: round(p.hp, 5), hq2: round(p.hq2, 5), hq: round(p.hq, 5), hd: round(p.hd, 5),
      before: +p.before.toFixed(5), after: +p.after.toFixed(5),
    } : null,
  };
}
