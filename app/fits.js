// What speed and reverb fit a song (docs/signals.md, "Speed and reverb that fit"; December 2026: "when I
// change the speed or the reverb, so it learns that this setting fits this song"). Kept on this device, only
// while Learn what I like is on, and used only while Speed and reverb in the player is on (speed.js):
//   1. a song you set by hand and then left alone for 30 s keeps that setting and plays with it next time;
//   2. a speed set for all songs that a song was let run at three times becomes that song's own;
//   3. a song never set follows songs that sound like it, but only once that would have been right for the
//      songs you did set (proves). A guess never counts as evidence for another guess.
// Values only: no page, no sound.
import { dot } from './sound.js';

/** Seconds a setting must be left alone to count, and how often a song is let run at the speed for all songs. */
export const LEFT_ALONE = 30, LET_RUN = 3;
/** Songs kept at most, and how many of them a guess looks at. */
const KEPT = 3000, LOOK = 200;
/** Speed and reverb: as recorded, the smallest step worth a guess, and the grid a guess lands on. */
const KEYS = { s: { plain: 1, step: .05, off: .1 }, r: { plain: 0, step: .1, off: .2 } };
/** The nearest songs that are asked, how unlike and how far apart in energy (0 to 1) they may be. */
const ASKED = 7, ALIKE = .15, ENERGY = .15;
/** Songs set by hand before a guess is tried, those among the nearest it needs, and the share of the nearest that must agree. */
const SET = 8, NEAR = 3, AGREE = .8;
/**
 * A wrongly slowed song disturbs more than one left as it is. So guessing stays off until, for the songs that were
 * set or heard as recorded, at least RIGHT of the guesses it would have made (TRIED or more) were right.
 */
const TRIED = 6, RIGHT = .85;
/** A version that is slowed or sped up already: never guessed at, no evidence for others. */
const MADE = /\b(slowed|sped ?up|speed ?up|nightcore|daycore|reverb|screwed|super slow|ultra slow)\b/i;

const grid = (v, step) => Math.round(Math.round(v / step) * step * 100) / 100;

/** How alike two sounds are, worked out once a pair: after each song only its own row is new. */
const pairs = new WeakMap();
function likeness(a, b) {
  let m = pairs.get(a);
  if (!m) pairs.set(a, m = new WeakMap());
  let x = m.get(b) ?? pairs.get(b)?.get(a);
  if (x == null) m.set(b, x = dot(a, b));
  return x;
}

/**
 * `store` is app.js's (get, set). `on()`: learning is on. `song(id)`: { v, energy, title } or undefined.
 * Kept per song: s and r, the setting that fits [value, at]; c, a value for all songs it was let run at
 * [speed, reverb, times]; o, how often it was let run as recorded; at.
 */
