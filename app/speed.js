// Speed and reverb in the player, for slowed and sped up listening: the turntable's speed (pitch follows
// it unless Keep pitch is on), from 0.50x to 1.50x on a 0.05 grid, and a reverb from 0 to 100 %. The same
// numbers as on the phone (android Speed.kt and FxGlide.kt), so a song sounds alike on both.
//
// With New speed for every song each song gets its own speed in a range, drawn from a seed of the list and
// the song, so going back to a song plays it at the same speed; a change by hand then holds for that song
// only. Otherwise the speed is one for all songs and stays. Kept on this computer, like the volume. While
// the setting is off every song plays as recorded, and switching it off forgets what the sliders were at.
// What fits a song is learned beside it (fits.js): a song's own setting comes before the one for all songs
// and before a drawn one.
//
// Values, their storage and the glides only: no page and no sound in here, so node can test all of it.

export const MIN = .5, MAX = 1.5, STEP = .05;
/** The most reverb a slowed song gets on its own (at 0.70x), and the reverb range's own step. */
export const SLOWED_MAX = .75, REVERB_STEP = .05;
const DEFAULTS = {
  /** Speed and reverb in the player (the row under the controls), and that row put away from the ⋯ menu. */
  shown: false, hidden: false,
  keepPitch: false,
  perSong: false, perSongReverb: false, smooth: false,
  low: .8, high: 1.2, reverbLow: 0, reverbHigh: SLOWED_MAX,
  /** For every song, while New speed for every song is off. */
  speed: 1, reverb: 0,
  /** The list's seed (64 bits, as text), and changes by hand for single songs of it: id to { s, r }. */
  seed: '', own: {},
};

const clamp = (v, lo, hi) => Math.max(lo, Math.min(hi, v));
const cents = (v) => Math.round(v * 100) / 100;
/** On the 0.05 grid, within 0.50x and 1.50x. */
export const snap = (v) => cents(clamp(Math.round(v / STEP) * STEP, MIN, MAX));
/** On the 5 % grid, 0 to 100 %. */
export const snapReverb = (v) => cents(Math.round(clamp(v, 0, 1) / REVERB_STEP) * REVERB_STEP);
/** The reverb slider's value for a place on its track (0 to 1): 1 % steps, with an easy grip on both ends. */
export const reverbAt = (f) => (f < .02 ? 0 : f > .98 ? 1 : cents(f));
/** "0.85x". */
export const label = (v) => `${v.toFixed(2)}x`;

/** Java's String.hashCode, so both devices mix the same number for a song. */
const hash = (id) => { let h = 0; for (let i = 0; i < id.length; i++) h = (Math.imul(31, h) + id.charCodeAt(i)) | 0; return h; };
const u64 = (x) => BigInt.asUintN(64, x);
/**
 * The speed drawn for song `id` in a list seeded `seed` (a BigInt): a 64 bit mix of both (splitmix64), mapped
 * onto the 0.05 steps from `lo` to `hi`, each step as likely.
 */
export function drawn(seed, id, lo, hi) {
  const steps = Math.max(0, Math.round((hi - lo) / STEP));
  let z = u64(u64(seed) ^ u64(BigInt(hash(id)) * 0x9E3779B97F4A7C15n));
  z = u64((z ^ (z >> 30n)) * 0xBF58476D1CE4E5B9n);
  z = u64((z ^ (z >> 27n)) * 0x94D049BB133111EBn);
  z ^= z >> 31n;
  return snap(lo + Number(z % BigInt(steps + 1)) * STEP);
}
/**
 * The reverb a slowed song gets with And reverb: `lo` at 1.00x and faster, rising evenly as the song is
 * slower, `hi` from 0.70x down. Tied to the speed, so it comes back with it. At 0 to 0.75 it is 25 % for
 * every 0.10x slower.
 */
export const slowedReverb = (speed, lo = 0, hi = SLOWED_MAX) => lo + clamp((1 - speed) * 2.5, 0, SLOWED_MAX) * ((hi - lo) / SLOWED_MAX);

/** A new list's seed: 64 random bits, never 0. */
function newSeed() {
  const [a, b] = crypto.getRandomValues(new Uint32Array(2));
  return String(((BigInt(a) << 32n) | BigInt(b)) || 1n);
}
const num = (v, d) => (typeof v === 'number' && Number.isFinite(v) ? v : d);

/**
 * The settings and what each song plays at. `store` is app.js's (get, set); `seed` only for tests.
 * `fits`: { of(id, key), guess(id, key), fresh() }, what was learned for a song (fits.js), key 's' or 'r'.
 * `hand(key, id, value, was)`: a hand set the speed or the reverb while song `id` plays.
 */
