// Device-only, bounded evidence. The home sees the same three fields as before.
// Time constants and weights are conservative starting points, not measurements.
import { PICKS, pickSongs } from './recommend.js';
import { songsSeen } from './match.js';
const DAY = 86400000, SESSION = 30 * 60000, KEY = 'listening-profile-v1';
const decay = (age, days) => 2 ** (-age / (DAY * days));
const bump = (m, k, v) => m.set(k, (m.get(k) || 0) + v);
const clamp = x => Math.max(-4, Math.min(4, x));

// A timeupdate after a seek is not time spent listening.
export function elapsed(previous, position, seeking) {
  const delta = position - previous;
  return !seeking && delta > 0 && delta <= 3 ? delta : 0;
}

// Use actual listens on either side of a skip. Two different recordings must
// agree. A single repeat, unknown sound or a gap cannot establish a context.
function mismatches(events, sound) {
  const result = new Map();
  let older, before;
  const pending = [];
  function check(e, other) {
    if (!before || !other || before.id === other.id ||
        e.at - before.at >= SESSION || Math.abs(other.at - e.at) >= SESSION) return;
    const tag = sound(before.id), skipped = sound(e.id);
    if (tag && skipped && skipped !== tag && sound(other.id) === tag) result.set(e, tag);
  }
  for (const e of events) {
    if (e.type === 'skip' && !e.known) {
      check(e, older);
      if (!result.has(e)) pending.push(e);
    } else if (e.type === 'listen') {
      for (const skip of pending) check(skip, e);
      pending.length = 0;
      older = before;
      before = e;
    }
  }
  return result;
}

// Learn whether this listener tends to return to a song after a queue
// edit or a quick save. Only grade the next observed encounter in a later
// session. An unseen song and passive playback are not failures.
function calibration(events) {
  const pending = new Map(), stats = new Map();
  for (const e of events) {
    if (e.type === 'queue' || e.type === 'save') {
      pending.set(e.id, e);
      continue;
    }
    const hint = pending.get(e.id);
    if (!hint || e.at - hint.at < SESSION || e.at - hint.at > 14 * DAY) continue;
    if (e.type !== 'skip' && !(e.type === 'listen' && e.chosen)) continue;
    const key = hint.quick ? 'quick' : hint.type;
    const stat = stats.get(key) || { yes:4, total:8 };
    if (e.type === 'listen') stat.yes++;
    stat.total++;
    stats.set(key,stat);
    pending.delete(e.id);
  }
  return key => {
    const stat = stats.get(key);
    return stat ? .5 + stat.yes / stat.total : 1;
  };
}

