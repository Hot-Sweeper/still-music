// Still Music: the songs whose real covers lend a song without artwork their colours.
//
// Small on purpose (no drawing code): app.js picks the neighbours on the main thread, the worker
// (soundart-worker.js) and the phone's page (android SoundArtWeb.kt) read their covers. The phone
// picks the same neighbours in Kotlin (ArtCovers.kt neighbours, tested against
// android/app/src/test/resources/soundart-fixture.json, which scripts/soundart-fixture.mjs writes).

import { BASIS } from './soundart-basis.js';

let MC = null;
/** The fixed mean sound vector (the first 512 numbers of soundart-basis.js). */
function mean() {
  if (MC) return MC;
  const bin = atob(BASIS.slice(0, Math.ceil((512 * 4) / 3) * 4));
  const u = new Uint8Array(512 * 4);
  for (let i = 0; i < u.length; i++) u[i] = bin.charCodeAt(i);
  return (MC = new Float32Array(u.buffer));
}
const dot = (a, b) => { let s = 0; for (let i = 0; i < a.length; i++) s += a[i] * b[i]; return s; };
/** v minus the fixed mean, as a unit vector (soundart.js centredUnit). */
function centredUnit(v, m) {
  const out = new Float64Array(v.length);
  let n = 0;
  for (let i = 0; i < v.length; i++) { const x = v[i] - m[i]; out[i] = x; n += x * x; }
  n = Math.sqrt(n) || 1;
  for (let i = 0; i < v.length; i++) out[i] /= n;
  return out;
}
// Two files of one recording (an mp3 and a wav, a re-render): only one of them lends its colours.
const SAME = 0.97;
const UNITS = new WeakMap();
/** A song's sound vector against the fixed mean, as a unit vector (null when it was not heard). */
function clapUnit(clap) {
  if (clap?.length !== 512) return null;
  let u = UNITS.get(clap);
  if (!u) UNITS.set(clap, (u = centredUnit(clap, mean())));
  return u;
}
/**
 * The songs whose real covers lend a song their colours: the n that sound most like it among
 * `songs` (the songs at home with artwork, the caller's choice) that came before it (added, then
 * id), so songs added later never change an older song's picture. Read only from what every device
 * has the same through home, in a fixed order: the phone picks the same ones (ArtCovers.kt
 * neighbours). Returns [{ id, sim }], closest first.
 */
export function inspireNeighbours(song, songs, n = 3) {
  const me = clapUnit(song?.clap);
  if (!me) return [];
  const a0 = +song.added || 0;
  const ranked = [];
  for (const t of songs) {
    if (!t || t.id === song.id) continue;
    const a = +t.added || 0;
    if (a > a0 || (a === a0 && !(t.id < song.id))) continue;
    const u = clapUnit(t.clap);
    if (u) ranked.push({ id: t.id, u, sim: dot(me, u) });
  }
  ranked.sort((x, y) => y.sim - x.sim || (x.id < y.id ? -1 : x.id > y.id ? 1 : 0));
  const out = [];
  for (const r of ranked) {
    if (r.sim > SAME || out.some((o) => dot(o.u, r.u) > SAME)) continue;
    out.push(r);
    if (out.length >= n) break;
  }
  return out.map((r) => ({ id: r.id, sim: Math.max(0.05, r.sim) }));
}
