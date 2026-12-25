// Music sources: the plugins of kind "music-source" that are on, in the order
// the person put them. Everything past the library goes through here: search,
// albums and artists, listening before keeping (stream), saving into the
// library (save) and finding the song a list wants (match). The home ships
// with no source; without one, search shows only the library and missing
// songs stay in Wanted.
//
// A source names its songs with its own ids and a short prefix (its manifest's
// idPrefix). Answers carry both: { id, prefix, source } on every song, so a
// later "stream this id" or "save this song" reaches the source that found it.

import path from 'node:path';
import { matchSong } from './links.mjs';

const KIND = 'music-source';
const SONG_ID = /^[\w.~-]{1,80}$/;

/* What a plugin may say about a song (still-ecosystem/plugins/SPEC.md, Song objects, and what its own save()
   gets back), each only as what it is: a plugin hands on what a website told it, so a track number is a number
   here and never markup, and a field nobody knows stays behind. */
const SONG_FIELDS = {
  text: ['title', 'artist', 'album', 'albumId', 'artistId', 'channel', 'upload'],
  number: ['duration', 'n', 'year'],
  flag: ['explicit', 'video'],
};
function plainFields(s) {
  const out = { title: '', artist: '' };
  for (const k of SONG_FIELDS.text) if (typeof s[k] === 'string' || typeof s[k] === 'number') out[k] = String(s[k]).slice(0, 500);
  for (const k of SONG_FIELDS.number) if (s[k] != null && s[k] !== '' && Number.isFinite(+s[k])) out[k] = +s[k];
  for (const k of SONG_FIELDS.flag) if (typeof s[k] === 'boolean') out[k] = s[k];
  if (typeof s.cover === 'string' && /^(https?:\/\/|data:image\/)/i.test(s.cover)) out.cover = s.cover;
  if (Array.isArray(s.artistIds)) out.artistIds = s.artistIds.filter((x) => typeof x === 'string').slice(0, 50).map((x) => x.slice(0, 200));
  return out;
}

