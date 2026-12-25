// One listening profile per home (docs/profile-sync.md). This device sends its
// own contribution per song and gets back what the other devices added. Play
// times, sessions, playlist names and previews stay here; likes travel with the
// library and enter the vote only once, on this side.
import { vote } from './recommend.js';

export const clamp = x => Math.max(-4, Math.min(4, x));
const EMPTY = Object.freeze({ plays: 0, skips: 0, saves: 0, extra: 0, noticed: false });
const count = x => Number.isSafeInteger(x) && x >= 0 && x <= 1e7;

/** A sequence that only goes up, a safe integer, ahead of the clock once used. */
export function nextSeq(previous, now = Date.now()) {
  const last = Number.isSafeInteger(previous) && previous > 0 ? previous : 0;
  const seq = Math.max(Math.floor(now), last + 1);
  return Number.isSafeInteger(seq) ? seq : null;
}

/** This device's part of one song: what it learned beyond the plain play vote. */
export function contribution({ plays = 0, skips = 0, saves = 0, liked = false, learned, deferred = false }) {
  const base = vote(plays, 0, liked);
  const weight = learned ?? base;
  return { plays, skips, saves, extra: weight - base,
    noticed: plays > 0 || (skips > 0 && !deferred) || weight !== base || saves > 0 };
}

export function combine(a, b) {
  if (!b) return a;
  return { plays: a.plays + b.plays, skips: a.skips + b.skips, saves: a.saves + b.saves,
    extra: a.extra + b.extra, noticed: a.noticed || b.noticed };
}

/** The combined vote: every device's plays, the like once, each device's learning on top, within ±4. */
export const weightOf = (total, liked) => clamp(vote(total.plays, 0, liked) + total.extra);

/** What leaves for /api/profile: [id, plays, skips, saves, extra, noticed], empty songs left out. */
export function rowsOf(votes) {
  const rows = [];
  for (const { id, local: c } of votes) {
    if (!c || !(c.plays || c.skips || c.saves || c.extra || c.noticed)) continue;
    rows.push([id, c.plays, c.skips, c.saves, c.extra, c.noticed]);
  }
  return rows;
}

/** The home's answer: other devices' sums per song and who contributed. Anything odd is left out. */
export function parseReply(json) {
  const others = new Map();
  for (const row of Array.isArray(json?.others) ? json.others : []) {
    if (!Array.isArray(row) || row.length !== 6) continue;
    const [id, plays, skips, saves, extra, noticed] = row;
    if (typeof id !== 'string' || !count(plays) || !count(skips) || !count(saves) || !Number.isFinite(extra)) continue;
    others.set(id, { plays, skips, saves, extra, noticed: noticed === true });
  }
  const devices = (Array.isArray(json?.devices) ? json.devices : [])
    .filter(d => d && typeof d.name === 'string' && d.name.trim())
    .map(d => ({ name: d.name.trim(), here: d.here === true, at: Number.isSafeInteger(d.at) ? d.at : 0, learns: d.learns !== false }));
  const names = devices.filter(d => !d.here && d.learns).map(d => d.name);
  // The other devices' artist looks and "less like this", summed by home.
  const artists = new Map();
  for (const row of Array.isArray(json?.artists) ? json.artists : []) {
    if (!Array.isArray(row) || row.length !== 3) continue;
    const [key, interest, less] = row;
    if (typeof key === 'string' && key && Number.isFinite(interest) && Number.isSafeInteger(less) && less >= 0) artists.set(key, { interest, less });
  }
  const profile = typeof json?.profile === 'string' && /^[0-9A-Z]{4}-[0-9A-Z]{4}$/.test(json.profile) ? json.profile : '';
  return { others, names, devices, artists, profile, listening: typeof json?.listening === 'string' ? json.listening : '' };
}

function sameRows(a, b) {
  if (a.size !== b.size) return false;
  for (const [id, x] of a) {
    const y = b.get(id);
    if (!y || x.plays !== y.plays || x.skips !== y.skips || x.saves !== y.saves || x.extra !== y.extra || x.noticed !== y.noticed) return false;
  }
  return true;
}

/**
 * Your profile: the top four artists and sounds by the sum of positive combined
 * weights (two sound words per song), and the plays, saves and early skips behind them.
 * `here`: this device has added something itself.
 */
