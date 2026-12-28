// The songs you might like, looked for before you open the app (docs/profile-sync.md, "Suggestions").
//
// One of your devices looks for them: this home, or the computer chosen in Settings. What it found is
// kept here, so every device shows the same full row at once. Nothing is looked for while no device has
// "Discover new music" on. A computer that is chosen and stays off for a day is stood in for by the home.
//
//   GET    /api/suggestions?device=&name=   { v, at, finder, finders, looking, releases, suggestions }: what is there now.
//                                           With `device` this also says that this device wants them.
//   POST   /api/suggestions { device, finder }       who looks from now on: 'home' or a device's id
//   POST   /api/suggestions { device, found }        what the chosen computer found { releases, suggestions }
//   DELETE /api/suggestions?device=                  this device wants none any more
import path from 'node:path';
import { mergeFound, ROW, NEWS } from '../app/discovery.js';
import { songsSeen } from '../app/match.js';
import { readSafe } from './safe-file.cjs';

const HOUR = 3600000, DAY = 24 * HOUR;
const EVERY = 4 * HOUR, AGAIN = 30 * 60000, WANTED = 30 * DAY, AWAY = DAY, MANY = 32;
const ID = /^[\w-]{1,80}$/;
const line = (x, n) => (typeof x === 'string' ? x.replace(/[\x00-\x1f]/g, ' ').trim().slice(0, n) : '');

