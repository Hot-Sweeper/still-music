// Which of your devices keeps which song (docs/song-places.md).
//
// A device tells the home the ids of the songs it keeps, along with a sync it
// makes anyway (POST /api/changes, `keeps`), and only when they changed: the
// whole list once, then what came and went. The home keeps that list with the
// device's record in devices.json, so it goes when the device disconnects
// (DELETE /api/pair). Nothing here bumps the library's rev: what a device
// keeps is not part of the library.

/** What this home knows of places; /api/library says it, so a device knows it may send. */
export const PLACES_V = 1;
const ID = /^[\w-]{6,64}$/;
const MAX = 100000;
const KINDS = new Set(['computer', 'phone', 'tablet', 'watch']);
const ids = (a) => (Array.isArray(a) ? a.filter((x) => typeof x === 'string' && ID.test(x)).slice(0, MAX) : []);

/**
 * A device's report, `{ all }` or `{ n, add, drop }` (n: how many the device was last told the
 * home keeps for it). Returns what to answer and whether the record changed; a change set
 * the home cannot apply (it has no list, or another count) asks for the whole list again.
 */
export function takeKeeps(dev, keeps, now = Date.now()) {
  if (!dev || !keeps || typeof keeps !== 'object' || Array.isArray(keeps)) return null;
  if (KINDS.has(keeps.kind)) dev.kind = keeps.kind;
  if (Array.isArray(keeps.all)) dev.keeps = [...new Set(ids(keeps.all))];
  else {
    if (!Array.isArray(dev.keeps) || !Number.isInteger(keeps.n) || keeps.n !== dev.keeps.length) return { answer: { again: true }, changed: false };
    const set = new Set(dev.keeps);
    for (const id of ids(keeps.drop)) set.delete(id);
    for (const id of ids(keeps.add)) if (set.size < MAX) set.add(id);
    dev.keeps = [...set];
  }
  dev.keepsAt = now;
  return { answer: { n: dev.keeps.length }, changed: true };
}

/**
 * For the songs asked, every device that ever told the home what it keeps: its name, kind,
 * when it was last heard from and which of those songs it keeps. `me`: the asking device
 * (it knows itself better). Devices that never reported (older apps) are not listed.
 */
export function placesOf(devices, token, asked) {
  const want = ids(asked).slice(0, 500);
  const out = [];
  for (const [tok, d] of Object.entries(devices || {})) {
    if (!d || !Array.isArray(d.keeps)) continue;
    const set = new Set(d.keeps);
    out.push({ name: d.name || d.device || 'device', kind: d.kind || null, me: tok === token, seen: d.seen || d.keepsAt || d.at || null, told: d.keepsAt || null, keeps: want.filter((id) => set.has(id)) });
  }
  return out.sort((a, b) => (b.seen || 0) - (a.seen || 0));
}

/** What a device calls itself and is, as its live line says it. True when that is news. */
export function nameNow(dev, name, kind) {
  const n = String(name || '').trim().slice(0, 60), was = [dev.name, dev.kind].join('|');
  if (n) dev.name = n;
  if (KINDS.has(kind)) dev.kind = kind;
  return [dev.name, dev.kind].join('|') !== was;
}

/** When a device was last heard from: kept in memory at once, written at most once an hour. */
const written = new WeakMap();
export function seenNow(dev, now = Date.now()) {
  if (!written.has(dev)) written.set(dev, dev.seen || 0);
  dev.seen = now;
  if (now - written.get(dev) < 3600e3) return false;
  written.set(dev, now);
  return true;
}
