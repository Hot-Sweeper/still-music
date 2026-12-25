// What every touch says (docs/signals.md; December 2026: "every micro interaction of the user can
// mean things: track all the user's interactions, skips etc."). Three steps, all pure:
//   1. while a song plays its touches are counted (turned up, heard a part again, saved, looked up ...);
//   2. its end becomes one event of the session with a strength: { id, how, w } (mood.js reads w);
//   3. a short log on this device learns which touches really mean something for this listener, and
//      how often a song Still chose was let run.
// The numbers are careful starting points. What the listener does after a touch corrects them (trustOf).
import { endOf, leftLimit } from './upnext.js';

const MIN = 60000, DAY = 86400000;
/** What one touch adds to (or takes from) the song it happens in. A kind counts at most twice a song. */
export const TOUCH = Object.freeze({
  hit: .7,      // goosebumps
  save: .5,     // into a playlist
  like: .5,
  repeat: .5,   // repeat turned on while it plays
  again: .5,    // back to its start after half of it
  replay: .3,   // a part heard again
  louder: .2,
  look: .15,    // its artist or album opened
  tuned: .15,   // its own sound set
  softer: -.1,  // often only somebody talking: hardly anything
  ahead: -.15,  // jumped ahead in it
  unlike: -.6,
  less: -1.2,   // Less like this
  gone: -1.2,   // archived or deleted while it plays
});
/** What is said about a song that did not play: jumped over in Up next, taken out of it. */
export const PASSED = .35, REMOVED = .7;
/** Where a session's strengths may lie. */
const LOW = .25, HIGH = 1.8;
const clamp = (x, a, b) => Math.min(b, Math.max(a, x));
const round = (x) => Math.round(x * 100) / 100;

/** The touches of one song together: at most two of a kind, each as strong as it proved for this listener. */
export function touched(touches, trust = {}) {
  let s = 0;
  for (const [k, n] of Object.entries(touches || {})) if (TOUCH[k] && n > 0) s += TOUCH[k] * Math.min(2, n) * (trust[k] ?? 1);
  return clamp(s, -1.5, 1.2);
}

/** What a move of the place in a song is: 'again', 'replay', 'ahead', or null (small, or to the ending). */
export function seekKind(from, to, duration, heard) {
  if (!(heard > 1)) return null; // the player's own first steps, not a hand
  if (to < 3 && from > Math.min(30, (duration || 60) * .5)) return 'again';
  if (to < from - 4) return 'replay';
  if (to > from + 15 && to < (duration || Infinity) * .8) return 'ahead';
  return null;
}

/**
 * What the end of a listen says about the moment: { how, w } or null (nothing). `l` is the listen as
 * endOf takes it (upnext.js: heard, duration, failed, sought, saved, rested, byNext, picked) and
 *   touches  counts of the kinds above
 *   back     left with Previous: you wanted the song before, hardly a word against this one
 *   other    left because you chose another song: that one was wanted, this one only gave way
 *   aheadAt  seconds heard when you last jumped ahead
 *   search   how many songs in a row were skipped before it (mood.js searchRun): the one you stay on is what you looked for
 */
export function endWith(l, trust = {}) {
  const t = touched(l.touches, trust);
  if (l.failed) return null;
  if (t <= -.6 && l.heard > .5) return { how: 'skipped', w: 1 };
  const how = endOf(l);
  if (how === null) {
    if (l.rested || !(l.heard > .5)) return null;
    // Jumped in to try it and left soon: tried and not taken. A part heard again and then left: heard.
    if (t >= .3) return { how: l.picked ? 'picked' : 'heard', w: 1 };
    if (l.sought && l.touches?.ahead && !l.touches.replay && l.heard - (l.aheadAt || 0) < 15) return { how: 'skipped', w: .6 };
    return null;
  }
  if (how === 'skipped') {
    // Left in the first 30 s: a clear no. Later it fades to a mild one at two thirds.
    const limit = leftLimit(l.duration, l.picked), late = clamp((l.heard - 30) / Math.max(1, limit - 30), 0, 1);
    let w = 1 - .4 * late;
    if (l.back) w *= .4; else if (l.other) w *= .7;
    if (t >= .5) return { how: l.picked ? 'picked' : 'heard', w: 1 };
    w -= Math.max(0, t);
    return w < LOW ? null : { how, w: round(w) };
  }
  return { how, w: round(clamp(1 + t + (how === 'heard' && l.search >= 2 ? .6 : 0), LOW, HIGH)) };
}

/** Back to a song you had skipped: the skip was a slip, it says nothing any more. */
export function takeBack(events, id) {
  const i = events.findLastIndex((e) => e.id === id);
  return i >= 0 && events[i].how === 'skipped' && events.length - i <= 5 ? events.filter((_, k) => k !== i) : events;
}