export function createSpeed(store, { seed = newSeed, fits = null, hand = () => {} } = {}) {
  const was = store.get('speed', null) || {};
  const v = { ...DEFAULTS, own: {} };
  for (const k of ['shown', 'hidden', 'keepPitch', 'perSong', 'perSongReverb', 'smooth']) v[k] = was[k] === true;
  v.low = snap(num(was.low, v.low)); v.high = Math.max(v.low, snap(num(was.high, v.high)));
  v.reverbLow = snapReverb(num(was.reverbLow, v.reverbLow)); v.reverbHigh = Math.max(v.reverbLow, snapReverb(num(was.reverbHigh, v.reverbHigh)));
  v.speed = snap(num(was.speed, 1)); v.reverb = clamp(num(was.reverb, 0), 0, 1);
  v.seed = /^\d{1,20}$/.test(was.seed) && BigInt(was.seed) ? was.seed : seed();
  for (const [id, o] of Object.entries(was.own || {})) {
    v.own[id] = { ...(num(o?.s) != null && { s: snap(o.s) }), ...(num(o?.r) != null && { r: clamp(o.r, 0, 1) }) };
  }
  // Music taken over from another device keeps that device's speed until its next song or a hand on the
  // speed (docs/connect-handoff.md), whatever is set here. Never saved.
  let held = null;
  const heard = new Set();
  const changed = () => { store.set('speed', v); heard.forEach((f) => f()); };

  // A guess (fits.js) only while the sliders are in sight and nothing else is set for all songs.
  const guess = (id, key) => { const x = v.hidden ? null : fits?.guess(id, key); return x == null ? null : [x, 'guess']; };
  /** [speed, where it comes from]: 'held', 'off', 'hand', 'song' (learned), 'drawn', 'all' (for every song) or 'guess'. */
  const speedFrom = (id) => {
    if (id != null && held?.id === id) return [held.speed, 'held'];
    if (!v.shown || id == null) return [1, 'off'];
    if (v.perSong && v.own[id]?.s != null) return [v.own[id].s, 'hand'];
    const own = fits?.of(id, 's');
    if (own) return own;
    if (v.perSong) return [drawn(BigInt(v.seed), id, v.low, v.high), 'drawn'];
    return (v.speed === 1 && guess(id, 's')) || [v.speed, 'all'];
  };
  const of = (id) => speedFrom(id)[0];
  const reverbFrom = (id) => {
    if (!v.shown) return [0, 'off'];
    const each = v.perSong && v.perSongReverb && id != null;
    if (each && v.own[id]?.r != null) return [v.own[id].r, 'hand'];
    const own = id != null && fits?.of(id, 'r');
    if (own) return own;
    if (each) return [slowedReverb(of(id), v.reverbLow, v.reverbHigh), 'drawn'];
    return (id != null && v.reverb === 0 && !v.perSong && guess(id, 'r')) || [v.reverb, 'all'];
  };
  const reverbOf = (id) => reverbFrom(id)[0];
  const range = (snapTo, a, b) => [snapTo(Math.min(a, b)), snapTo(Math.max(a, b))];
  return {
    /** The settings as they are (read only). */
    get now() { return v; },
    /** The sliders are under the controls now. */
    get visible() { return v.shown && !v.hidden; },
    /** Songs glide into each other's speed and reverb, which only means something with New speed for every song. */
    get glides() { return v.shown && v.perSong && v.smooth; },
    of, reverbOf,
    /** The same with where each comes from: { s: [speed, source], r: [reverb, source] }. */
    from: (id) => ({ s: speedFrom(id), r: reverbFrom(id) }),
    /** What song `id` sounds at on its own. */
    fxOf: (id) => ({ speed: of(id), reverb: reverbOf(id) }),
    /** The speed slider moved: the playing song (New speed for every song) or every song. */
    set(id, value) {
      const was = of(id);
      held = null;
      hand('s', id, snap(value), was);
      if (v.perSong && id != null) v.own[id] = { ...v.own[id], s: snap(value) }; else v.speed = snap(value);
      changed();
    },
    setReverb(id, value) {
      const r = clamp(value, 0, 1);
      hand('r', id, r, reverbOf(id));
      if (v.perSong && v.perSongReverb && id != null) v.own[id] = { ...v.own[id], r }; else v.reverb = r;
      changed();
    },
    /** One of the switches: 'shown', 'hidden', 'keepPitch', 'perSong', 'perSongReverb' or 'smooth'. */
    use(key, on) {
      v[key] = on;
      // Switched on it starts with the row in sight; off, nothing it did may stay behind without a control.
      if (key === 'shown') { v.hidden = false; if (!on) { v.speed = 1; v.reverb = 0; v.own = {}; } }
      // Switched on, a song taken over keeps its speed: the slider comes to it.
      if (key !== 'hidden' && key !== 'keepPitch' && !(key === 'shown' && on)) held = null;
      changed();
    },
    /** The range songs get their speed from, the low end never above the high one. */
    useRange(a, b) { [v.low, v.high] = range(snap, a, b); held = null; changed(); },
    /** The reverb range of And reverb. */
    useReverbRange(a, b) { [v.reverbLow, v.reverbHigh] = range(snapReverb, a, b); changed(); },
    /** A new list was started here: new speeds for its songs, and changes by hand forgotten. */
    newQueue() {
      v.seed = seed(); v.own = {}; held = null;
      fits?.fresh();
      if (v.shown && v.perSong) changed(); else store.set('speed', v);
    },
    /** Song `id` goes on at another device's speed; without a song (or at its own speed) it plays as set here. */
    hold(id, speed) { held = null; if (id != null && Math.abs(of(id) - speed) >= .001) held = { id, speed }; },
    /** The song that goes on at another device's speed, or null. */
    get held() { return held?.id ?? null; },
    /** `f` is called after every change. */
    listen(f) { heard.add(f); return () => heard.delete(f); },
  };
}

