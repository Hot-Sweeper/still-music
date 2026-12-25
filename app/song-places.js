// Where each song is (docs/song-places.md): on this computer, only at home (it streams), or a
// preview from a music source; which songs this computer should keep; what it tells the home.
// Pure, so desktop/test/song-places.test.mjs checks it without a window.

/** A song that plays only by streaming from home: the exception a row marks. */
export const streams = (t) => !!t && !t.path && !t.blob && !!t.home && !t.web && !t.preview;
/** A song this computer has itself: its own file, a copy, or one kept in the browser. */
export const isHere = (t) => !!(t && (t.path || t.blob));

/**
 * Where the song a deck holds really comes from, as cue() pointed it: 'here' (a file or a
 * blob), 'home' (the stream from home) or 'preview' (a music source, through home).
 */
export const fromOf = (t) => (!t ? null : t.path || t.blob ? 'here' : t.web ? 'preview' : 'home');

/**
 * The songs this computer should keep: every song from home with `all`, plus the songs,
 * albums and playlists asked for, less the ones removed here. `songsOf(key)` gives a list's song ids.
 */
export function wanted(every, { all = false, ids = [], lists = [], not = [] } = {}, songsOf = () => []) {
  const no = new Set(not), out = new Set();
  if (all) for (const t of every) if (t.home && !t.web && !no.has(t.id)) out.add(t.id);
  for (const key of lists) for (const id of songsOf(key)) if (!no.has(id)) out.add(id);
  for (const id of ids) out.add(id);
  return out;
}

/** How far keeping is: songs wanted, those here already, those to come (asked-for songs first) and their bytes. */
export function progress(every, want, first = []) {
  const left = [], done = [];
  for (const t of every) if (want.has(t.id)) (isHere(t) ? done : streams(t) ? left : null)?.push(t);
  const ahead = new Set(first);
  left.sort((a, b) => (ahead.has(b.id) ? 1 : 0) - (ahead.has(a.id) ? 1 : 0));
  return { all: done.length + left.length, done: done.length, left, bytes: left.reduce((n, t) => n + (Number.isFinite(t.size) ? t.size : 0), 0) };
}

/** The offer to keep every song here: Home shows it once while this computer keeps few of them. */
export function offers(every, { connected, keepAll, gone }) {
  if (!connected || keepAll || gone) return false;
  const all = every.filter((t) => t.home && !t.web).length;
  const n = every.filter(streams).length;
  return n >= 10 && n > all / 2;
}

/** Each device that keeps the song, from what this computer knows and what home said. */
export function placesOf(t, { home = null, report = null, now = Date.now(), stale = 864e5 } = {}) {
  const rows = [];
  if (t.home && home) rows.push({ kind: 'home', name: home });
  if (isHere(t)) rows.push({ kind: 'this', own: !!t.path && !t.mirrored });
  for (const d of report?.devices || []) {
    if (d.me || !d.keeps?.includes(t.id)) continue;
    rows.push({ kind: d.kind || 'computer', name: d.name, seen: d.seen && now - d.seen > stale ? d.seen : null });
  }
  return rows;
}

/**
 * What to tell home about the songs kept here: nothing when it knows, else the change since
 * what it last said it has (`told`), or the whole list when there is nothing to build on.
 */
export function keepsReport(told, ids) {
  if (!told) return { all: ids };
  const was = new Set(told), now = new Set(ids);
  const add = ids.filter((id) => !was.has(id)), drop = told.filter((id) => !now.has(id));
  if (!add.length && !drop.length) return null;
  if (add.length + drop.length >= ids.length) return { all: ids };
  return { n: told.length, add, drop };
}
/** What home has now, after its answer: the list sent once it counts the same, nothing when it asks again. */
export function keepsTold(told, answer, ids) {
  if (!answer) return told; // a home without places: nothing changes
  if (answer.again || answer.n !== ids.length) return null;
  return ids;
}

/** A playing stream needs the line: copying waits while less than `need` seconds are loaded ahead. */
export function needsLine(deck, from, need = 12) {
  if (!deck || from === 'here' || deck.paused) return false;
  if (deck.readyState < 3) return true;
  const b = deck.buffered;
  for (let i = 0; i < (b?.length || 0); i++) if (b.start(i) <= deck.currentTime + .5 && b.end(i) >= deck.currentTime) return b.end(i) - deck.currentTime < need && b.end(i) < (deck.duration || Infinity) - .5;
  return true;
}

/**
 * The entries a song's, an album's or a playlist's menu gets: 'keep' while one of them only
 * streams and is not on its way, 'remove' while one of them has a copy made here or is on its way.
 * Your own files are never removable: they are not copies.
 */
export function keepActions(ts, want, { can = false, connected = false } = {}) {
  if (!can || !ts?.length) return [];
  const out = [];
  if (connected && ts.some((t) => streams(t) && !want.has(t.id))) out.push('keep');
  if (ts.some((t) => copyOf(t) || (want.has(t.id) && !isHere(t)))) out.push('remove');
  return out;
}
/** A copy this computer made of a song from home (never the person's own file). */
export const copyOf = (t) => !!(t && t.mirrored && t.path);
/** Room for one more song where songs are kept: 'missing' (the folder is not there), 'full' (2 GB stay free) or 'ok'. */
export const room = (free, size = 0, spare = 2 * 1024 ** 3) => (free == null ? 'missing' : free < (size || 0) + spare ? 'full' : 'ok');
