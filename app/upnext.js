// What plays next (docs/mood.md). December 2026, after a drive: "even when it tries something
// risky, it should have a tree: if I skip, it plays this song next, if I let it run, it plays that
// one." So while a song plays there are two continuations, one if it is heard and one if it is
// skipped, both worked out from the mood of the session (mood.js). Pure: the window (app.js) and
// its worker (mix-worker.js) both run it, and the tests run it on made up songs.
//
// The queue after the playing song is a row of places, each of one kind:
//   mine  a song you added (Play next, Add to queue, moved by hand): it stays, before any pick
//   held  a song Still keeps where it is (the second half of a goosebumps moment)
//   list  a song of the list you started (a playlist, an album, All songs)
//   pick  a song Still chose (Freeplay, a radio, the autoplay after a list): picked again at will
import { radio, dot, mixOf } from './sound.js';
import { freeplay } from './freeplay.js';
import { moodOf, overAt, searchRun, session, OVER } from './mood.js';
import { learned, eventsOf, GAIN, LEAP_FROM, LEAP_CHANCE } from './goosebumps.js';

/** A risky pick (rule 6): only after this many songs in a row heard through, and none for this many after one was skipped. */
export const PROBE_AFTER = 3, PROBE_REST = 8;
/** How often a probe is tried when one may come. */
export const PROBE_CHANCE = .2;
/** How far a mood lines up the songs of a shuffled or big list (rule 7); the rest waits in its order and is lined up as it comes near. */
export const LIST_AHEAD = 10;
/** How many of the session's events are kept, and how many go along to another device (Still Connect). */
export const KEPT = 60, SHARED = 20;
/** The chance in each pick once the mood is known (bench: .12 kept two radios from one start apart). */
export const DICE = .12;
const HOWS = new Set(['picked', 'heard', 'skipped']);

/**
 * Until when leaving a song is a skip, for this session. The tree knows two things only: "if I skip" and
 * "if I let it run". So a song Still put on and you left before two thirds of it was not wanted now, also
 * after a minute. One you chose yourself has had its say after 30 s (or its first half, if shorter). The
 * long term counts (app.js finishListen) keep their own, stricter limit.
 */
export const leftLimit = (duration, picked) => (picked ? Math.min(30, (duration || 60) * .5) : (duration || 90) * 2 / 3);

/**
 * What the end of a listen says about the moment: 'skipped', 'picked' (a song you chose, heard),
 * 'heard' (Still's, heard), or null (says nothing). Not a skip, and no yes either: a seek, a song that failed, one
 * saved while it played, one left after a pause of three minutes or more. A press of Next within
 * the first half second still is one (`byNext`); any other change that early says nothing.
 */
export function endOf({ heard = 0, duration = 0, failed = false, sought = false, saved = false, rested = false, byNext = false, picked = false }) {
  if (failed) return null;
  if (heard <= .5 && !byNext) return null;
  if (rested && heard < Math.min(60, (duration || 120) * .5)) return null;
  if (!rested && !saved && heard < leftLimit(duration, picked)) return sought ? null : 'skipped';
  return picked ? 'picked' : 'heard';
}

/** The session's events with one more, oldest first; what is older than the session goes. */
export function addEvent(events, ev, now = Date.now()) {
  return session([...events, { id: ev.id, how: ev.how, at: now, ...(ev.w != null && ev.w !== 1 ? { w: ev.w } : {}), ...(ev.probe ? { probe: true } : {}) }], now).slice(-KEPT);
}

