// Imports from a link: a public Spotify or Apple Music playlist, album or song
// becomes a playlist at home (or joins the one it already is), and every song
// missing from the library is matched by the first music source plugin that
// can save songs (sources.mjs) and saved, two at a time, at low priority. With
// no such source the songs stay missing (Wanted, with places to buy them) and
// are fetched by themselves once a source is added. Jobs live in
// data/imports.json, so a restart picks them up where they stopped.
//
// A playlist joins an existing one when it came from the same link before, or
// when an imported playlist already has its name ("Peak" from Spotify and
// "Peak" from Apple Music become one). A name taken by a playlist that was not
// imported from a link stays with it; the new one gets its source in the name.
// Songs are never in a playlist twice. A single song goes into the library only.

import fsp from 'node:fs/promises';
import path from 'node:path';
import crypto from 'node:crypto';
import { parseLink, readLink, readSongs, songKey } from './links.mjs';
import { readSafe, writeSafe } from './safe-file.cjs';

const WORKERS = 2;
// A source saying "too many requests from this address" (error code "rate-limited",
// or HTTP 429 in its words): the whole queue waits, no song loses a try.
const LIMITED = /\b429\b|too many requests/i;
const limitedErr = (err) => err?.code === 'rate-limited' || LIMITED.test(err?.message || '');
// A song the source keeps behind a sign-in (error code "needs-account"): skipped and listed, the queue goes on.
const needsAccount = (err) => err?.code === 'needs-account';
// A short rest after each song keeps the pace gentle for the source.
const REST = () => 4000 + Math.random() * 6000;
const MIN_FREE = 5 * 1024 ** 3; // the music drive keeps 5 GB free; the queue waits below that
const sameName = (a, b) => words(a) === words(b);
const words = (s) => String(s || '').normalize('NFKD').replace(/\p{M}+/gu, '').toLowerCase().split(/[^\p{L}\p{N}]+/u).filter(Boolean).join(' ');

// Match the playlist clients even when a source id or a saved job points at a clip.
const fitsLength = (item, track) => !!track && (!(item.seconds > 0 && track.duration > 0) || Math.abs(item.seconds - track.duration) <= 12);