/* ---------------------------------------------------------- glides */

/** A change of song with no blend glides over 3 s: heard as a glide, and settled well inside the intro. */
export const PLAIN_MS = 3000;
/** A hand on the slider: short, only so nothing jumps. */
export const HAND_MS = 160;
/** One step a frame. */
export const STEP_MS = 16;
/** The half cosine, 0 to 1: it leaves and lands with no jolt, so every step of pitch stays a few cents at most. */
export const halfCosine = (k) => .5 - .5 * Math.cos(Math.PI * clamp(k, 0, 1));
const easeOut = (k) => 1 - (1 - clamp(k, 0, 1)) ** 3;
/** Two ways a deck sounds ({ speed, reverb }) nobody could tell apart. */
export const near = (a, b) => Math.abs(a.speed - b.speed) < .001 && Math.abs(a.reverb - b.reverb) < .001;

/** From one speed and reverb to another over `ms` from `start` (ms): on a 0.001 grid along the way, exact at the end. */
export function glide(from, to, start, ms, ease = halfCosine) {
  const progress = (now) => (ms <= 0 ? 1 : clamp((now - start) / ms, 0, 1));
  return {
    from, to, start, ms,
    at(now) {
      const k = progress(now);
      if (k >= 1) return to;
      const e = ease(k);
      return { speed: Math.round((from.speed + (to.speed - from.speed) * e) * 1000) / 1000, reverb: from.reverb + (to.reverb - from.reverb) * e };
    },
    done: (now) => progress(now) >= 1,
  };
}
/** How long a glide between songs lasts: the blend (real seconds), never shorter than a change with no blend. */
export const glideMs = (blendS) => (Number.isFinite(blendS) ? Math.max(PLAIN_MS, Math.round(blendS * 1000)) : PLAIN_MS);
/** The glide for a change of song from what is heard to the new song's own, or null: Smooth FX is off or nothing differs. */
export const songGlide = (on, from, to, now, blendS) => (!on || near(from, to) ? null : glide(from, to, now, glideMs(blendS)));
/** The glide for a hand on the slider, or null when nothing differs. */
export const handGlide = (from, to, now) => (near(from, to) ? null : { ...glide(from, to, now, HAND_MS, easeOut), hand: true });
/** The speed the next song is cued at for a blend: the old song's while songs glide, its own otherwise. */
export const inSpeed = (on, a, b) => (on ? a : b);

/**
 * The glide under way on the decks. It steps every frame and puts the same values on every deck it holds:
 * the new song's and, in a blend, the old one's (two decks on one glide never pull apart in tempo).
 * `host`: now(), post(fn, ms) and cancel(id), apply(deck, fx), holds(deck) says whether the deck still plays
 * its part, landed() is called when a glide reached its end.
 */
export function createGlider(host) {
  let g = null, decks = [], timer = 0;
  const stop = () => { host.cancel(timer); g = null; decks = []; };
  const step = () => {
    if (!g) return;
    const now = host.now(), v = g.at(now);
    decks = decks.filter(host.holds);
    decks.forEach((d) => host.apply(d, v));
    if (g.done(now) || !decks.length) { g = null; decks = []; host.landed?.(); } else timer = host.post(step, STEP_MS);
  };
  return {
    get glide() { return g; },
    /** Starts `next` on `on` (the new song's deck first), at once. */
    start(next, on) { stop(); g = next; decks = on; step(); },
    stop,
    /**
     * The settings changed; `target` is the playing song's own now, `on` whether songs still glide. Null when
     * the glide goes on or none runs, else it gave way where it is (a hand on the slider, or Smooth FX off):
     * the decks that were on it.
     */
    settingsChanged(target, on) {
      if (!g || ((on || g.hand) && near(g.to, target))) return null;
      const were = decks.filter(host.holds);
      stop();
      return were;
    },
    /** After a seek the song is at its own values at once. */
    seeked() {
      if (!g) return;
      const { to } = g, held = decks.filter(host.holds);
      stop();
      held.forEach((d) => host.apply(d, to));
    },
  };
}
