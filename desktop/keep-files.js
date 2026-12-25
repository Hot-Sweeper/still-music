// Songs kept on this computer (app.js, "Keep on this computer"): copies of songs from home in
// one folder, the system's Music folder's "Still Music" unless another was picked in Settings.
//
// The folder may hold files of the person's own (an old "Still Music" folder, music copied in
// by hand). They are never overwritten, adopted or deleted: every copy this app makes is
// written down in keep-files.json (in the app's own data), a new copy takes a free name, and
// only a copy written down there can be removed or moved. A download resumes from its .part,
// also after a restart; pausing aborts it and keeps the .part.
'use strict';
const fs = require('node:fs/promises');
const { constants, createWriteStream } = require('node:fs');
const path = require('node:path');
const { Readable } = require('node:stream');
const { pipeline } = require('node:stream/promises');
const { readSafe, writeSafe } = require('../server/safe-file.cjs');

const safeName = (s) => String(s || '').replace(/[<>:"/\\|?*\x00-\x1f]/g, ' ').replace(/\s+/g, ' ').trim().replace(/[. ]+$/, '').slice(0, 120) || 'Unknown';
const inside = (dir, p) => { const r = path.relative(dir, p); return !!r && !r.startsWith('..') && !path.isAbsolute(r); };
const there = (p) => fs.lstat(p).then(() => true, () => false);

function createKeepFiles({ conf, music, fetch: get = globalThis.fetch }) {
  let book = null; // { files: { [absolute path]: { id, size, done } } }
  let opening = null;
  const current = new Set(); // downloads under way, so pausing can stop them

  /** Read once. One that cannot be opened right now is tried again at the next call, never taken for an empty one. */
  const open = () => opening ||= (async () => {
    const read = await readSafe(conf).catch((err) => { if (err.code !== 'DAMAGED') throw err; console.warn('keep-files.json', err.message); return null; });
    return book = read?.files && typeof read.files === 'object' ? read : { files: {} };
  })().catch((err) => { opening = null; throw err; });
  /** Written whole, with its copy, one write after the other (server/safe-file.cjs). */
  const keep = () => fs.mkdir(path.dirname(conf), { recursive: true })
    .then(() => writeSafe(conf, JSON.stringify(book), { copy: true })).catch((err) => console.warn('keep-files.json', err));
  const ours = async (p) => !!(await open()).files[p];

  /** "<name> (2).mp3", "(3)", ...: a name nobody has, neither as a file nor as a download. */
  async function freeName(folder, name) {
    const b = await open();
    for (let n = 1; n < 10000; n++) {
      const p = path.join(folder, n === 1 ? name : name.replace(/(\.[^.\\/]+)?$/, ` (${n})$1`));
      if (b.files[p]) continue;
      if (!(await there(p)) && !(await there(`${p}.part`))) return p;
    }
    throw new Error('no free name');
  }

  return {
    defaultDir: () => path.join(music, 'Still Music'),
    /** Free bytes where songs go. `create`: the folder may not be there yet (the default one); the drive under it counts. */
    async free(dir, { create = false } = {}) {
      try {
        let at = dir;
        if (create) while (!(await there(at)) && path.dirname(at) !== at) at = path.dirname(at);
        if (!(await fs.stat(at)).isDirectory()) return null;
        await fs.access(at, constants.W_OK);
        const s = await fs.statfs(at);
        return s.bavail * s.bsize;
      } catch { return null; }
    },
    /** Copies made before keep-files.json (Settings' old folder): written down, if they are inside it and there. */
    async own(dir, list) {
      const b = await open();
      let any = false;
      for (const { id, path: p, size } of list || []) {
        if (!dir || !p || !inside(dir, p) || b.files[p] || !(await there(p))) continue;
        b.files[p] = { id, size: size || null, done: true };
        any = true;
      }
      if (any) await keep();
      return any;
    },
    /** One song from home into the folder. Resolves { path } or { gone } (home has it no more). */
    async get({ base, token, id, dir, artist, file, size }) {
      const b = await open();
      const folder = path.join(dir, safeName(artist || 'Unknown artist'));
      // A copy begun or finished before (a restart, a pause) goes on under its own name.
      let target = Object.keys(b.files).find((p) => b.files[p].id === id && inside(dir, p)) || null;
      if (target && b.files[target].done) {
        const st = await fs.stat(target).catch(() => null);
        if (st && (!size || st.size === size)) return { path: target };
        delete b.files[target];
        target = null;
      }
      if (!target) {
        await fs.mkdir(folder, { recursive: true });
        target = await freeName(folder, safeName(file || id));
        b.files[target] = { id, size: size || null, done: false };
        await keep();
      }
      const part = `${target}.part`;
      const have = (await fs.stat(part).catch(() => null))?.size || 0;
      const stop = new AbortController();
      current.add(stop);
      try {
        const r = await get(`${base}/api/songs/${id}`, {
          headers: { authorization: `Bearer ${token}`, ...(have ? { range: `bytes=${have}-` } : {}) },
          signal: AbortSignal.any([stop.signal, AbortSignal.timeout(60 * 60000)]),
        });
        if (r.status === 404) { await fs.rm(part, { force: true }); delete b.files[target]; await keep(); return { gone: true }; }
        if (r.status !== 200 && r.status !== 206) throw new Error(`home said ${r.status}`);
        await fs.mkdir(path.dirname(target), { recursive: true });
        await pipeline(Readable.fromWeb(r.body), createWriteStream(part, { flags: r.status === 206 ? 'a' : 'w' }), { signal: stop.signal });
      } finally { current.delete(stop); }
      const got = (await fs.stat(part)).size;
      if (size && got !== size) { if (got > size) await fs.rm(part, { force: true }); throw new Error(`got ${got} of ${size} bytes`); }
      // A file of the same name put there meanwhile is not ours: this copy takes another name.
      if (await there(target)) {
        delete b.files[target];
        target = await freeName(path.dirname(target), path.basename(target));
      }
      await fs.rename(part, target);
      b.files[target] = { id, size: got, done: true };
      await keep();
      return { path: target };
    },
    /** Stops every download under way (pause, a song that needs the line); their .part files stay. */
    abort() { for (const c of current) c.abort(); return current.size; },
    /** Deletes a copy this app made, never anything else. */
    async drop(dir, p) {
      if (!dir || !p || !inside(dir, p) || !(await ours(p))) return false;
      await fs.rm(p, { force: true });
      await fs.rm(`${p}.part`, { force: true });
      delete book.files[p];
      await keep();
      await fs.rmdir(path.dirname(p)).catch(() => {}); // the artist folder, once empty
      return true;
    },
    /** A new folder: copies this app made move along instead of downloading again. */
    async move(from, to, p) {
      if (!from || !to || !p || !inside(from, p) || !(await ours(p))) return null;
      const rel = path.relative(from, p);
      await fs.mkdir(path.dirname(path.join(to, rel)), { recursive: true });
      const next = await freeName(path.dirname(path.join(to, rel)), path.basename(rel));
      try { await fs.rename(p, next); } catch (err) {
        if (err.code !== 'EXDEV') throw err;
        await fs.copyFile(p, next, constants.COPYFILE_EXCL);
        await fs.rm(p, { force: true });
      }
      book.files[next] = { ...book.files[p] };
      delete book.files[p];
      await keep();
      await fs.rmdir(path.dirname(p)).catch(() => {});
      return next;
    },
    /**
     * What the person asked to keep (all, songs, albums, playlists, removed ones, paused), written at
     * once: the page's own storage is written lazily and a hard stop can lose its last words.
     * With `next` it is replaced; it always resolves what is kept now (null before the first).
     */
    async ask(next) {
      const b = await open();
      if (next && typeof next === 'object') { b.ask = { ...next, at: Date.now() }; await keep(); }
      return b.ask || null;
    },
    /** Whether a path is a copy this app made (tests, Settings). */
    ours,
    safeName,
  };
}

module.exports = { createKeepFiles, safeName };