export function createSources({ plugins }) {
  // Which source found a song id, for calls that bring only the id (stream, warm).
  const owners = new Map();
  const own = (id, src) => {
    owners.delete(id);
    owners.set(id, src);
    if (owners.size > 5000) owners.delete(owners.keys().next().value);
  };
  /** Sources that are on, in order: { id, name, prefix, caps, running }. */
  function list() {
    return plugins.active(KIND).map(({ id, manifest, running }) => ({ id, name: manifest.name, prefix: manifest.idPrefix, caps: manifest.capabilities, running }));
  }
  const withCap = (cap) => list().filter((s) => s.caps.includes(cap));
  const byId = (id) => list().find((s) => s.id === id) || null;
  /** The source a song belongs to: named in it, remembered from an answer, or the first that can. */
  function sourceOf(song, cap) {
    const named = song?.source && byId(song.source);
    if (named && named.caps.includes(cap)) return named;
    const remembered = song?.id && byId(owners.get(song.id));
    if (remembered && remembered.caps.includes(cap)) return remembered;
    return withCap(cap)[0] || null;
  }
  /** Marks songs with their source, so the app and later calls know where they are from. */
  function mark(src, songs) {
    return (Array.isArray(songs) ? songs : []).filter((s) => s && SONG_ID.test(String(s.id || ''))).map((s) => {
      own(s.id, src.id);
      return { ...plainFields(s), id: String(s.id), prefix: src.prefix, source: src.id };
    });
  }
  /** Tries each source with the capability in order until one answers. */
  async function firstAnswer(cap, fn) {
    let lastErr = null;
    for (const src of withCap(cap)) {
      try { return { src, value: await fn(src) }; } catch (err) { lastErr = err; console.warn(`source ${src.id}: ${cap} failed: ${err.message}`); }
    }
    if (lastErr) throw lastErr;
    return { src: null, value: null };
  }

  /** Search: the first source that answers (in the order set in Settings). */
  async function search(q, n = 24) {
    const { src, value } = await firstAnswer('search', (s) => plugins.call(s.id, 'search', { q, n }, { timeout: 20000 }));
    return { songs: src ? mark(src, value) : [], source: src ? { id: src.id, name: src.name } : null };
  }
  async function album({ id, title, artist, source, background = false }) {
    const srcs = source && byId(source) ? [byId(source)] : withCap('album');
    for (const src of srcs) {
      try {
        const a = await plugins.call(src.id, 'album', { id: id || null, title: title || '', artist: artist || '', ...(background ? { background: true } : {}) }, { timeout: 25000 });
        if (a) return { ...a, source: src.id, tracks: mark(src, a.tracks), versions: a.versions || [] };
      } catch (err) { console.warn(`source ${src.id}: album failed: ${err.message}`); }
    }
    return null;
  }
  async function artist({ id, name, source }) {
    const srcs = source && byId(source) ? [byId(source)] : withCap('artist');
    for (const src of srcs) {
      try {
        const a = await plugins.call(src.id, 'artist', { id: id || null, name: name || '' }, { timeout: 25000 });
        if (a) return { ...a, source: src.id, top: mark(src, a.top) };
      } catch (err) { console.warn(`source ${src.id}: artist failed: ${err.message}`); }
    }
    return null;
  }
  async function faces(names) {
    const src = withCap('faces')[0];
    if (!src) return names.map(() => null);
    try {
      const got = await plugins.call(src.id, 'faces', { names }, { timeout: 30000 });
      return names.map((_, i) => got?.[i] || null);
    } catch { return names.map(() => null); }
  }

  /* -------------------------------------------------------------- streams
     Listening before keeping: the source fetches the song into its temp folder
     and the home plays it to the device while it is still arriving. The source
     says where the file is and how big it will be; it tells when it is done
     with an event ("stream", { id, done, failed, size }). */
  const streams = new Map(); // `${source}:${id}` → { file, size, type, done, failed }
  plugins.on((pid, name, data) => {
    if (name !== 'stream' || !data?.id) return;
    const s = streams.get(`${pid}:${data.id}`);
    if (!s) return;
    if (data.size) s.size = +data.size;
    if (data.done) s.done = true;
    if (data.failed) { s.failed = true; s.done = true; }
  });
  /** A file a plugin points at must be in its own folders, never anywhere else on this machine. */
  function inside(pid, file) {
    if (typeof file !== 'string' || !file) return null;
    const f = path.resolve(file);
    for (const root of [plugins.paths.temp(pid), plugins.paths.data(pid)]) if (f.startsWith(path.resolve(root) + path.sep)) return f;
    return null;
  }
  async function stream(id) {
    if (!SONG_ID.test(id || '')) throw new Error('not a song');
    const src = sourceOf({ id }, 'stream');
    if (!src) throw Object.assign(new Error('No source can play this'), { status: 404 });
    const got = await plugins.call(src.id, 'stream', { id }, { timeout: 150000 });
    const file = inside(src.id, got?.file);
    if (!file) throw new Error('The source gave no file');
    const key = `${src.id}:${id}`;
    const had = streams.get(key);
    const s = had && had.file === file ? had : { file };
    Object.assign(s, { size: +got.size || s.size || 0, type: String(got.type || 'audio/webm'), done: !!got.done || !!s.done, failed: !!got.failed });
    streams.set(key, s);
    if (streams.size > 300) streams.delete(streams.keys().next().value);
    return s;
  }
  function warm(ids) {
    const by = new Map();
    for (const id of ids) {
      const src = sourceOf({ id }, 'stream');
      if (!src) continue;
      if (!by.has(src.id)) by.set(src.id, []);
      by.get(src.id).push(id);
    }
    for (const [pid, list] of by) plugins.call(pid, 'warm', { ids: list }, { timeout: 5000 }).catch(() => {});
  }

  /* ---------------------------------------------------------------- saving */

  /**
   * Has the source save a song: it fetches and tags it in its temp folder and
   * says where the file is. The home moves it into the library.
   * Returns { file, cover, title, artist, album, format, quality, prefix, source }.
   */
  async function save(song, { low = false, more = null, onProgress = null } = {}) {
    const src = sourceOf(song, 'save');
    if (!src) throw Object.assign(new Error('No source can save songs'), { code: 'no-source' });
    const got = await plugins.call(src.id, 'save', { song: { ...song, ...(more ? { more } : {}) }, low }, {
      timeout: 15 * 60e3,
      onEvent: (name, data) => { if (name === 'progress') try { onProgress?.(data.phase, data.p); } catch { /* only a listener */ } },
    });
    const file = inside(src.id, got?.file);
    if (!file) throw new Error('The source saved no file');
    return {
      file, cover: inside(src.id, got.cover), prefix: src.prefix, source: src.id,
      title: String(got.title || song.title || 'Unknown'), artist: String(got.artist || song.artist || ''), album: String(got.album || song.album || ''),
      format: String(got.format || ''), quality: String(got.quality || ''), lyrics: !!got.lyrics,
    };
  }

  /**
   * The song a list wants, from the first source that can save: its own match
   * when it has one, else the home's rules (match.js) over its search and its
   * albums and artists. { song, fit } or { skip: reason }.
   */
  async function match(want) {
    const src = withCap('save')[0];
    if (!src) return { skip: 'No source to save from', none: true };
    if (src.caps.includes('match')) {
      const m = await plugins.call(src.id, 'match', { want }, { timeout: 60000 });
      return m?.song ? { song: mark(src, [m.song])[0], fit: m.fit || 1 } : { skip: m?.skip || `No matching song on ${src.name}` };
    }
    const search = async (q, n) => mark(src, await plugins.call(src.id, 'search', { q, n }, { timeout: 20000 }));
    const catalogue = {
      artist: src.caps.includes('artist') ? async (name) => artist({ name, source: src.id }) : async () => null,
      album: src.caps.includes('album') ? async (id) => album({ id, source: src.id }) : async () => null,
    };
    return matchSong(want, search, catalogue, src.name);
  }

  return { list, withCap, search, album, artist, faces, stream, warm, save, match, has: (cap) => withCap(cap).length > 0, owner: (id) => owners.get(id) };
}