/** What goes along to another device: the session's last events, ids, how and how strongly (docs/mood.md, Still Connect). */
export const shareOf = (events) => events.slice(-SHARED).map(({ id, how, w }) => ({ id, how, ...(w != null && w !== 1 ? { w } : {}) }));
/** A strength another device sent: kept only when it is one (.25 to 1.8). */
const strength = (w) => (Number.isFinite(w) && w >= .25 && w <= 1.8 && w !== 1 ? { w } : {});
/** Events another device sent, as this device keeps them (at `at`); anything malformed is left out. */
export function takeShared(list, at = Date.now()) {
  if (!Array.isArray(list)) return null;
  return list.slice(-SHARED).filter((e) => e && typeof e.id === 'string' && e.id.length <= 200 && HOWS.has(e.how)).map(({ id, how, w }) => ({ id, how, at, ...strength(w) }));
}

/** Rule 3: whether a song fitted the mood of these events (or nothing was known): only then does skipping
    two known songs mean you look for something new ("Something new for a while"). */
export function fitted(events, song, t) {
  const m = moodOf(events, song);
  return !m || !t?.v || m.tier(t) === 0;
}

/** Rule 6: whether the next pick may be a probe, after these events. */
export function probeMay(events) {
  const last = events.slice(-PROBE_AFTER);
  if (last.length < PROBE_AFTER || last.some((e) => e.how === 'skipped')) return false;
  const now = last[last.length - 1];
  if (now.how !== 'heard' || now.probe) return false;
  return !events.slice(-PROBE_REST).some((e) => e.probe && e.how === 'skipped');
}

/**
 * The first song of another mood: one you know that is as unlike what you just skipped as your taste allows,
 * never far over the energy of the hour (what gets louder is your move, not Still's). Null when there is none.
 */
function turn(events, pool, lib, mood, random) {
  const run = [];
  for (let i = events.length; i-- && events[i].how === 'skipped';) { const v = lib.byId.get(events[i].id)?.v; if (v) run.push(v); }
  const top = mood.energy == null ? 1 : mood.energy + .25;
  let best = null, most = -Infinity;
  const quiet = pool.filter((t) => t.energy == null || t.energy <= top);
  const known = quiet.filter((t) => { const me = lib.taste(t); return me?.plays || me?.liked; });
  for (const t of known.length ? known : quiet) {
    let like = -1;
    for (const v of run) like = Math.max(like, dot(v, t.v));
    // Not the far end of the library: past "clearly something else" (.05) being even less alike earns nothing.
    const s = -Math.max(.05, like) + .5 * (lib.affinity?.get(t.id) || 0) + (random() - .5) * DICE;
    if (s > most) { most = s; best = t; }
  }
  return best;
}

/** The song that best does here what your goosebumps songs did, or null when none comes near it. */
function leap(pool, lib, mood, goose, seed, mix, random) {
  let best = null, most = .25;
  for (const t of pool) {
    const a = mood.away(t.v);
    if ((a > .25 && a > mood.near(t.v)) || dot(t.v, seed.v) > .93) continue;
    const me = lib.taste(t);
    const s = goose.gain(t) + .1 * (lib.affinity?.get(t.id) || 0) - (me?.liked && mix.liked >= 3 ? .15 : 0) + (random() - .5) * DICE;
    if (s > most) { most = s; best = t; }
  }
  return best;
}

/**
 * Songs for `n` places after `events`, by the mood. `lib`: { tracks, byId, taste, affinity }.
 * `o`: { pool (the songs to pick from), skip (ids never picked), recent (ids played lately, newest
 * first: they wait, though in a small library only for the last seven in ten of it), avoid, explore,
 * hour, now, random, history (ids, newest first, for the old Freeplay), probes (may it try one),
 * moments (goosebumps, { path, to }: goosebumps.js) }.
 * Returns { ids, probe } (the probe's id or null).
 */
