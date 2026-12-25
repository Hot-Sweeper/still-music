'use strict';
/* The shared Still packs folder (still-ecosystem plans/PACK-FORMAT.md, Where packs live):
   every Still app on this computer reads and writes the same folder, so a pack turned on in
   Still Music restyles the other Still apps at once, and theirs restyle this one.

     files/<fingerprint>.stillpack   every pack as it arrived (kept after a remove, for Undo and Go back)
     state.json                      the shared list: order, on or off, parts, option values; which packs are in
     apps/<app>.json                 this app's own list (when it does not follow the shared one) and your own values

   Saving is compare and swap (PACK-FORMAT.md, Where packs live, the same protocol as every
   Still app's host), all of it under packs/.lock: the lists are hashed again and written only when
   they still hold the bytes the page merged against (else { conflict: true } and the page, the
   kit's sharedStore, merges again); then the pack files that are not there, then each list that
   changed, through an fsynced temp file and a rename. watch() calls back when another app changed the folder;
   this app's own writes are told apart by their content. Tests and test profiles get a folder of
   their own (STILL_PACKS_DIR, or the profile's still-packs folder), never the real one. */
const path = require('node:path');
const fs = require('node:fs');
const fsp = fs.promises;
const os = require('node:os');
const crypto = require('node:crypto');
const { isDeepStrictEqual } = require('node:util');

function packsDir({ env = process.env, platform = process.platform, home = os.homedir() } = {}) {
  if (env.STILL_PACKS_DIR) return env.STILL_PACKS_DIR;
  if (env.STILL_MUSIC_PROFILE) return path.join(env.STILL_MUSIC_PROFILE, 'still-packs');
  if (platform === 'win32') return path.join(env.APPDATA || path.join(home, 'AppData', 'Roaming'), 'Still', 'packs');
  if (platform === 'darwin') return path.join(home, 'Library', 'Application Support', 'Still', 'packs');
  return path.join(env.XDG_DATA_HOME || path.join(home, '.local', 'share'), 'still', 'packs');
}

const FP = /^[0-9a-f]{64}$/;
const LOCK_STALE_MS = 10 * 1000;
const appFile = (dir, app) => path.join(dir, 'apps', `${String(app).replace(/[^a-z0-9.-]/gi, '')}.json`);
const sha = (bytes) => crypto.createHash('sha256').update(bytes || Buffer.alloc(0)).digest('hex');
/** The lists' hash: sha256 of state.json, a newline, sha256 of the app's file (empty when missing). */
const listsHash = (state, own) => `${sha(state)}\n${sha(own)}`;
const readBytes = async (p) => { try { return await fsp.readFile(p); } catch { return null; } };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** Into a temp file beside p, fsynced: renamed into place by the caller. */
async function writeTemp(p, data, mode = 0o644) {
  await fsp.mkdir(path.dirname(p), { recursive: true });
  const tmp = `${p}.${process.pid}.${crypto.randomBytes(4).toString('hex')}.tmp`;
  const fh = await fsp.open(tmp, 'w', mode);
  try { await fh.writeFile(data); await fh.sync(); } finally { await fh.close(); }
  return tmp;
}
async function writeAtomic(p, data) {
  const tmp = await writeTemp(p, data);
  try { await fsp.rename(tmp, p); } catch (e) { await fsp.rm(tmp, { force: true }); throw e; }
}
/** Whether a list says the same as the bytes there, whoever wrote those. */
function saysTheSame(text, there) {
  if (!there) return false;
  try { return isDeepStrictEqual(JSON.parse(text), JSON.parse(there.toString('utf8'))); } catch { return false; }
}

/** The folder's lock: exclusive create, the pid inside; one left over for 10 s is taken away. */
async function lock(dir, { waitMs = 2000 } = {}) {
  const p = path.join(dir, '.lock');
  const until = Date.now() + waitMs;
  await fsp.mkdir(dir, { recursive: true });
  for (;;) {
    try {
      const fh = await fsp.open(p, 'wx');
      await fh.writeFile(String(process.pid));
      await fh.close();
      return () => fsp.rm(p, { force: true });
    } catch (e) {
      if (e.code !== 'EEXIST') throw e;
      try { if (Date.now() - (await fsp.stat(p)).mtimeMs > LOCK_STALE_MS) { await fsp.rm(p, { force: true }); continue; } } catch { continue; }
      if (Date.now() > until) throw new Error('the packs folder is locked');
      await sleep(10);
    }
  }
}

/* Module approvals: packs/approvals.json, this computer's own (PACK-FORMAT.md, Safety), shared by
   every Still app here and never synced. The kit's packs/folder.mjs reads and writes it: the page
   sends only what it changed, { id: record | null }, each record with was (the record it was made
   from); under the folder's lock, through a temp file, fsync and rename, the kit's approvalAfter
   decides what the file then says, so a no said in another window meanwhile always wins. */
const APPROVALS = 'approvals.json';
const { pathToFileURL } = require('node:url');
let kitFolder = null;
const kitApprovals = () => (kitFolder ||= import(pathToFileURL(path.join(__dirname, '..', 'app', 'vendor', 'still', 'packs', 'folder.mjs')).href));
const readApprovals = async (dir) => (await kitApprovals()).readApprovals(dir);
const writeApprovals = async (dir, changes) => (await kitApprovals()).writeApprovals(dir, changes);