/** What a computer sends is shown on every other device: only the fields a tile needs, as plain values. */
function cleanSongs(list, n) {
  const out = [];
  for (const s of Array.isArray(list) ? list.slice(0, n * 2) : []) {
    if (!s || typeof s !== 'object') continue;
    const id = line(String(s.id ?? ''), 200), title = line(s.title, 500), artist = line(s.artist, 500);
    if (!id || !title || !artist) continue;
    const song = { id, title, artist };
    for (const k of ['album', 'albumId', 'prefix', 'source', 'sub', 'released', 'releaseDate', 'date', 'isrc']) if (line(s[k], 500)) song[k] = line(s[k], 500);
    for (const k of ['duration', 'year', 'track']) if (Number.isFinite(s[k])) song[k] = s[k];
    if (typeof s.explicit === 'boolean') song.explicit = s.explicit;
    if (typeof s.cover === 'string' && s.cover.length < 2000 && /^https?:\/\//i.test(s.cover)) song.cover = s.cover;
    out.push(song);
    if (out.length === n) break;
  }
  return out;
}

/**
 * `find({ known, active })` looks once (discover.mjs), `kept()` gives the test for songs the library has,
 * `tell()` says on the live line that there is something new.
 */
export async function createSuggestions({ data, lib, find, kept, ready = () => true, tell = () => {}, writeAtomic, now = Date.now }) {
  const file = path.join(data, 'suggestions.json');
  const state = { at: 0, tried: 0, finder: 'home', want: {}, releases: [], suggestions: [] };
  // Found again in a few minutes: a damaged file is no reason not to start.
  const was = await readSafe(file, { copy: false }).catch((err) => { console.warn('suggestions:', err.message); return null; });
  if (was) {
    for (const k of ['at', 'tried']) if (Number.isFinite(was[k])) state[k] = was[k];
    if (was.finder === 'home' || ID.test(was.finder ?? '')) state.finder = was.finder;
    if (was.want && typeof was.want === 'object') for (const [id, w] of Object.entries(was.want)) if (ID.test(id) && Number.isFinite(w?.at)) state.want[id] = { at: w.at, name: line(w.name, 60), finds: w.finds === true, ...(Number.isFinite(w.since) ? { since: w.since } : {}) };
    state.releases = cleanSongs(was.releases, NEWS);
    state.suggestions = cleanSongs(was.suggestions, ROW);
  }
  let run = null, closed = false, turn = 0;
  // Devices silent for 30 days are forgotten, and never more than MANY are kept: the file stays small.
  const prune = () => {
    const by = Object.entries(state.want).filter(([id, w]) => now() - w.at < WANTED || id === state.finder).sort((a, b) => b[1].at - a[1].at);
    state.want = Object.fromEntries(by.slice(0, MANY));
    if (state.finder !== 'home' && !state.want[state.finder]) state.finder = 'home';
  };
  const save = () => { prune(); return writeAtomic(file, JSON.stringify(state)).catch((err) => console.error('suggestions not saved:', err.message)); };

  const wanted = () => Object.values(state.want).some((w) => now() - w.at < WANTED);
  /** The library's own songs, in any version. One answer for one state of the library. */
  let known = { rev: -1 };
  function inLibrary(song) {
    if (known.rev !== lib.rev) known = { rev: lib.rev, seen: songsSeen(Object.values(lib.tracks)) };
    return known.seen.has(song);
  }
  const goneNow = () => { const has = kept(); return (song) => !!has(song) || inLibrary(song); };
  /** The home looks when it is the one chosen, or when the chosen computer has been silent for a day. */
  const homeLooks = () => state.finder === 'home' || !state.want[state.finder]
    || now() - Math.max(state.at, state.want[state.finder].since || 0) >= AWAY;
  const due = () => wanted() && now() - state.at >= EVERY && now() - state.tried >= AGAIN;

  async function take(found) {
    const next = mergeFound({ releases: cleanSongs(found?.releases, NEWS), suggestions: cleanSongs(found?.suggestions, ROW) }, state, { gone: goneNow(), now: now() });
    Object.assign(state, next, { at: now() });
    await save();
    tell();
  }
  function look() {
    if (run || closed || !due() || !homeLooks() || !ready()) return run;
    const mine = ++turn, active = () => !closed && mine === turn && wanted();
    state.tried = now();
    run = (async () => {
      try {
        const found = await find({ known: inLibrary, active });
        // No answer from any source: what was found before stays, and it is tried again in half an hour.
        if (!found) state.tried = 0; // nothing to go by yet: at once when there is
        else if (active() && (found.releases.length || found.suggestions.length)) await take(found);
        else await save();
      } catch (err) { console.warn('looking for songs failed:', err.message); await save(); }
    })().finally(() => { run = null; });
    return run;
  }
  const soon = setTimeout(look, 60000), timer = setInterval(look, 10 * 60000);
  soon.unref?.();
  timer.unref?.();

  function answer() {
    const shown = mergeFound(state, null, { gone: goneNow(), now: now() });
    return {
      v: 1, at: state.at, finder: state.finder, looking: !!run, releases: shown.releases, suggestions: shown.suggestions,
      finders: Object.entries(state.want).filter(([, w]) => w.finds && now() - w.at < WANTED).map(([id, w]) => ({ id, name: w.name })),
    };
  }
  /** Asked for by a device. `finds`: it could look itself (a computer, not a phone or a browser page). */
  async function ask({ device, name, finds } = {}) {
    if (ID.test(device ?? '')) {
      const w = state.want[device], next = { at: now(), name: line(name, 60) || w?.name || '', finds: finds === true };
      const news = !w || w.name !== next.name || w.finds !== next.finds;
      state.want[device] = { ...next, ...(w?.since ? { since: w.since } : {}) };
      if (news || now() - w.at > HOUR) await save();
      look();
    }
    return answer();
  }
  async function choose(device, finder) {
    if (finder !== 'home' && !(ID.test(finder ?? '') && state.want[finder]?.finds)) return null;
    if (state.finder !== finder) {
      state.finder = finder;
      // A day to begin with, whatever the last run was.
      if (finder !== 'home') state.want[finder].since = now();
      await save();
      tell();
      look();
    }
    return answer();
  }
  /** From the chosen computer only: another one's late answer is no news. */
  async function report(device, found) {
    if (!found || device !== state.finder || !state.want[device]) return null;
    state.want[device].at = now();
    await take(found);
    return answer();
  }
  async function drop(device) {
    if (!ID.test(device ?? '') || !Object.hasOwn(state.want, device)) return;
    delete state.want[device];
    if (state.finder === device) state.finder = 'home';
    // Nobody wants them: nothing of it stays here.
    if (!Object.keys(state.want).length) { turn++; Object.assign(state, { at: 0, tried: 0, releases: [], suggestions: [] }); }
    await save();
    tell();
  }
  /** For a device that asks the old way (POST /api/discover): what is here, when it is recent and enough. */
  function prepared() {
    if (now() - state.at > 2 * EVERY) return null;
    const { releases, suggestions } = answer();
    return suggestions.length >= ROW / 2 ? { releases, suggestions } : null;
  }
  return { ask, choose, report, drop, prepared, look, close() { closed = true; clearTimeout(soon); clearInterval(timer); } };
}