export function pickBy(events, n, lib, o = {}) {
  if (n <= 0) return { ids: [], probe: null };
  const song = (id) => lib.byId.get(id);
  const pool = o.pool || lib.tracks, random = o.random || Math.random;
  const hard = new Set(o.skip || []);
  const recent = [...new Set([...events.map((e) => e.id).reverse(), ...(o.recent || [])])];
  const skip = new Set([...hard, ...recent.slice(0, Math.floor(pool.length * .7))]);
  const base = { taste: lib.taste, affinity: lib.affinity, avoid: o.avoid || [], explore: !!o.explore, hour: o.hour, now: o.now, random };
  const mood = moodOf(events, song);
  const seedId = [...events].reverse().find((e) => e.how !== 'skipped' && song(e.id)?.v)?.id;
  // Nothing known about the moment (a start), or only what you skipped: the old Freeplay scoring,
  // away from the skipped songs and anything like them.
  if (!mood || !seedId) {
    const skipped = events.filter((e) => e.how === 'skipped').map((e) => song(e.id)).filter(Boolean);
    const free = pool.filter((t) => !hard.has(t.id) && (!mood || !t.v || mood.tier(t) < 2));
    const from = free.length ? free : pool.filter((t) => !hard.has(t.id));
    const history = [...events.map((e) => e.id).reverse(), ...(o.history || [])];
    return { ids: freeplay(from, history, n, { ...base, avoid: skipped }).map((t) => t.id), probe: null };
  }
  // A mood you are done with (three songs that fitted it, skipped in a row): a turn to another sound.
  if (searchRun(events) >= OVER && overAt(events, song) >= 0) {
    const first = turn(events, pool.filter((t) => !skip.has(t.id) && t.v), lib, mood, random);
    if (first) {
      const at = events[events.length - 1].at, rest = n > 1
        ? pickBy([...events, { id: first.id, how: 'picked', at }], n - 1, lib, { ...o, skip: new Set([...hard, first.id]), probes: false }).ids : [];
      return { ids: [first.id, ...rest], probe: null };
    }
  }
  const seed = song(seedId);
  // What your goosebumps moments say about a next song after songs like these (goosebumps.js).
  const goose = learned(events, (o.moments || []).map((m) => ({ path: eventsOf(m.path), to: m.to })), song);
  if (goose) base.gain = (t) => GAIN * goose.gain(t);
  // The shares of liked, new and long unheard songs hold over the session, not only within this plan.
  base.mix = mixOf(events.map((e) => song(e.id)).filter(Boolean), lib.taste, o.now ?? Date.now());
  // Two misses in a row: nothing left to chance until something is let run.
  const dice = searchRun(events) >= 2 ? 1e-9 : DICE;
  const out = [], taken = new Set(skip);
  const take = (ts) => { for (const t of ts) { out.push(t.id); taken.add(t.id); } };
  let probe = null;
  const last = events[events.length - 1];
  if (last?.probe && last.how === 'skipped') {
    // A skipped probe: the safest pick next, a song you know that fits best, with no chance in it.
    const known = pool.filter((t) => !taken.has(t.id) && t.v && mood.tier(t) === 0 && (lib.taste(t)?.plays || lib.taste(t)?.liked));
    take(radio(seed, known.length ? known : pool, 1, taken, { ...base, mood, dice: 1e-9 }));
  } else if (o.probes && goose?.fit >= LEAP_FROM && probeMay(events) && random() < LEAP_CHANCE) {
    // It stands here as it stood before a moment that gave goosebumps: a song that does what that one did,
    // also off the mood's energy, never like what you skipped. Off it, it is a probe like any other.
    const p = leap(pool.filter((t) => !taken.has(t.id) && t.v), lib, mood, goose, seed, base.mix, random);
    if (p) { take([p]); if (mood.tier(p)) probe = p.id; }
  } else if (o.probes && probeMay(events) && random() < PROBE_CHANCE) {
    // A probe: a song near what you like but off the mood's energy, never like what you skipped.
    const off = pool.filter((t) => !taken.has(t.id) && t.v && mood.tier(t) === 1);
    const [p] = radio(seed, off, 1, taken, base);
    if (p) { take([p]); probe = p.id; }
  }
  take(radio(seed, pool, n - out.length, taken, { ...base, mood, dice }));
  // A small library heard through: songs from earlier in the session come again rather than nothing.
  if (out.length < n) take(radio(seed, pool, n - out.length, new Set([...hard, ...out, recent[0]]), { ...base, mood, dice }));
  return { ids: out, probe };
}