/* ------------------------------------------------------------- the log
   The part of the diary (diary.js) that is learned from, rows [at, kind, id, x], newest last: every
   touch, and 'end' with x = { how, w, by, ... } (by: 'still' chose it, 'list', 'me'). In memory. */
export const LOG_KEPT = 20000, LOG_DAYS = 90;
/** The kinds of row it holds. */
export const LEARNED = new Set([...Object.keys(TOUCH), 'end', 'passed', 'removed', 'speed', 'reverb']);
export function logged(log, row, now = Date.now()) {
  const out = log.filter((r) => Array.isArray(r) && now - r[0] < LOG_DAYS * DAY && r[0] <= now);
  out.push(row);
  return out.slice(-LOG_KEPT);
}

/**
 * How much each kind of touch has proved for this listener: 1 as assumed, up to 1.6 when songs with it were
 * let run more often than others the next time, down to .4 when it made no difference. Only a later session
 * counts (30 minutes on, within 30 days). Few cases hardly move it.
 */
export function trustOf(log) {
  const ends = new Map();
  let kept = 0, all = 0;
  for (const r of log) if (r[1] === 'end') {
    if (!ends.has(r[2])) ends.set(r[2], []);
    ends.get(r[2]).push(r);
    all++;
    if (r[3]?.how !== 'skipped') kept++;
  }
  const base = (kept + 8) / (all + 10), sum = {};
  const seen = new Set();
  for (const [at, kind, id] of log) {
    if (!TOUCH[kind]) continue;
    const next = ends.get(id)?.find((r) => r[0] - at > 30 * MIN && r[0] - at < 30 * DAY);
    // Two touches of one kind before the same later listen are one case.
    const one = next && `${kind}|${id}|${next[0]}`;
    if (!next || seen.has(one)) continue;
    seen.add(one);
    const s = (sum[kind] ||= { n: 0, yes: 0 });
    s.n++;
    if (next[3]?.how !== 'skipped') s.yes++;
  }
  const out = {};
  for (const [kind, { n, yes }] of Object.entries(sum)) {
    const good = TOUCH[kind] > 0, b = good ? base : 1 - base, hits = good ? yes : n - yes;
    // The part of the way from the usual rate to certain (or to never) this touch stands for.
    const lift = (hits + 12 * b) / (n + 12) - b;
    out[kind] = round(clamp(1 + 2.4 * lift / Math.max(.15, lift > 0 ? 1 - b : b), .4, 1.6));
  }
  return out;
}

/** How often a song Still chose was let run, in the `days` up to `now`: { n, kept }. Heard counts, skipped does not. */
export function hitRate(log, now = Date.now(), days = 7) {
  let n = 0, kept = 0;
  for (const [at, kind, , x] of log) {
    if (kind !== 'end' || x?.by !== 'still' || at > now || now - at >= days * DAY) continue;
    n++;
    if (x.how !== 'skipped') kept++;
  }
  return { n, kept };
}

/**
 * How a session starts when nothing is known about the moment: the songs you let run at the start of an
 * earlier session like this one (the same time of day, weekend or not, not long ago). `rows` are ends,
 * oldest first: { id, at, how }. Gives events for the picks only, [] when there is no such session.
 */
export function openingOf(rows, now = Date.now(), random = Math.random) {
  const sessions = [];
  let cur = null, last = 0;
  for (const r of rows) {
    if (!cur || r.at - last > 45 * MIN) sessions.push(cur = { at: r.at, ids: [] });
    last = r.at;
    if (r.how !== 'skipped' && !cur.ids.includes(r.id)) cur.ids.push(r.id);
  }
  const hour = (t) => { const d = new Date(t); return d.getHours() + d.getMinutes() / 60; };
  const free = (t) => [0, 6].includes(new Date(t).getDay());
  const like = sessions.filter((s) => s.ids.length >= 3 && now - s.at > 45 * MIN).map((s) => {
    const off = Math.abs(hour(s.at) - hour(now)), gap = Math.min(off, 24 - off);
    return { s, fit: (gap > 3 ? 0 : 1 - gap / 3) * (free(s.at) === free(now) ? 1 : .6) * 2 ** (-(now - s.at) / (21 * DAY)) };
  }).filter((x) => x.fit > .1).sort((a, b) => b.fit - a.fit).slice(0, 3);
  if (!like.length) return [];
  let r = random() * like.reduce((n, x) => n + x.fit, 0);
  const one = like.find((x) => (r -= x.fit) <= 0) || like[0];
  // The first song weighs most: it is what such a session began with.
  return one.s.ids.slice(0, 4).reverse().map((id) => ({ id, how: 'heard', at: now }));
}
