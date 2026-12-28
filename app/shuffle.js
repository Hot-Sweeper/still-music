/* Shuffle that remembers (December 2026: "the shuffle should know what songs played earlier
   so it doesn't get repetitive") and goosebumps ("sometimes it finds the perfect next song
   that just hits right and gives me goosebumps"). Shared by the desktop and the home; Android
   ports it (docs/shuffle-memory.md).

   Each list goes round like a deck: a song played in it waits until the rest of the list has had
   its turn, across days and devices. `played` is when a song last played anywhere (any device,
   any list); `roundAt` is when this list's round began. A song is fresh when it has not played
   since the round began and not in the last twelve hours. Fresh songs come first, shuffled; then
   the others, those heard longest ago first. When nothing is fresh, a new round begins.

   A goosebumps moment is a pair: the song that played, then the one that hit. Shuffle keeps the
   pair together when both are in the list (the second right after the first), unless the second
   played in the last twelve hours. Autoplay plays the second after the first the same way. */

import { goodPath } from './goosebumps.js';

export const RECENT = 12 * 3600e3;
/** The key of a goosebumps moment: the song before (or nothing) and the song that hit. */
export const hitKey = (from, to) => `${from || ''}>${to}`;
export const hitOf = (key) => { const [from, to] = String(key).split('>'); return { from: from || null, to }; };
const ID = /^[\w-]{4,64}$/;
export const goodHitKey = (key) => { const { from, to } = hitOf(key); return ID.test(to || '') && (!from || ID.test(from)) && String(key).split('>').length === 2; };

function shuffled(a, random) {
  for (let i = a.length - 1; i > 0; i--) { const j = Math.floor(random() * (i + 1)); [a[i], a[j]] = [a[j], a[i]]; }
  return a;
}

/**
 * The order a list plays in on shuffle. `ids` the list's songs (one may be in it twice),
 * `first` a song chosen to start (kept first). `hits` the moments that are on, as { from, to }.
 * `spread` keeps one artist from playing twice in a row (sound.js spreadArtists).
 * Returns { order, roundAt }: roundAt is new when a round began now.
 */
export function smartShuffle(ids, { played = {}, roundAt = 0, hits = [], first = null, now = Date.now(), random = Math.random, spread = (a) => a } = {}) {
  const at = (id) => played[id] || 0;
  const recent = (id) => now - at(id) < RECENT;
  const rest = first == null ? ids.slice() : (() => { const r = ids.slice(), i = r.indexOf(first); if (i >= 0) r.splice(i, 1); return r; })();
  let round = roundAt || 0;
  let fresh = rest.filter((id) => at(id) <= round && !recent(id));
  if (!fresh.length && rest.length) {
    round = now;
    fresh = rest.filter((id) => !recent(id));
  }
  const freshSet = new Set(fresh);
  // Heard ones, longest ago first, shuffled in small groups so the end is not the same every time.
  // Songs from the last twelve hours come very last, the latest last of all.
  const heard = rest.filter((id) => !freshSet.has(id)).sort((a, b) => at(a) - at(b));
  const older = heard.filter((id) => !recent(id));
  const size = Math.max(3, Math.ceil(older.length / 4));
  const tail = [];
  for (let i = 0; i < older.length; i += size) tail.push(...spread(shuffled(older.slice(i, i + size), random)));
  tail.push(...heard.filter(recent));
  const order = [...(first == null ? [] : [first]), ...spread(shuffled(fresh, random)), ...tail];
  return { order: keepPairs(order, hits, recent, random), roundAt: round === roundAt ? roundAt : round };
}

/** Each moment's second song moves right after its first, when it comes later and has not played lately. */
export function keepPairs(order, hits, recent = () => false, random = Math.random) {
  const next = new Map();
  for (const h of hits) if (h.from && h.to !== h.from) (next.get(h.from) || next.set(h.from, []).get(h.from)).push(h.to);
  if (!next.size) return order;
  const out = order.slice();
  for (let i = 0; i < out.length - 1; i++) {
    const wants = next.get(out[i]);
    if (!wants) continue;
    const can = wants.map((to) => out.indexOf(to, i + 1)).filter((j) => j > i + 1 && !recent(out[j]));
    if (!can.length) continue;
    const j = can[Math.floor(random() * can.length)];
    const [to] = out.splice(j, 1);
    out.splice(i + 1, 0, to);
  }
  return out;
}

/** The song autoplay plays after `id` for a moment, or null: one that has not played lately and is not `skip`. */
export function hitAfter(id, hits, { played = {}, now = Date.now(), have = () => true, skip = new Set(), random = Math.random } = {}) {
  const can = hits.filter((h) => h.from === id && h.to !== id && have(h.to) && !skip.has(h.to) && now - (played[h.to] || 0) >= RECENT);
  return can.length ? can[Math.floor(random() * can.length)].to : null;
}

/** Two copies of the memory joined: the latest time wins for played and rounds, the latest word for moments. */
export function mergeMemory(into, from) {
  let changed = false;
  for (const k of ['played', 'rounds']) {
    into[k] ||= {};
    for (const [id, t] of Object.entries(from?.[k] || {})) if (+t > (into[k][id] || 0)) { into[k][id] = +t; changed = true; }
  }
  into.hits ||= {};
  for (const [key, h] of Object.entries(from?.hits || {})) {
    if (!goodHitKey(key) || !(+h?.at)) continue;
    const have = into.hits[key];
    if (have && have.at >= +h.at) continue;
    // With the songs that led to it (goosebumps.js), when the device that kept it knew them.
    const path = goodPath(h.path);
    into.hits[key] = { on: !!h.on, at: +h.at, ...(path ? { path } : {}) };
    changed = true;
  }
  return changed;
}

/** What went to home is settled (taken off `out`, unless it changed since) only when home's
    library shows it keeps memory: an older home takes the sync but drops played, rounds and
    hits, so they stay for when home is updated. Returns whether anything was settled. */
export function settleMemory(out, sent, lib) {
  const keeps = (x) => !!x && typeof x === 'object';
  if (!keeps(lib?.played) || !keeps(lib?.rounds) || !keeps(lib?.hits)) return false;
  let settled = false;
  for (const k of ['played', 'rounds']) for (const [id, t] of Object.entries(sent?.[k] || {})) if (out[k]?.[id] === t) { delete out[k][id]; settled = true; }
  for (const [key, h] of Object.entries(sent?.hits || {})) if (out.hits?.[key]?.at === h.at) { delete out.hits[key]; settled = true; }
  return settled;
}