/**
 * Both continuations of the queue while a song plays (rule 5).
 * `q`: { events (the session's, oldest first), current: { id, how ('picked' or 'heard'), probe },
 *   ahead: [{ id, kind }] (the queue after it), auto (index into ahead where autoplay's songs start, or -1),
 *   mode: 'picks' (Freeplay, a radio: Still's songs follow yours), 'list' (your list in its order),
 *   'mood' (a shuffled or big list put in the mood's order), want (how many picks: Freeplay's few,
 *   a radio's), skip, pool, avoid, explore, hour, now, random, history }.
 * Gives { heard, skipped }: each { ahead: ids, auto (index or -1), probe (id or null) }. Songs you
 * added come first in both; your list's songs are all still there, none added.
 */
export function plan(q, lib, paths = ['heard', 'skipped']) {
  const out = {};
  for (const p of paths) out[p] = planOne(q, lib, p);
  return out;
}

function planOne(q, lib, path) {
  const cur = { id: q.current.id, how: path === 'skipped' ? 'skipped' : q.current.how, ...(path !== 'skipped' && q.current.w != null ? { w: q.current.w } : {}), ...(q.current.probe ? { probe: true } : {}) };
  const events = [...q.events, cur];
  const ahead = q.ahead || [];
  // Your list's places come first and stay (front); after them Still's places (back): yours first, the held
  // ones where they were, the picks around them. In Freeplay and a radio everything is back.
  const auto = q.mode === 'picks' ? 0 : q.auto >= 0 ? Math.min(q.auto, ahead.length) : ahead.length;
  let front = ahead.slice(0, auto);
  const back = ahead.slice(auto);
  const mine = back.filter((x) => x.kind === 'mine');
  const held = back.map((x, i) => [x, i]).filter(([x]) => x.kind === 'held');
  const skip = new Set([...(q.skip || []), cur.id, ...ahead.filter((x) => x.kind !== 'pick').map((x) => x.id)]);
  const opts = (extra) => ({ pool: q.pool, avoid: q.avoid, explore: q.explore, hour: q.hour, now: q.now, random: q.random, history: q.history, recent: q.recent, moments: q.moments, skip, ...extra });
  const as = (x) => ({ id: x.id, how: x.kind === 'mine' ? 'picked' : 'heard' });
  if (q.mode === 'mood') {
    // The list's songs still to come take their own places again, in the mood's order; yours stay put.
    const slots = [], songs = [];
    front.forEach((x, i) => { if (x.kind === 'list') { slots.push(i); songs.push(x.id); } });
    const within = songs.map((id) => lib.byId.get(id)).filter((t) => t?.v);
    const k = Math.min(q.listAhead ?? LIST_AHEAD, within.length);
    const first = k ? pickBy([...events, ...front.filter((x) => x.kind === 'mine').map(as)], k, lib,
      { ...opts(), pool: within, skip: new Set([cur.id]), recent: [] }).ids.filter((id) => songs.includes(id)) : [];
    const order = [...first, ...songs.filter((id) => !first.includes(id))];
    front = front.slice();
    slots.forEach((at, j) => { front[at] = { id: order[j], kind: 'list' }; });
  }
  const n = Math.max(0, q.want ?? back.filter((x) => x.kind === 'pick').length);
  const before = [...front, ...mine, ...held.map(([x]) => x)];
  const { ids, probe } = pickBy([...events, ...before.map(as)], n, lib, opts({ probes: !before.length }));
  const rest = [...mine.map((x) => x.id), ...ids];
  for (const [x, i] of held) rest.splice(Math.max(mine.length, Math.min(i, rest.length)), 0, x.id);
  const head = front.map((x) => x.id);
  return { ahead: [...head, ...rest], auto: q.mode === 'picks' || !ids.length ? -1 : head.length + mine.length, probe };
}

