// What a goosebumps moment teaches (docs/shuffle-memory.md; December 2026: "it should look over the whole
// history, how it developed, and that this next pick was good because of it. So it learns: after a few calm
// songs that sometimes works. Not only: after this song, that song").
// A moment is kept with the songs that led up to it. From them comes where the session stood (its sound, its
// energy, whether it was rising, how long it had been like that) and what the song that hit did there (how far
// it went up or down, how different it was, what it sounds like). When a session stands somewhere alike, the
// songs that do the same thing there are worth more, and now and then one of them may leave the mood for it.
// Pure: the worker, the window and the tests run it, the phone has the same numbers (listen/Goosebumps.kt).
import { dot } from './sound.js';

/** Songs before the moment that are kept with it. */
export const PATH = 8;
/** Songs let run that say where a session stands, newest first each counting this much of the next. */
export const ARC = 6, ARC_FADE = .75;
/** From this likeness of two situations a pick may leave the mood for a moment's sort of song, and how often. */
export const LEAP_FROM = .6, LEAP_CHANCE = .4;
/** What a perfect match is worth beside the other reasons for a song (sound.js radio). */
export const GAIN = .2;

const bell = (d, w) => Math.exp(-((d / w) ** 2));
const clamp01 = (x) => Math.max(0, Math.min(1, x));
const HOW = { p: 'picked', h: 'heard', s: 'skipped' }, SHORT = { picked: 'p', heard: 'h', skipped: 's' };

/** The way to a moment as it is kept and sent: the last songs before it, oldest first, 'h:<id>'. */
export const pathOf = (events, id) => events.filter((e) => e.id !== id && SHORT[e.how]).slice(-PATH).map((e) => `${SHORT[e.how]}:${e.id}`);
/** A path from another device: only what is one, else null. */
export function goodPath(p) {
  if (!Array.isArray(p)) return null;
  const good = p.filter((x) => typeof x === 'string' && /^[phs]:[\w-]{4,64}$/.test(x)).slice(-PATH);
  return good.length ? good : null;
}
export const eventsOf = (path) => (path || []).map((x) => ({ id: x.slice(2), how: HOW[x[0]] }));

/** Where a session stands after `events`: { v, level, rise, run } or null when nothing let run has a sound. */
export function arcOf(events, song) {
  const let_ = [];
  for (let i = events.length; i-- && let_.length < ARC;) {
    const t = events[i].how === 'skipped' ? null : song(events[i].id);
    if (t?.v) let_.push(t);
  }
  if (!let_.length) return null;
  const v = new Float32Array(let_[0].v.length);
  let w = 1, we = 0, level = 0;
  for (const t of let_) {
    for (let i = 0; i < v.length; i++) v[i] += w * t.v[i];
    if (t.energy != null) { level += w * t.energy; we += w; }
    w *= ARC_FADE;
  }
  const n = Math.sqrt(dot(v, v)) || 1;
  for (let i = 0; i < v.length; i++) v[i] /= n;
  if (!we) return { v, level: null, rise: 0, run: let_.length };
  level /= we;
  const e = let_.filter((t) => t.energy != null).map((t) => t.energy), older = e.slice(1);
  const rise = older.length ? e[0] - older.reduce((s, x) => s + x, 0) / older.length : 0;
  // How many in a row, newest first, kept to this energy: "after a few calm songs".
  let run = 0;
  for (const x of e) { if (Math.abs(x - level) > .15) break; run++; }
  return { v, level, rise, run };
}

/** How alike two situations are, 0 to 1: the energy first, then the sound, the direction and how long it had been so. */
export function alike(a, b) {
  const level = a.level == null || b.level == null ? .5 : bell(a.level - b.level, .16);
  return level * (.4 + .3 * clamp01(dot(a.v, b.v) / .6) + .15 * bell(a.rise - b.rise, .2) + .15 * (1 - Math.abs(a.run - b.run) / ARC));
}

/**
 * What the moments say about the next song after `events`. `moments`: [{ path: events, to: id }].
 * Gives null (nothing to say) or { fit (how much this stands like the best of them), gain(t) (0 to 1:
 * how much `t` does here what the songs that hit did there; several moments agreeing count more) }.
 */
export function learned(events, moments, song) {
  if (!moments?.length) return null;
  const here = arcOf(events, song);
  if (!here) return null;
  const known = [];
  let fit = 0;
  for (const m of moments) {
    const hit = song(m.to), there = hit?.v && arcOf(m.path, song);
    if (!there) continue;
    const s = alike(here, there);
    if (s < .2) continue;
    fit = Math.max(fit, s);
    known.push({ s, v: hit.v, step: hit.energy == null || there.level == null ? null : hit.energy - there.level, turn: dot(hit.v, there.v) });
  }
  if (!known.length) return null;
  const kept = new Map();
  return {
    fit,
    gain(t) {
      if (!t?.v) return 0;
      let g = kept.get(t.id);
      if (g !== undefined) return g;
      const step = t.energy == null || here.level == null ? null : t.energy - here.level, turn = dot(t.v, here.v);
      let not = 1;
      for (const m of known) {
        const same = (step == null || m.step == null ? .5 : bell(step - m.step, .14)) * (.35 * bell(turn - m.turn, .25) + .65 * clamp01(dot(t.v, m.v) / .6));
        not *= 1 - .9 * m.s * same;
      }
      kept.set(t.id, g = 1 - not);
      return g;
    },
  };
}