export function listeningProfile(store, enabled, clock = Date.now) {
  const saved = enabled() && store.get(KEY, []);
  let events = Array.isArray(saved) ? saved : [];
  function trim() {
    const now = clock(), cutoff = now - 90 * DAY;
    events = events.filter(e => e?.at >= cutoff && e.at <= now && typeof e.id === 'string').slice(-1500);
  }
  function persist() { trim(); store.set(KEY, events); }
  if (events.length) persist();
  function record(type, id, fields = {}) {
    if (!enabled() || !id) return;
    const at = clock();
    const last = events.findLast(e => e.id === id);
    if (last?.type === type && at - last.at < 60000 &&
      (type === 'queue' || (type === 'save' && last.list === fields.list))) return;
    // Opening the same artist again within ten minutes (back and forth) is one look.
    if (type === 'artist' && last?.type === 'artist' && at - last.at < 10 * 60000) return;
    const event = { type, id, at };
    if ((type === 'less' || type === 'artist') && fields.artist) event.artist = fields.artist.trim().toLowerCase();
    if (type === 'artist' && !event.artist) return;
    if (type === 'listen') {
      const { heard, duration, chosen, list, failed, touch } = fields;
      const length = duration > 0 ? duration : 180;
      if (failed || !(heard > .5)) return;
      if (heard < Math.min(30, length / 2)) {
        if (fields.saved || fields.sought || events.some(e => e.id === id && e.type === 'save' && at - e.at < SESSION)) return;
        event.type = 'skip';
        // A song you know, skipped: worn out or not now, no verdict on it (app.js TIRED).
        if (fields.known) event.known = true;
      } else {
        event.full = heard >= length * .8;
        event.chosen = !!chosen;
        // What was done while it played (signals.js): turned up, a part heard again, its artist opened.
        if (touch > 0) event.touch = Math.round(Math.min(1.2, touch) * 100) / 100;
        if (list) event.list = list;
      }
    }
    if (type === 'save') {
      event.list = fields.list;
      event.quick = fields.quick === true;
    }
    events.push(event);
    persist();
    return () => { events = events.filter(e => e !== event); if (enabled()) persist(); };
  }
  function rename(from, to) {
    if (!enabled()) return;
    for (const e of events) if (e.id === from) e.id = to;
    persist();
  }
  /** Everything learned goes. Gives back what brings it back (Undo). */
  function clear() {
    const was = events;
    events = [];
    store.set(KEY, null);
    return () => { events = [...was, ...events]; persist(); };
  }
  /** Saves per song in the bounded history (90 days): the shared profile counts them. */
  function saves() {
    trim();
    const result = new Map();
    for (const e of events) if (e.type === 'save') bump(result, e.id, 1);
    return result;
  }
  /** How each listen ended, oldest first, { id, at, how }: how earlier sessions began (signals.js openingOf). */
  function ends() {
    if (!enabled()) return [];
    trim();
    return events.filter(e => e.type === 'listen' || e.type === 'skip').map(e => ({ id: e.id, at: e.at, how: e.type === 'skip' ? 'skipped' : e.chosen ? 'picked' : 'heard' }));
  }
  function blockedIds() {
    const cutoff = clock() - 30 * DAY;
    return new Set(enabled() ? events.filter(e => e.type === 'less' && e.at > cutoff).map(e => e.id) : []);
  }
  function blocked(id) { return enabled() && events.some(e => e.id === id && e.type === 'less' && clock() - e.at < 30 * DAY); }

  // A preview has no library embedding yet. Let two recent skips rest
  // that preview until the listener returns deliberately or keeps it.
  function restPreview(id) {
    if (!enabled()) return false;
    let skips = 0;
    const cutoff = clock() - 7 * DAY;
    for (let i = events.length - 1; i >= 0; i--) {
      const e = events[i];
      if (e.at < cutoff || e.id !== id) continue;
      if (e.type === 'save' || (e.type === 'listen' && e.chosen)) return false;
      if (e.type === 'skip' && ++skips >= 2) return true;
    }
    return false;
  }

  /** Per artist: [artist, interest, last "less like this" or 0], what this device adds to the
      shared profile. Opening an artist to see what else they have is a look worth .5, fading
      over two weeks, at most 3 an artist. */
  function artists() {
    if (!enabled()) return [];
    trim();
    const now = clock(), out = new Map();
    for (const e of events) {
      if (!e.artist || (e.type !== 'artist' && e.type !== 'less')) continue;
      const a = out.get(e.artist) || [e.artist, 0, 0];
      if (e.type === 'artist') a[1] = Math.min(3, a[1] + .5 * decay(now - e.at, 14));
      else if (now - e.at < 30 * DAY) a[2] = Math.max(a[2], e.at);
      out.set(e.artist, a);
    }
    return [...out.values()].map(([k, x, l]) => [k, Math.round(x * 1000) / 1000, l]).filter(([, x, l]) => x || l);
  }

  function downranked(artist) {
    const key = artist?.trim().toLowerCase();
    return enabled() && key && events.some(e => e.type === 'less' && e.artist === key && clock() - e.at < 30 * DAY);
  }

  function model(sound) {
    trim();
    const now = clock(), history = new Map(), lists = new Map(), paths = new Map();
    const recent = new Map(), colours = new Map();
    // A listener who regularly samples many songs before choosing one
    // provides less evidence with an early skip. Smooth sparse histories.
    const off = mismatches(events, sound);
    const evidence = events.filter(e => !off.has(e));
    const listens = evidence.filter(e => e.type === 'listen' || e.type === 'skip');
    const skipRate = (2 + listens.filter(e => e.type === 'skip' && !e.known).length) / (10 + listens.length);
    const trust = calibration(evidence), listDays = new Map();
    let previous;
    for (const e of events) {
      const age = now - e.at, factor = decay(age, 21);
      const h = history.get(e.id) || { evidence:0, skips:0, heat:0, recent:0 };
      history.set(e.id,h);
      if (e.type === 'less' && age < 30 * DAY) h.less = age;
      if (e.type === 'queue') h.evidence += .25 * trust('queue') * decay(age, 3);
      // A like is the listener saying it now, and its weight fades like a save's (the like
      // itself counts on for good in the vote). Taking a like back and giving it again
      // within a day puts the song on top of Liked songs on purpose (December 2026):
      // the song is wanted now, more than a first like, and its sound leans the picks for a
      // few days. An unlike takes back what its like added.
      if (e.type === 'like') {
        const again = h.unliked != null && e.at - h.unliked < DAY;
        h.like = { at: e.at, again };
        h.unliked = null;
        continue;
      }
      if (e.type === 'unlike') { h.like = null; h.unliked = e.at; continue; }
      if (e.type === 'save') {
        const use = Math.min(1, (lists.get(e.list) || 0) / 4);
        h.evidence += (.65 + .35 * use + (e.quick ? .12 : 0)) * trust(e.quick ? 'quick' : 'save') * factor;
      }
      if (off.has(e)) {
        h.miss = { tag:off.get(e), at:e.at };
        continue;
      }
      if (e.type === 'skip' && e.known) { h.tired = e.at; continue; }
      if (e.type === 'skip') { h.skips += decay(age, 7); h.lastSkip = e.at; }
      if (e.type !== 'listen') continue;
      if (e.list && listDays.get(e.list) !== Math.floor(e.at / DAY)) {
        listDays.set(e.list, Math.floor(e.at / DAY));
        bump(lists, e.list, factor);
      }
      const replay = h.last && e.at - h.last < SESSION && e.chosen;
      h.evidence += factor * ((e.full ? .15 : 0) + (e.chosen ? .45 : 0) + (replay ? .5 : 0) + .4 * (e.touch || 0));
      h.heat += decay(age, .7);
      h.recent += decay(age, 3) * (e.chosen ? 1 : .35);
      h.last = e.at;
      h.miss = null;
      if (e.chosen) h.returned = e.at;
      if (!colours.has(e.id)) colours.set(e.id, sound(e.id));
      const tag = colours.get(e.id);
      if (!tag) { previous = null; continue; }
      bump(recent, tag, decay(age, 3) * (e.chosen ? 1 : .35));
      if (previous && e.chosen && e.at - previous.at < SESSION && e.id !== previous.id) {
        if (!paths.has(previous.tag)) paths.set(previous.tag, new Map());
        bump(paths.get(previous.tag), tag, factor);
      }
      previous = { tag, at:e.at, id:e.id };
    }
    for (const [id, h] of history) {
      if (!h.like) continue;
      const age = now - h.like.at, again = h.like.again;
      h.evidence += (again ? 1.2 : .6) * decay(age, 21);
      h.recent += (again ? 1.5 : .6) * decay(age, 3);
      // A deliberate return: older skips no longer pull it down.
      h.returned = Math.max(h.returned || 0, h.like.at);
      if (h.lastSkip && h.lastSkip < h.like.at) h.skips *= .5;
      const tag = sound(id);
      if (tag) bump(recent, tag, (again ? 1.5 : .6) * decay(age, 3));
    }
    const current = previous && now - previous.at < SESSION ? previous.tag : null;
    const next = paths.get(current);
    const total = [...recent.values()].reduce((a,b) => a+b, 0);
    const transitions = next ? [...next.values()].reduce((a,b) => a+b, 0) : 0;
    function weight(id, base) {
      const h = history.get(id);
      if (!h) return base;
      const extra = Math.min(1.7, h.evidence) + .4 * Math.tanh(h.recent);
      const skips = Math.max(0, h.skips - 1) * .45 * (1 - skipRate);
      if (base < 0 && h.skips) base *= 1 - skipRate;
      if (base < 0 && h.returned > (h.lastSkip || 0)) base *= .5;
      if (h.less != null) return clamp(Math.min(0,base) - 3 * decay(h.less, 30));
      return clamp(base + extra - skips);
    }
    const resting = h => h?.miss && h.miss.tag === current && now - h.miss.at < SESSION;
    function adjust(rows, scores, picks) {
      if (!history.size) return picks;
      const forgotten = [], untried = [], byId = new Map(rows.map(t => [t.id,t]));
      for (const [id,score] of scores) {
        const t = byId.get(id);
        if (!t) continue;
        const h = history.get(id), tag = sound(id);
        const context = .12 * (recent.get(tag) || 0) / (total + 2)
          + .18 * (next?.get(tag) || 0) / (transitions + 2);
        // Give a recording a rest without penalising everything like it.
        const cool = Math.min(.65, Math.max(0,(h?.heat || 0) - 1) * .2);
        const rest = resting(h) ? .25 : 0;
        scores.set(id, h?.less != null ? -3 : score + context - cool - rest);
        if (rest || h?.less != null || h?.skips > 1 || h?.heat > 1) continue;
        if (t.fresh && score > .08 && !picks.includes(id)) untried.push(id);
        const last = Math.max(t.last || 0,h?.last || 0);
        if (last && now - last > 28 * DAY && t.weight > .7 && score > .02 && !(h?.lastSkip > last)) forgotten.push(id);
      }
      const candidates = [...new Set([...picks, ...untried])].sort((a,b) => scores.get(b) - scores.get(a))
        .filter(id => !resting(history.get(id)) && history.get(id)?.less == null).map(id => byId.get(id) || { id });
      const result = pickSongs(candidates, rows.filter(t => !t.fresh && t.weight)), counts = new Map();
      for (const id of result.slice(0, 12)) bump(counts, byId.get(id)?.artist, 1);
      const day = Math.floor(now / DAY);
      const revisit = day % 3 === 0;
      const pool = revisit ? forgotten : untried;
      const shown = songsSeen(result.map(id => byId.get(id)).filter(t => t?.title));
      const allowed = pool.filter(id => !result.slice(0, 12).includes(id) && !(counts.get(byId.get(id)?.artist) >= 2)
        && (result.includes(id) || !byId.get(id)?.title || !shown.has(byId.get(id))));
      if (allowed.length) {
        const turn = revisit ? Math.floor(day / 3) : day - Math.floor(day / 3);
        const one = allowed[turn % allowed.length], at = result.indexOf(one);
        if (at >= 0) result.splice(at, 1);
        result.splice(4,0,one);
      }
      return result.slice(0, PICKS);
    }
    // An out-of-place first encounter can still be recommended later.
    function deferred(id) {
      const h = history.get(id);
      return !!h?.miss && !h.lastSkip;
    }
    return { weight, adjust, deferred };
  }
  return { record, clear, saves, ends, rename, blocked, blockedIds, restPreview, downranked, artists, model };
}