/* The window asks its worker (mix-worker.js), so a pick on a big library never holds up a frame
   (on 1,900 songs about 12 ms a continuation, more with a long radio). The library goes over once
   when its sound is known, as blocks of numbers; each question is plain data. */
const NO_TASTE = Object.freeze({ plays: 0, skips: 0, last: 0, liked: false, tired: 0 });
/** The library in blocks (and what to hand over rather than copy). */
export function packLibrary(tracks) {
  const n = tracks.length;
  const d = tracks.find((t) => t.v)?.v.length || 0, dn = tracks.find((t) => t.name)?.name.length || 0;
  const v = new Float32Array(n * d), name = new Float32Array(n * dn), has = new Uint8Array(n);
  const energy = new Float32Array(n), bpm = new Float32Array(n);
  tracks.forEach((t, i) => {
    if (t.v?.length === d && d) { v.set(t.v, i * d); has[i] |= 1; }
    if (t.name?.length === dn && dn) { name.set(t.name, i * dn); has[i] |= 2; }
    energy[i] = t.energy ?? NaN;
    bpm[i] = t.feel?.bpm || 0;
  });
  const msg = { ids: tracks.map((t) => t.id), artist: tracks.map((t) => t.artist || ''), title: tracks.map((t) => t.title || ''), d, dn, v, name, has, energy, bpm };
  return { msg, transfer: [v.buffer, name.buffer, has.buffer, energy.buffer, bpm.buffer] };
}
export function unpackLibrary(m) {
  const tracks = m.ids.map((id, i) => {
    const t = { id, artist: m.artist[i], title: m.title[i] };
    if (m.has[i] & 1) t.v = m.v.subarray(i * m.d, (i + 1) * m.d);
    if (m.has[i] & 2) t.name = m.name.subarray(i * m.dn, (i + 1) * m.dn);
    if (!Number.isNaN(m.energy[i])) t.energy = m.energy[i];
    if (m.bpm[i]) t.feel = { bpm: m.bpm[i] };
    return t;
  });
  return { tracks, byId: new Map(tracks.map((t) => [t.id, t])) };
}
/**
 * A plan from plain data, against a library ({ tracks, byId }): `m` is plan()'s question with ids
 * instead of songs (deny: ids not to pick from, avoid: ids), taste as rows [id, plays, skips, last,
 * liked, tired, listed] and affinity as [id, score] pairs; `paths` and `n` (at most this many picks each, for a quick answer).
 */
export function runPlan(m, base) {
  const rows = base.taste ? null : new Map((m.taste || []).map(([id, plays, skips, last, liked, tired, listed]) => [id, { plays, skips, last, liked: !!liked, tired, listed: !!listed }]));
  // The window passes its own taste and affinity (no tables to build for a quick answer).
  const lib = { ...base, taste: base.taste || ((t) => rows.get(t.id) || NO_TASTE), affinity: base.affinity || new Map(m.affinity || []) };
  const deny = new Set(m.deny || []);
  const pool = deny.size ? base.tracks.filter((t) => !deny.has(t.id)) : base.tracks;
  const avoid = (m.avoid || []).map((id) => base.byId.get(id)).filter(Boolean);
  const q = { ...m, pool, avoid, skip: new Set(m.skip || []), recent: m.recent || [] };
  if (m.n != null) { q.want = Math.min(q.want ?? Infinity, m.n); q.listAhead = m.n; }
  if (m.n != null && q.ahead) {
    // A quick answer: only the first few of Still's places.
    const auto = q.auto >= 0 ? q.auto : q.ahead.length;
    q.ahead = q.ahead.slice(0, auto + m.n);
  }
  return plan(q, lib, m.paths || ['heard', 'skipped']);
}