export function summary(votes, { artist = () => '', vibes = () => [] } = {}) {
  const artists = new Map(), sounds = new Map();
  let plays = 0, skips = 0, saves = 0, here = false;
  const add = (m, k, v) => m.set(k, (m.get(k) || 0) + v);
  for (const v of votes) {
    const c = v.total || v.local || EMPTY;
    plays += c.plays;
    skips += c.skips;
    saves += c.saves;
    here ||= !!(v.local?.noticed || v.local?.skips);
    if (!(v.weight > 0)) continue;
    const name = (artist(v.id) || '').trim();
    if (name) add(artists, name, v.weight);
    for (const w of vibes(v.id) || []) add(sounds, w, v.weight);
  }
  const top = m => [...m.entries()].sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : 1)).slice(0, 4).map(([k]) => k);
  return { artists: top(artists), sounds: top(sounds), plays, skips, saves, here };
}

/**
 * The exchange with the paired home. One request at a time; a newer one waits
 * for it. A failed or older home keeps the last answer and its time. Turning
 * learning off sends an empty contribution with a higher sequence until home
 * has it. Answers that arrive after turning off or disconnecting are dropped.
 */
export function sharedProfile({ store, home, enabled, rows, artists = () => [], device, needsWords = () => false,
  acceptWords = () => {}, changed = () => {}, clock = Date.now, wait = 2500 }) {
  const CACHE = 'shared-profile', SEQ = 'shared-profile-seq', WITHDRAW = 'shared-profile-withdraw';
  const state = { others: new Map(), names: [], devices: [], artists: new Map(), profile: '', listening: '', synced: 0, waiting: false };
  let epoch = 0, sending = false, again = false, timer = 0, sent = '';
  const base = () => (home.connected ? home.conf?.base || null : null);

  function restore() {
    const kept = store.get(CACHE, null);
    if (!kept || !enabled() || !base() || kept.home !== base()) return;
    Object.assign(state, parseReply(kept.reply), { synced: Number(kept.at) || 0 });
  }
  restore();

  function reset() {
    epoch++;
    clearTimeout(timer);
    sent = '';
    Object.assign(state, { others: new Map(), names: [], devices: [], artists: new Map(), profile: '', listening: '', synced: 0, waiting: false });
    store.set(CACHE, null);
  }
  /** Turned off (withdraw) or disconnected: nothing in flight counts any more. */
  function clear(withdraw = false) {
    reset();
    if (withdraw && base()) {
      store.set(WITHDRAW, base());
      soon();
    }
  }
  /** Something changed here: send it a moment later, unless nothing new is there to send. */
  function soon() {
    clearTimeout(timer);
    if (base()) timer = setTimeout(() => sync({ ifChanged: true }), wait);
  }

  async function sync({ ifChanged = false } = {}) {
    const at = base(), token = home.conf?.token;
    if (!at || !token) return;
    const on = enabled();
    if (!on && store.get(WITHDRAW, null) !== at) return;
    if (sending) { again = true; return; }
    clearTimeout(timer);
    let list, words, looks;
    try {
      list = on ? rows() : [];
      looks = on ? artists() : [];
      words = on && !!needsWords();
    } catch (err) { console.warn('profile rows', err); return; }
    const sig = JSON.stringify([at, on, words, list, looks]);
    if (ifChanged && sig === sent) return;
    const seq = nextSeq(store.get(SEQ, 0), clock());
    if (seq == null) return;
    store.set(SEQ, seq);
    sending = true;
    const ticket = epoch;
    let reply = null, ok = false;
    try {
      const { id, name } = device();
      reply = await home.call('/api/profile', { method: 'POST', timeout: 15000,
        body: { device: id, name, seq, learn: on, words, rows: list, artists: looks } });
      const accepted = reply?.seq;
      // Home already has a later one from this installation (a restored copy): go past it next time.
      if (Number.isSafeInteger(accepted) && accepted > seq) store.set(SEQ, accepted);
      ok = accepted === seq && Array.isArray(reply.others) && Array.isArray(reply.devices);
    } catch { /* Offline, or a home from before profiles (404): keep what was there. */ }
    sending = false;
    if (ticket === epoch && base() === at && home.conf?.token === token && enabled() === on) {
      state.waiting = !ok;
      if (ok) {
        if (store.get(WITHDRAW, null) === at) store.set(WITHDRAW, null);
        sent = sig;
        if (on) {
          const { words: heard, ...kept } = reply;
          if (words && heard) { try { acceptWords(heard); } catch (err) { console.warn('profile words', err); } }
          const next = parseReply(kept);
          const moved = !sameRows(state.others, next.others) || JSON.stringify([...state.artists]) !== JSON.stringify([...next.artists]);
          Object.assign(state, next, { synced: clock() });
          store.set(CACHE, { home: at, at: state.synced, reply: kept });
          changed(moved);
        } else changed(false);
      } else changed(false);
    }
    if (again) { again = false; sync(); }
  }

  return Object.assign(state, { sync, soon, clear, restore });
}
