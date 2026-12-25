import { dot, likedRoom, tiredFor, EXPLORE_LIKED, LIKED_SHARE } from './sound.js';

// A short horizon leaves room for the next skip or save to change direction.
// History is newest first. Even a small collection gets a turn before repeats.
// About two in five are liked songs, counted over the last ten (sound.js LIKED_SHARE): past
// that a liked song gives up its bonus and more, so the rest of the library gets its turn.
// A known song skipped early rests for a week (tiredFor); while exploring (two such skips within
// ten minutes) songs barely heard come first and well known ones step back.
export function freeplay(tracks, history, count, { taste, affinity, avoid, explore = false, now = Date.now(), random = Math.random }) {
  const away = new Set(avoid.filter(Boolean).map(t => t.id));
  const recent = [...new Set(history)].slice(0, Math.min(40, Math.floor(tracks.length * .7)));
  const found = [];
  let last = tracks.find(t => t.id === history[0]);
  const byId = new Map(tracks.map(t => [t.id, t]));
  const isLiked = (id) => { const t = byId.get(id); return !!(t && taste(t)?.liked); };
  while (found.length < count) {
    const pool = tracks.filter(t => t.id !== last?.id && !found.includes(t));
    if (!pool.length) break;
    const willing = pool.filter(t => !away.has(t.id));
    if (!willing.length && found.length) break;
    const choices = willing.length ? willing : pool;
    const available = choices.filter(t => !recent.includes(t.id));
    const window = [...found.map(t => t.id).reverse(), ...history].slice(0, 10);
    const roomLiked = likedRoom(window.filter(isLiked).length, window.length, explore ? EXPLORE_LIKED : LIKED_SHARE);
    let best, highest = -Infinity;
    for (const t of available.length ? available : choices) {
      const me = taste(t);
      const fit = last?.v && t.v && last.v.length === t.v.length && !away.has(last.id) ? dot(last.v, t.v) : 0;
      const score = .65 * (affinity.get(t.id) || 0) + .4 * fit
        + (me.liked ? (roomLiked ? .25 : -.4) : 0) + .05 * Math.min(3, Math.log2(1 + me.plays))
        - (last?.artist && last.artist === t.artist ? .35 : 0)
        - .6 * tiredFor(me, now)
        + (explore ? (!me.plays && !me.liked ? .35 : me.plays >= 3 ? -.2 : 0) : 0)
        + random() * .45;
      if (score > highest) { highest = score; best = t; }
    }
    if (!best) break;
    found.push(best);
    last = best;
  }
  return found;
}
