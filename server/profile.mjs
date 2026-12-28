// One listener per home. Replace the sending installation's snapshot, never append
// events. Return only peers' totals so an offline play can never count twice.
import { randomBytes } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import path from 'node:path';
import { combine, weightOf } from '../app/shared-profile.js';

const DAY = 86400000;
// The profile's own name, shown on every device as proof they learn as one: 8 letters
// in Crockford's base 32 (no I, L, O or U to misread), made once per home.
const ABC = '0123456789ABCDEFGHJKMNPQRSTVWXYZ';
const newId = () => [...randomBytes(8)].map(b => ABC[b & 31]).join('');
export const codeOf = id => `${id.slice(0, 4)}-${id.slice(4, 8)}`;
/** Artist rows: [artist, interest from opening the artist, last "less like this" or 0]. */
function cleanArtists(list) {
  if (list == null) return [];
  if (!Array.isArray(list) || list.length > 5000) return null;
  const out = [], seen = new Set();
  for (const row of list) {
    if (!Array.isArray(row) || row.length !== 3) return null;
    const [key, interest, less] = row;
    if (typeof key !== 'string' || !key || key.length > 150 || seen.has(key) || !Number.isFinite(interest) ||
        Math.abs(interest) > 8 || !(less === 0 || (Number.isSafeInteger(less) && less > 0))) return null;
    seen.add(key);
    if (interest || less) out.push([key, interest, less]);
  }
  return out;
}

const count = x => Number.isSafeInteger(x) && x >= 0 && x <= 1e7;
function clean(body, lib) {
  if (!/^[\w-]{1,80}$/.test(body?.device ?? '') || typeof body.device !== 'string' ||
      !Number.isSafeInteger(body.seq) || body.seq < 1 || !Array.isArray(body.rows) ||
      body.rows.length > 50000 || typeof body.name !== 'string') return null;
  const rows = [], seen = new Set();
  for (const row of body.rows) {
    if (!Array.isArray(row) || row.length !== 6) return null;
    const [id, plays, skips, saves, extra, noticed] = row;
    if (typeof id !== 'string' || seen.has(id) || !count(plays) || !count(skips) || !count(saves) ||
        !Number.isFinite(extra) || Math.abs(extra) > 8 || typeof noticed !== 'boolean') return null;
    seen.add(id);
    if (Object.hasOwn(lib.tracks, id) && (plays || skips || saves || extra || noticed)) rows.push(row);
  }
  const artists = cleanArtists(body.artists);
  if (!artists) return null;
  return { seq: body.seq, name: body.name.replace(/[\x00-\x1f]/g, '').trim().slice(0, 60), rows, artists, at: Date.now() };
}

/* Did a device learn something new since its last upload? Counts, flags and "less" must match;
   the learned extras and artist looks fade by the minute on the device, so a drift under .05
   is no news (else two devices would wake each other forever over the live line). */
const DRIFT = .05;
function learnedNew(was, part) {
  const rows = new Map(was.rows.map(r => [r[0], r]));
  if (rows.size !== part.rows.length) return true;
  for (const [id, plays, skips, saves, extra, noticed] of part.rows) {
    const w = rows.get(id);
    if (!w || w[1] !== plays || w[2] !== skips || w[3] !== saves || w[5] !== noticed || Math.abs(w[4] - extra) >= DRIFT) return true;
  }
  const looks = new Map((was.artists || []).map(a => [a[0], a]));
  if (looks.size !== part.artists.length) return true;
  for (const [key, interest, less] of part.artists) {
    const w = looks.get(key);
    if (!w || w[2] !== less || Math.abs(w[1] - interest) >= DRIFT) return true;
  }
  return false;
}

export async function openProfile(dir, lib, writeAtomic) {
  const file = path.join(dir, 'profile.json');
  let parts = JSON.parse(await readFile(file, 'utf8').catch(e => {
    if (e.code !== 'ENOENT') throw e;
    return '{}';
  }));
  let pending = Promise.resolve();
  async function exchange(body) {
    const part = clean(body, lib);
    if (!part) return null;
    const key = 'device:' + body.device;
    let changed = false;
    if (!parts[key] || parts[key].seq < part.seq || !parts['@profile']) {
      // Keep the sequence even for a withdrawal, so a late POST cannot undo it.
      const was = parts[key];
      const next = { ...parts, '@profile': parts['@profile'] || { id: newId(), at: Date.now() } };
      if (!was || was.seq < part.seq) next[key] = part;
      await writeAtomic(file, JSON.stringify(next));
      parts = next;
      changed = !was || learnedNew(was, part);
    }
    const others = new Map(), artists = new Map(), devices = [];
    for (const [source, p] of Object.entries(parts)) {
      if (!source.startsWith('device:')) continue;
      let contributed = !!p.artists?.length;
      const recent = Date.now() - p.at <= 90 * DAY;
      if (source !== key) for (const [name, interest, less] of p.artists || []) {
        const a = artists.get(name) || [name, 0, 0];
        if (recent) a[1] += interest;
        a[2] = Math.max(a[2], less);
        artists.set(name, a);
      }
      for (const [id, plays, skips, saves, extra, noticed] of p.rows) {
        if (!Object.hasOwn(lib.tracks, id) || lib.archived?.[id]?.on) continue;
        contributed = true;
        if (source === key) continue;
        const row = others.get(id) || [id, 0, 0, 0, 0, false];
        row[1] += plays;
        row[2] += skips;
        // A device left offline must not keep temporary preferences alive forever.
        if (recent) {
          row[3] += saves;
          row[4] += extra;
          row[5] ||= noticed;
        } else row[5] ||= !!skips;
        others.set(id, row);
      }
      // Every device that ever joined is listed, with when it last spoke and whether it learns now.
      if (contributed || p.rows) devices.push({ name: p.name, here: source === key, at: p.at, learns: contributed });
    }
    const profile = codeOf(parts['@profile'].id);
    return { seq: parts[key].seq, profile, others: [...others.values()], artists: [...artists.values()], devices, changed };
  }
  /** Everything your devices learned, summed like each of them does it (app/for-you.js): { signals: [id, weight, fresh], artists, less }. */
  function votes(now = Date.now()) {
    const songs = new Map(), looks = new Map(), less = new Set();
    for (const [source, p] of Object.entries(parts)) {
      if (!source.startsWith('device:')) continue;
      const recent = now - p.at <= 90 * DAY;
      for (const [id, plays, skips, saves, extra, noticed] of p.rows)
        songs.set(id, combine({ plays, skips, saves: recent ? saves : 0, extra: recent ? extra : 0, noticed: recent ? noticed : !!skips }, songs.get(id)));
      for (const [name, interest, said] of p.artists || []) {
        if (recent) looks.set(name, (looks.get(name) || 0) + interest);
        if (said && now - said < 30 * DAY) less.add(name);
      }
    }
    const none = { plays: 0, skips: 0, saves: 0, extra: 0, noticed: false }, signals = [];
    for (const id of Object.keys(lib.tracks)) {
      if (lib.archived?.[id]?.on) continue;
      const total = songs.get(id) || none, liked = !!lib.likes?.[id]?.on, weight = weightOf(total, liked);
      signals.push([id, weight, !liked && !total.noticed && weight === 0]);
    }
    return { signals, artists: [...looks], less };
  }
  const say = body => {
    const job = pending.then(() => exchange(body));
    pending = job.catch(() => {});
    return job;
  };
  return Object.assign(say, { votes });
}