/** Every fingerprint a state.json names: packs that are in, and removed ones Undo can bring back (either shape). */
function fingerprints(state) {
  const out = new Set();
  for (const rec of Object.values(state?.installed || {})) if (FP.test(rec?.fingerprint || '')) out.add(rec.fingerprint);
  for (const r of Array.isArray(state?.removed) ? state.removed : []) {
    const fp = r?.installed?.fingerprint || r?.fingerprint;
    if (FP.test(fp || '')) out.add(fp);
  }
  return out;
}

function createFolder({ dir = packsDir(), app = 'still-music' } = {}) {
  const wrote = new Map(); // file -> the content this app last wrote there
  const ownRel = () => path.relative(dir, appFile(dir, app));

  /** { state, app: the two lists as text (null when missing), files: { fingerprint: Buffer }, hash, dir } */
  async function load() {
    const stateBytes = await readBytes(path.join(dir, 'state.json'));
    const appBytes = await readBytes(appFile(dir, app));
    const hash = listsHash(stateBytes, appBytes);
    let parsed = null;
    try { parsed = stateBytes ? JSON.parse(stateBytes.toString('utf8')) : null; } catch {}
    const files = {};
    for (const fp of fingerprints(parsed)) {
      try { files[fp] = await fsp.readFile(path.join(dir, 'files', `${fp}.stillpack`)); } catch { /* gone: the page keeps its entry as it is */ }
    }
    return { state: stateBytes ? stateBytes.toString('utf8') : null, app: appBytes ? appBytes.toString('utf8') : null, files, hash, dir };
  }

  /** files: pack files as { fingerprint: bytes }. state and app: the lists as text. expect: the
      hash load() gave the merge. need: fingerprints whose file the page can give when asked.
      All of it happens under packs/.lock (ROUND2-ADOPT.md, Sync, points 5 and 6): sync takes away
      pack files nobody names, so which files are there is looked at only under the lock. A file of
      need that is neither there nor in files is asked for, nothing is written:
      { missing: [fingerprint] }, and the page sends it. A list that says the same as the one there
      (as JSON: sync and the other apps lay it out in their own way) is left alone, so the time of
      the file stays the time it last changed. { ok: true, hash } (of what is on disk now),
      { conflict: true } or { missing }. */
  async function save({ state = null, app: own = null, files = {}, need = [], expect } = {}) {
    const lists = [[path.join(dir, 'state.json'), 'state.json', state], [appFile(dir, app), ownRel(), own]].filter(([, , t]) => typeof t === 'string');
    const unlock = await lock(dir);
    try {
      const there = [await readBytes(path.join(dir, 'state.json')), await readBytes(appFile(dir, app))];
      if (expect !== undefined && listsHash(...there) !== expect) return { conflict: true };
      const onDisk = (fp) => fs.existsSync(path.join(dir, 'files', `${fp}.stillpack`));
      const given = Object.fromEntries(Object.entries(files || {}).filter(([fp]) => FP.test(fp)));
      const missing = [...new Set(need || [])].filter((fp) => FP.test(fp) && !given[fp] && !onDisk(fp));
      if (missing.length) return { missing };
      for (const [fp, bytes] of Object.entries(given)) {
        // A file is named by the pack's fingerprint (paths and their sha256), not the zip's bytes:
        // the page checked it before it asked; here it only refuses to overwrite.
        if (!onDisk(fp)) await writeAtomic(path.join(dir, 'files', `${fp}.stillpack`), Buffer.from(bytes));
      }
      for (const [p, rel, text] of lists) {
        const was = there[rel === 'state.json' ? 0 : 1];
        if (saysTheSame(text, was)) { wrote.set(rel, was.toString('utf8')); continue; }
        await writeAtomic(p, text);
        wrote.set(rel, text);
      }
      return { ok: true, hash: listsHash(await readBytes(path.join(dir, 'state.json')), await readBytes(appFile(dir, app))) };
    } finally { await unlock(); }
  }

  /** Calls tell() when another app changed state.json or this app's own file, and
      tellApprovals() when approvals.json changed (another app, or this one: the page reads it again). */
  function watch(tell, tellApprovals = () => {}) {
    let timer = 0;
    const watchers = [];
    let approvalsText;
    const check = async () => {
      let a = null;
      try { a = await fsp.readFile(path.join(dir, APPROVALS), 'utf8'); } catch {}
      if (approvalsText !== undefined && a !== approvalsText) tellApprovals();
      approvalsText = a;
      for (const rel of ['state.json', ownRel()]) {
        let text = null;
        try { text = await fsp.readFile(path.join(dir, rel), 'utf8'); } catch {}
        if (text !== null && text !== wrote.get(rel)) {
          wrote.set(rel, text);
          return tell();
        }
      }
    };
    const soon = () => { clearTimeout(timer); timer = setTimeout(check, 300); };
    const start = async () => {
      // Start knowing what is there, so only changes from now on are told.
      for (const rel of ['state.json', ownRel()]) {
        try { wrote.set(rel, await fsp.readFile(path.join(dir, rel), 'utf8')); } catch {}
      }
      try { approvalsText = await fsp.readFile(path.join(dir, APPROVALS), 'utf8'); } catch { approvalsText = null; }
      for (const d of [dir, path.join(dir, 'apps')]) {
        try { await fsp.mkdir(d, { recursive: true }); watchers.push(fs.watch(d, soon)); } catch {}
      }
    };
    start();
    return () => { clearTimeout(timer); for (const w of watchers) w.close(); };
  }

  return { dir, load, save, watch, readApprovals: () => readApprovals(dir), writeApprovals: (changes) => writeApprovals(dir, changes) };
}

module.exports = { packsDir, createFolder, fingerprints, listsHash, lock, LOCK_STALE_MS };