export async function createImports({ lib, save, bump, data, music, keepSong, sources, findKept, fetchCover, read = readLink, readIds = readSongs }) {
  const FILE = path.join(data, 'imports.json');
  const state = { jobs: [], ...await readSafe(FILE) };
  let timer = 0;
  const write = () => writeSafe(FILE, JSON.stringify(state), { copy: true }).catch((e) => console.error('import: saving failed', e));
  const persist = () => {
    clearTimeout(timer);
    timer = setTimeout(write, 300);
  };
  // A song being fetched when the home stopped is fetched again.
  // A song failed only because the source said "slow down" gets its chances back.
  for (const j of state.jobs) {
    for (const it of j.items) {
      if (it.state === 'getting') it.state = 'waiting';
      if (it.state === 'failed' && (it.limited || LIMITED.test(it.reason || ''))) { it.state = 'waiting'; delete it.reason; delete it.limited; }
      if (it.state === 'waiting') { delete it.tries; delete it.retryAt; }
    }
    if (j.state === 'done' && j.items.some((it) => it.state === 'waiting')) j.state = 'getting';
  }

  /* ------------------------------------------------------------ library */

  /** Library songs by their song key, for songs that are already here. */
  function index() {
    const m = new Map();
    for (const t of Object.values(lib.tracks)) {
      const k = songKey(t.title, t.artist);
      if (!m.has(k)) m.set(k, []);
      m.get(k).push(t);
    }
    return m;
  }
  function inLibrary(it, idx = index()) {
    if (it.trackId && fitsLength(it, lib.tracks[it.trackId])) return lib.tracks[it.trackId];
    const close = (t) => !it.seconds || !t.duration || Math.abs(t.duration - it.seconds) <= 5;
    return (idx.get(it.key) || []).find(close) || null;
  }
  const livePlaylists = () => Object.values(lib.playlists).filter((p) => !p.deleted);

  /** The playlist a link fills: the same link's, an imported one of that name, or a new one. */
  function placeFor(got) {
    const ref = `${got.source}:${got.id}`;
    const live = livePlaylists();
    const original = got.name || `${got.source} playlist`;
    let pl = live.find((p) => (p.imports || []).some((i) => i.ref === ref))
      // An imported playlist of the same name, also one renamed for a clash ("Peak (Spotify)" takes Apple Music's "Peak").
      || live.find((p) => p.imports?.length && (sameName(p.name, original) || sameName(p.clash, original)));
    const now = Date.now();
    if (!pl) {
      // Taken by a playlist that did not come from a link: both stay, the new one says where it is from.
      const clash = live.some((p) => sameName(p.name, original) && !p.imports?.length);
      pl = { id: crypto.randomUUID(), name: original, source: got.source, items: [], created: now, imports: [], ...(clash ? { clash: original } : {}) };
      lib.playlists[pl.id] = pl;
    }
    if (!pl.imports.some((i) => i.ref === ref)) pl.imports.push({ ref, source: got.source, url: got.url, name: got.name, at: now });
    pl.source = [...new Set(pl.imports.map((i) => i.source))].join(' and ');
    if (pl.clash) pl.name = `${pl.clash} (${pl.source})`;
    return pl;
  }
  /** Adds a list's songs to its playlist, each once. */
  function addItems(pl, items) {
    const have = new Set(pl.items.map((x) => songKey(x.title, x.artist)));
    let added = 0;
    for (const it of items) {
      if (have.has(it.key)) continue;
      have.add(it.key);
      pl.items.push({ title: it.title, artist: it.artist, album: it.album, seconds: it.seconds, ...(it.trackId ? { trackId: it.trackId } : {}) });
      added++;
    }
    return added;
  }
  /** Links the playlist's places to the saved songs, and drops a place that turned out to be a song it already has. */
  function link(job) {
    likeArrived(job);
    const pl = job.playlistId && lib.playlists[job.playlistId];
    if (!pl || pl.deleted) return false;
    const byKey = new Map(job.items.filter((it) => it.trackId && fitsLength(it, lib.tracks[it.trackId])).map((it) => [it.key, it.trackId]));
    let changed = false;
    const seen = new Set();
    pl.items = pl.items.filter((x) => {
      const key = songKey(x.title, x.artist);
      if (x.trackId && lib.tracks[x.trackId] && !fitsLength(x, lib.tracks[x.trackId])) {
        delete x.trackId;
        changed = true;
      }
      const candidate = byKey.get(key);
      const id = x.trackId || (fitsLength(x, lib.tracks[candidate]) && candidate);
      if (id && !x.trackId) { x.trackId = id; changed = true; }
      if (!id) return true;
      if (seen.has(id)) { changed = true; return false; }
      seen.add(id);
      return true;
    });
    // Bookkeeping, not a change by a person: just newer than what the devices have, so they take the
    // links, and older than any edit made meanwhile (a new name, a song taken out), which then wins.
    if (changed) { pl.updated = (pl.updated || 0) + 1; pl.rev = bump(); save(); }
    return changed;
  }

  /** Songs of a list of liked ones are liked here once they are here. A like given or taken back here wins. */
  function likeArrived(job) {
    if (!job.like) return;
    lib.likes ||= {};
    let any = false;
    job.items.forEach((it, i) => {
      if (it.liked || !it.trackId || !lib.tracks[it.trackId]) return;
      it.liked = true;
      // Older than any tap here, and in the order they had there.
      if (!lib.likes[it.trackId]) { lib.likes[it.trackId] = { on: true, at: job.created - 1000 - i }; any = true; }
    });
    if (any) { bump(); save(); }
  }

  /* --------------------------------------------------------------- jobs */

  /**
   * Reads a link, puts its playlist in place at once and queues the songs. Instead of a link: `songs`, Spotify
   * song ids, become the playlist `name` (Liked songs, copied in Spotify); `like` likes them here too as they
   * arrive, the first of the list on top. `get: false` leaves the songs where they are: the playlist shows them
   * as missing, to be got one by one or all at once from its page.
   */
  async function start(url, { songs, name, like = false, get = true } = {}) {
    if (songs?.length) {
      const got = await readIds(songs);
      const title = String(name || '').trim().slice(0, 200) || 'Liked on Spotify';
      return enter({ source: 'Spotify', kind: 'playlist', id: `songs:${words(title)}`, url: '', name: title, cover: null, ...got }, { like, get });
    }
    const parsed = parseLink(url);
    if (!parsed || parsed.kind === 'profile') throw Object.assign(new Error('Paste a public Spotify or Apple Music link to a playlist, album or song.'), { status: 400 });
    const running = state.jobs.find((j) => j.ref === `${parsed.source}:${parsed.id}` && j.state === 'getting');
    if (running) return running;
    return enter(await read(url), { get });
  }
  async function enter(got, { like = false, get = true }) {
    const idx = index();
    const job = {
      id: crypto.randomUUID(), url: got.url, source: got.source, kind: got.kind, ref: `${got.source}:${got.id}`,
      name: got.name, partial: !!got.partial, created: Date.now(), state: 'getting', playlistId: null,
      ...(like ? { like: true } : {}), ...(get ? {} : { left: true }),
      items: got.items.map((x) => ({ title: x.title, artist: x.artist, album: x.album, seconds: x.seconds, isrc: x.isrc, more: x.more, key: songKey(x.title, x.artist), state: 'waiting' })),
    };
    // The same song twice in one list counts once.
    const keys = new Set();
    job.items = job.items.filter((it) => !keys.has(it.key) && keys.add(it.key));
    for (const it of job.items) {
      const t = inLibrary(it, idx);
      if (t) Object.assign(it, { state: 'have', trackId: t.id });
      else if (!get) it.state = 'wanted';
    }
    if (got.kind !== 'song') {
      const pl = placeFor(got);
      job.playlistId = pl.id;
      job.playlistName = pl.name;
      job.merged = pl.imports.length > 1;
      addItems(pl, job.items);
      if (!pl.hasCover && got.cover) {
        try { if (await fetchCover(got.cover, pl.id)) pl.hasCover = true; } catch (err) { console.warn('import: no cover', err.message); }
      }
      pl.updated = Date.now();
      pl.rev = bump();
      link(job);
      save();
    }
    state.jobs.push(job);
    finishIfDone(job);
    persist();
    console.log(`import: ${got.source} ${got.kind} "${got.name}", ${job.items.length} songs, ${job.items.filter((x) => x.state === 'have').length} here already`);
    pump();
    return job;
  }

  function finishIfDone(job) {
    if (job.state !== 'getting' || job.items.some((it) => it.state === 'waiting' || it.state === 'getting')) return;
    job.state = 'done';
    job.finished = Date.now();
    link(job);
    console.log(`import: "${job.name}" done, ${count(job, 'saved')} saved, ${count(job, 'have')} here already, ${count(job, 'skipped')} skipped`);
  }
  const count = (job, s) => job.items.filter((it) => it.state === s).length;

  /* ------------------------------------------------------------- worker */

  let busy = 0, pausedUntil = 0, lowDisk = false, limited = 0, limitedBy = '';
  function next() {
    // No source to save from: nothing to do until one is added (wanted songs come back then).
    if (!sources.has('save')) return null;
    // A playlist put first gets its songs before every other list (the newest "first" wins).
    for (const job of [...state.jobs].sort((a, b) => (b.first || 0) - (a.first || 0))) {
      if (job.state !== 'getting') continue;
      const it = job.items.find((x) => x.state === 'waiting' && !(x.retryAt > Date.now()));
      if (it) return { job, it };
    }
    return null;
  }
  async function enoughSpace() {
    try {
      const s = await fsp.statfs(music);
      lowDisk = s.bavail * s.bsize < MIN_FREE;
    } catch { lowDisk = false; }
    return !lowDisk;
  }
  /** No source can save: the songs still missing stay in Wanted and the job is done for now. */
  function parkWanted() {
    for (const job of state.jobs) {
      if (job.state !== 'getting') continue;
      for (const it of job.items) if (it.state === 'waiting') { it.state = 'wanted'; delete it.retryAt; }
      finishIfDone(job);
    }
    persist();
  }
  /** A source came (or went): wanted songs are fetched now, or parked until there is one. */
  function sourcesChanged() {
    if (!sources.has('save')) { if (!busy) parkWanted(); return; }
    let any = false;
    for (const job of state.jobs) {
      if (job.left) continue; // left missing by choice
      const wanted = job.items.filter((it) => it.state === 'wanted');
      if (!wanted.length) continue;
      for (const it of wanted) it.state = 'waiting';
      job.state = 'getting';
      delete job.finished;
      any = true;
    }
    if (any) { persist(); pump(); }
  }
  function pump() {
    if (!sources.has('save')) { if (!busy) parkWanted(); return; }
    while (busy < WORKERS) {
      if (Date.now() < pausedUntil) { setTimeout(pump, pausedUntil - Date.now() + 50); return; }
      const n = next();
      if (!n) {
        // Songs waiting for a retry come back later.
        const later = state.jobs.flatMap((j) => (j.state === 'getting' ? j.items : [])).filter((x) => x.state === 'waiting' && x.retryAt);
        if (later.length && !busy) setTimeout(pump, Math.max(1000, Math.min(...later.map((x) => x.retryAt)) - Date.now()));
        return;
      }
      busy++;
      n.it.state = 'getting';
      work(n.job, n.it).then((rest) => new Promise((r) => setTimeout(r, rest ? REST() : 0))).finally(() => { busy--; persist(); pump(); });
    }
  }
  let failsInRow = 0;
  async function work(job, it) {
    try {
      const here = inLibrary(it);
      if (here) { Object.assign(it, { state: 'have', trackId: here.id }); return false; }
      if (!(await enoughSpace())) {
        it.state = 'waiting';
        pausedUntil = Date.now() + 10 * 60e3;
        console.warn('import: under 5 GB free on the music drive, waiting');
        return;
      }
      const m = await sources.match(it);
      if (m.none) { it.state = 'wanted'; return false; }
      if (!m.song) { Object.assign(it, { state: 'skipped', reason: m.skip }); return true; }
      const had = findKept(m.song);
      const track = had || await keepSong({ ...m.song, more: { ...(it.more || {}), isrc: it.isrc || it.more?.isrc || '' } }, { low: true, isrc: it.isrc, want: { title: it.title, artist: it.artist } });
      if (!fitsLength(it, track)) {
        delete it.trackId;
        Object.assign(it, { state: 'skipped', reason: 'The recording has a different length.' });
        return true;
      }
      Object.assign(it, { state: had ? 'have' : 'saved', trackId: track.id, found: `${m.song.prefix}:${m.song.id}`, fit: m.fit, got: `${m.song.artist} - ${m.song.title}` });
      delete it.reason;
      delete it.retryAt;
      failsInRow = 0;
      limited = 0;
      return !had;
    } catch (err) {
      if (needsAccount(err)) {
        Object.assign(it, { state: 'skipped', reason: err.message });
        delete it.retryAt;
        return false;
      }
      if (err.code === 'no-source') { it.state = 'wanted'; return false; }
      if (limitedErr(err)) {
        // Wait 20 minutes, then 40, 80, up to 3 hours while it keeps saying so.
        it.state = 'waiting';
        if (Date.now() >= pausedUntil) {
          limited++;
          limitedBy = `${it.artist} - ${it.title}: ${String(err.message).split('\n').filter(Boolean).at(-1)}`.slice(0, 300);
          pausedUntil = Date.now() + Math.min(180, 20 * 2 ** (limited - 1)) * 60e3;
          console.warn(`import: the source asks to slow down, waiting until ${new Date(pausedUntil).toLocaleTimeString()}`);
        }
        return false;
      }
      it.tries = (it.tries || 0) + 1;
      failsInRow++;
      console.warn(`import: "${it.title}" failed (${it.tries}):`, err.message);
      if (it.tries >= 3) Object.assign(it, { state: 'failed', reason: err.message });
      else Object.assign(it, { state: 'waiting', retryAt: Date.now() + it.tries * 60e3 });
      // Many failures in a row: the source is saying no for now; everything waits a while.
      if (failsInRow >= 6) { pausedUntil = Date.now() + 15 * 60e3; failsInRow = 0; console.warn('import: many failures in a row, waiting 15 minutes'); }
      return true;
    } finally {
      link(job);
      finishIfDone(job);
    }
  }
  pump();

  /* ------------------------------------------------------------- report */

  const brief = (it) => ({ title: it.title, artist: it.artist, ...(it.trackId ? { trackId: it.trackId } : {}), ...(it.reason ? { reason: it.reason } : {}) });
  function summary(job) {
    const by = (s) => job.items.filter((it) => it.state === s);
    return {
      id: job.id, ref: job.ref, url: job.url, source: job.source, kind: job.kind, name: job.name,
      playlistId: job.playlistId, playlistName: job.playlistName, merged: !!job.merged, partial: job.partial, first: !!job.first,
      state: job.state !== 'getting' ? job.state : lowDisk ? 'waiting for space' : Date.now() < pausedUntil ? 'waiting for the source' : job.state,
      ...(job.state === 'getting' && Date.now() < pausedUntil ? { resumes: pausedUntil, ...(limitedBy ? { limitedBy } : {}) } : {}),
      created: job.created, finished: job.finished || null,
      total: job.items.length, have: by('have').length, saved: by('saved').length,
      waiting: by('waiting').length, getting: by('getting').map(brief),
      skipped: by('skipped').map(brief), failed: by('failed').map(brief), savedSongs: by('saved').map(brief), wanted: by('wanted').length,
    };
  }
  return {
    start,
    sourcesChanged,
    /** What is still waiting to be written, written now (the home goes). */
    flush() { if (timer) { clearTimeout(timer); return write(); } },
    list: () => state.jobs.map(summary),
    summary,
    /** Tries the skipped and failed songs of a job again. */
    /** Puts an import, or every import of a playlist, ahead of all others. */
    first(id) {
      const jobs = state.jobs.filter((j) => j.id === id || j.playlistId === id);
      const now = Date.now();
      for (const j of jobs) j.first = now;
      persist();
      pump();
      return jobs.map(summary);
    },
    retry(id) {
      const job = state.jobs.find((j) => j.id === id);
      if (!job) return null;
      for (const it of job.items) if (it.state === 'failed' || it.state === 'skipped') { it.state = 'waiting'; delete it.tries; delete it.retryAt; }
      job.state = 'getting';
      finishIfDone(job);
      persist();
      pump();
      return summary(job);
    },
  };
}