export function createFits(store, { on = () => true, song = () => null, now = Date.now } = {}) {
  let v = read();
  function read() { const x = store.get('fits', null); return { use: x?.use !== false, songs: x?.songs && typeof x.songs === 'object' ? x.songs : {} }; }
  /** Set by hand in the listen under way: id to { s: { v, from }, r }. */
  const tried = new Map();
  const guesses = new Map();
  let proof = null;
  function save() {
    const ids = Object.keys(v.songs);
    if (ids.length > KEPT) for (const id of ids.sort((a, b) => v.songs[a].at - v.songs[b].at).slice(0, ids.length - KEPT)) delete v.songs[id];
    store.set('fits', v);
    proof = null;
  }
  const active = () => v.use && on();
  const entry = (id) => (v.songs[id] ||= { at: 0 });

  /** Every song that says something about `key`: { id, t, value, w, set }. The newest first. */
  function evidence(key) {
    const out = [];
    for (const [id, f] of Object.entries(v.songs).sort((a, b) => b[1].at - a[1].at)) {
      const t = song(id);
      if (!t?.v || MADE.test(t.title || '')) continue;
      if (f[key]) out.push({ id, t, value: f[key][0], w: 1, set: f[key][0] !== KEYS[key].plain });
      else if (f.o) out.push({ id, t, value: KEYS[key].plain, w: Math.min(1, f.o / LET_RUN), set: false });
      if (out.length >= LOOK) break;
    }
    return out;
  }
  /** What the songs that sound and move like `t` say, on the grid; null when they say nothing clear. */
  function estimate(key, t, ev, not) {
    const { plain, step } = KEYS[key], near = [];
    for (const e of ev) {
      if (e.id === not || e.t.v.length !== t.v.length) continue;
      const like = likeness(t.v, e.t.v);
      if (like <= ALIKE) continue;
      const apart = t.energy != null && e.t.energy != null ? (t.energy - e.t.energy) / ENERGY : 0;
      near.push({ e, w: e.w * (like - ALIKE) * Math.exp(-apart * apart) });
    }
    const asked = near.sort((a, b) => b.w - a.w).slice(0, ASKED);
    let all = 0, slower = 0, faster = 0;
    for (const { e, w } of asked) { all += w; if (e.set) { if (e.value < plain) slower += w; else faster += w; } }
    const most = Math.max(slower, faster), same = asked.filter(({ e }) => e.set && (e.value < plain) === slower > faster);
    if (same.length < NEAR || most < AGREE * all) return null;
    const x = grid(same.reduce((n, { e, w }) => n + w * e.value, 0) / most, step);
    return Math.abs(x - plain) < step - 1e-6 ? null : x;
  }
  /** Would guessing have been right for the songs whose setting is known? Each is guessed from the others. */
  function proves(key) {
    proof ||= {};
    if (proof[key]) return proof[key];
    const ev = evidence(key);
    let made = 0, right = 0;
    if (ev.filter((e) => e.set).length >= SET) for (const e of ev) {
      const x = estimate(key, e.t, ev, e.id);
      if (x == null) continue;
      made++;
      if (e.set && Math.abs(x - e.value) <= KEYS[key].off + 1e-6) right++;
    }
    return (proof[key] = { ok: made >= TRIED && right >= RIGHT * made, ev, made, right });
  }

  return {
    /** The switch in Settings, and whether anything is learned or used now. */
    get use() { return v.use; },
    get active() { return active(); },
    setUse(x) { v.use = x; tried.clear(); guesses.clear(); store.set('fits', v); },
    /** Songs with a setting of their own. */
    get count() { return Object.values(v.songs).filter((f) => f.s || f.r).length; },
    /** [value, 'hand' | 'song'] for a song with a setting of its own ('s' speed, 'r' reverb), or null. */
    of(id, key) {
      if (!active()) return null;
      const t = tried.get(id)?.[key], f = v.songs[id]?.[key];
      return t ? [t.v, 'hand'] : f ? [f[0], 'song'] : null;
    },
    /** What a song never set should sound at, or null. It stays the same until a new list begins (fresh). */
    guess(id, key) {
      if (!active()) return null;
      const k = `${key}|${id}`;
      if (guesses.has(k)) return guesses.get(k);
      const t = song(id);
      if (!t?.v) return null;
      let x = null;
      if (!MADE.test(t.title || '')) { const p = proves(key); if (p.ok) x = estimate(key, t, p.ev, id); }
      guesses.set(k, x);
      return x;
    },
    /** Guesses are worked out anew, for a new list. */
    fresh() { guesses.clear(); },
    /** A hand set `key` of song `id`, `heard` seconds into its listen. */
    hand(id, key, value, heard = 0) {
      if (!active() || id == null) return;
      tried.set(id, { ...tried.get(id), [key]: { v: value, from: heard } });
    },
    /** What was set and then left alone long enough now belongs to the song. True when something new was kept. */
    settle(id, heard, duration) {
      const t = tried.get(id);
      if (!t || !active()) return false;
      let kept = false;
      for (const key of ['s', 'r']) {
        if (!t[key] || heard - t[key].from < Math.min(LEFT_ALONE, (duration || 120) * .25)) continue;
        const f = entry(id), was = f[key]?.[0];
        if (was === t[key].v) continue;
        f[key] = [t[key].v, now()];
        f.at = now();
        delete f.c;
        kept = true;
      }
      if (kept) save();
      return kept;
    },
    /**
     * A listen of `id` ended. `ran`: it was let run (two thirds). `from`: { s: [value, source], r: ... } as
     * speed.js says it sounded. `again`: the same song goes on from its start, what was set stays set.
     */
    ended(id, { heard = 0, duration = 0, ran = false, from = null, again = false } = {}) {
      this.settle(id, heard, duration);
      const hand = tried.get(id);
      if (again && hand) for (const k of ['s', 'r']) { if (hand[k]) hand[k].from = 0; } else tried.delete(id);
      if (!active() || !ran || hand || !from) return;
      const [s, how] = from.s, [r, verb] = from.r;
      if (how !== 'all' || verb !== 'all') return; // its own, a guess, drawn, or another device's: says nothing new
      const f = entry(id);
      f.at = now();
      if (s === 1 && r === 0) { f.o = Math.min(99, (f.o || 0) + 1); delete f.c; } else {
        f.c = f.c && f.c[0] === s && f.c[1] === r ? [s, r, f.c[2] + 1] : [s, r, 1];
        if (f.c[2] >= LET_RUN) { if (s !== 1) f.s = [s, now()]; if (r !== 0) f.r = [r, now()]; delete f.c; }
      }
      save();
    },
    /** A found song was kept: it has another id now. */
    rename(from, to) { if (v.songs[from] && !v.songs[to]) { v.songs[to] = v.songs[from]; delete v.songs[from]; save(); } },
    /** Learning was turned off. */
    forget() { v.songs = {}; tried.clear(); guesses.clear(); proof = null; store.set('fits', v.use ? null : v); },
    /** For tests and checks. */
    proves,
  };
}
