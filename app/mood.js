// What you want to hear right now (December 2026: a calm stretch somebody had queued by hand ended in an
// aggressive song, it was skipped, and the next one was just as aggressive: "das darf nie passieren").
// Long term taste says which songs you like; this says which of them fit the moment. It is read from
// what happened since you started listening, newest last: { id, how, at }
//   picked  you chose it (a tap, Play next, Add to queue, a radio's seed)
//   heard   Still chose it and you let it play
//   skipped you left it early, also a song you like: right now it was the wrong one
// and, from what you did while it played (signals.js), `w`: how strongly (1 as usual).
import { dot } from './sound.js';

const FADE = .8;          // each later song you wanted leaves this much of an earlier one
const BEFORE = .25;       // what was before your own latest picks counts this much: your hand sets the mood
const UP = .15, DOWN = .22; // how far a pick's energy may sit over and under the mood's
const NEARBY = .25;       // likeness from which a song counts as the same sort as a skipped one
export const SESSION_GAP = 45 * 60000;

/** The events of this listening session: since the last pause of 45 minutes. */
export function session(events, now = Date.now()) {
  let i = events.length, t = now;
  while (i && t - events[i - 1].at < SESSION_GAP) t = events[--i].at;
  return events.slice(i);
}

/* How alike two songs are, kept while their vectors live: every plan asks it of each song against the same
   few songs of the session again and again (on 1,900 songs that was most of a pick's time). Exactly dot(). */
const PLACE = new WeakMap(), ROWS = new WeakMap();
let places = 0;
function like(x, v) {
  let i = PLACE.get(v);
  if (i === undefined) PLACE.set(v, (i = places++));
  let row = ROWS.get(x);
  if (!row || row.length <= i) {
    const grown = new Float64Array(Math.max(2048, places * 2)).fill(NaN);
    if (row) grown.set(row);
    ROWS.set(x, (row = grown));
  }
  let d = row[i];
  if (d !== d) row[i] = d = dot(x, v);
  return d;
}

/** Three skips in a row of songs that did fit the mood: this mood is over (docs/signals.md). */
export const OVER = 3;
// Songs jumped over or hardly held against (w under .5) and probes are not part of a run.
const real = (e) => e.how === 'skipped' && !e.probe && (e.w ?? 1) >= .5;
/** Skips in a row at the end of the events. */
export function searchRun(events) {
  let n = 0;
  for (let i = events.length; i-- && events[i].how === 'skipped';) if (real(events[i])) n++;
  return n;
}
/**
 * Where the mood last ended because you skipped OVER songs that fitted it with nothing let run between them:
 * the index of the first of that row, or -1. Songs that did not fit (the aggressive ones after a calm stretch) never end it: they were
 * wrong for the mood, not the mood for you.
 */
export function overAt(events, song) {
  let end = events.length;
  while (end) {
    let from = end, n = 0;
    while (from && events[from - 1].how === 'skipped') { from--; if (real(events[from])) n++; }
    if (n >= OVER) {
      const m = from ? read(events.slice(0, from), song) : null;
      if (!m) return -1;
      const fit = events.slice(from, end).filter((e) => real(e) && song(e.id)?.v && m.fits(song(e.id))).length;
      return fit >= OVER ? from : -1;
    }
    end = from === end ? end - 1 : from;
  }
  return -1;
}

/** The mood, or null while nothing says anything about it. `song(id)` gives { v, energy }. */
export function moodOf(events, song) {
  return read(events, song, overAt(events, song));
}
/** `over`: where an earlier mood ended; what was wanted before it counts a quarter. */
function read(events, song, over = -1) {
  const wanted = [], unwanted = [];
  let w = 1, own = 0, mine = false, later = 1;
  for (let i = events.length; i--;) {
    const { id, how } = events[i], t = song(id), strong = events[i].w ?? 1;
    if (i === over - 1) w *= BEFORE;
    if (!t?.v) continue;
    if (how === 'skipped') { unwanted.push({ v: t.v, e: t.energy, w: later * Math.min(1, strong) }); later *= .93; continue; }
    // Two songs by your hand are a direction: what played before them hardly counts any more.
    if (how === 'picked') { own++; mine = true; } else if (mine) { if (own >= 2) w *= BEFORE; own = 0; mine = false; }
    wanted.push({ v: t.v, e: t.energy, w: w * (how === 'picked' ? 1 : .6) * strong });
    w *= FADE; later *= .93;
    if (w < .02) break;
  }
  if (!wanted.length && !unwanted.length) return null;
  const sum = wanted.reduce((s, x) => s + x.w, 0), top = Math.max(0, ...wanted.map((x) => x.w));
  const withE = wanted.filter((x) => x.e != null), we = withE.reduce((s, x) => s + x.w, 0);
  const energy = we ? withE.reduce((s, x) => s + x.w * x.e, 0) / we : null;
  let hi = energy == null ? 1 : energy + UP, lo = energy == null ? 0 : energy - DOWN;
  // Skipped songs over (or under) the mood pull the line in towards it.
  if (energy != null) for (const x of unwanted) {
    if (x.e == null || x.w < .5) continue;
    if (x.e > energy + .06) hi = Math.min(hi, Math.max(energy + .06, (energy + x.e) / 2));
    if (x.e < energy - .06) lo = Math.max(lo, Math.min(energy - .06, (energy + x.e) / 2));
  }
  // Each song's answer is kept: a pick asks it of every song, more than once.
  const tops = wanted.filter((x) => x.w > .3 * top);
  const nearOf = new WeakMap(), awayOf = new WeakMap();
  const near = (v) => {
    if (!wanted.length) return 0;
    let n = nearOf.get(v);
    if (n !== undefined) return n;
    let mean = 0, best = -1;
    for (const x of wanted) mean += x.w * like(x.v, v);
    for (const x of tops) best = Math.max(best, like(x.v, v));
    n = .5 * mean / sum + .5 * best;
    nearOf.set(v, n);
    return n;
  };
  const away = (v) => {
    let m = awayOf.get(v);
    if (m !== undefined) return m;
    m = 0;
    for (const x of unwanted) m = Math.max(m, x.w * like(x.v, v));
    awayOf.set(v, m);
    return m;
  };
  return {
    energy, hi, lo, near, away,
    /** 0 fits, 1 only if nothing fits, 2 never while anything else is left: like what you just skipped. */
    tier(t) {
      // Far over the mood's energy is never, whatever it sounds like: no likeness needed to say so.
      const e = t.energy, out = energy != null && e != null && (e > hi || e < lo);
      if (out && e > hi + .1) return 2;
      const n = near(t.v), a = away(t.v);
      if (a > NEARBY && a > n) return 2;
      return out ? 1 : 0;
    },
    /** Sounds like what you wanted and has its energy, whatever you skipped before: skipping it says you are done with it. */
    fits: (t) => near(t.v) > NEARBY && (energy == null || t.energy == null || (t.energy <= energy + UP && t.energy >= energy - DOWN)),
    score: (t) => near(t.v) - .6 * Math.max(0, away(t.v) - .15),
  };
}
