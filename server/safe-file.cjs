// The files the home and the desktop app cannot do without (library.json, devices.json, imports.json,
// plugins.json, session.json, keep-files.json): read without ever taking a file that cannot be read
// for an empty one, and written whole or not at all.
//
// A file may have a copy beside it, <name>.bak, for the day the file itself is damaged. Small files
// write both every time (`copy`), so the copy never says anything the file no longer does (a device
// that disconnected). library.json is too big for that: its copy is made at a start that read it well.
'use strict';
const fs = require('node:fs/promises');
const path = require('node:path');

/** Tried again for about three seconds: on Windows a virus scanner or a backup holds a file for a moment. */
async function patiently(work, giveUp) {
  for (const wait of [100, 200, 400, 800, 1600]) {
    try { return await work(); } catch (err) { if (giveUp(err)) throw err; }
    await new Promise((r) => setTimeout(r, wait));
  }
  return work();
}
const missing = (err) => err.code === 'ENOENT';
/** Onto a file somebody has open: Windows says no until they close it. */
const rename = (from, to) => patiently(() => fs.rename(from, to), (err) => !['EPERM', 'EACCES', 'EBUSY'].includes(err.code));

/** The object in a file, null when there is no file. A cut off file throws DAMAGED, one that cannot be opened its own error. */
async function read(file) {
  let text;
  try { text = await patiently(() => fs.readFile(file, 'utf8'), missing); } catch (err) {
    if (missing(err)) return null;
    throw Object.assign(new Error(`${file} cannot be opened (${err.code || err.message}). It was left as it is.`), { code: err.code });
  }
  try {
    const value = JSON.parse(text);
    if (value && typeof value === 'object') return { value, text };
  } catch { /* said below */ }
  throw Object.assign(new Error(`${file} is damaged and there is no good copy of it. Nothing was changed.`), { code: 'DAMAGED' });
}

/**
 * What `file` holds, null when it was never written. Only a missing file is an empty one: a file
 * that cannot be opened throws, a damaged one gives its copy, and throws when that is no good either.
 *   copy: false   the file has no copy (a config the person writes)
 *   gone: 'new'   the file taken away means a fresh start, whatever its copy says
 *   renew: true   a good file makes the copy anew; a damaged one is kept as <name>.damaged
 */
async function readSafe(file, { copy = true, gone = 'copy', renew = false } = {}) {
  const bak = `${file}.bak`;
  let found, damaged = null;
  try { found = await read(file); } catch (err) {
    if (!copy || err.code !== 'DAMAGED') throw err;
    damaged = err;
  }
  if (found) {
    if (renew) await writeSafe(bak, found.text).catch((err) => console.warn(`no copy of ${path.basename(file)}:`, err.message));
    return found.value;
  }
  if (!copy || (!damaged && gone === 'new')) return null;
  const kept = await read(bak).catch((err) => { throw damaged && err.code === 'DAMAGED' ? damaged : err; });
  if (!kept) { if (damaged) throw damaged; return null; }
  console.warn(`${path.basename(file)} is ${damaged ? 'damaged' : 'gone'}, its copy ${path.basename(bak)} is used`);
  if (damaged && renew) await fs.copyFile(file, `${file}.damaged`).catch(() => {});
  return kept.value;
}

async function put(file, data) {
  const tmp = `${file}.${process.pid}.tmp`;
  try {
    const f = await fs.open(tmp, 'w');
    // On the disk before it takes the old one's place: a power cut leaves one of the two, whole.
    try { await f.writeFile(data); await f.sync(); } finally { await f.close(); }
    await rename(tmp, file);
  } catch (err) { await fs.rm(tmp, { force: true }).catch(() => {}); throw err; }
}

const lanes = new Map(); // file → { busy, next }: one write at a time, at most one waiting
/** Writes a file whole. While one is being written a single other waits, with the newest words. `copy`: its .bak too. */
function writeSafe(file, data, { copy = false } = {}) {
  const lane = lanes.get(file) || { busy: Promise.resolve(), next: null };
  lanes.set(file, lane);
  if (lane.next) { lane.next.data = data; return lane.next.done; }
  const mine = lane.next = { data, done: null };
  mine.done = lane.busy.then(async () => {
    lane.next = null;
    await put(file, mine.data);
    if (copy) await put(`${file}.bak`, mine.data).catch((err) => console.warn(`no copy of ${path.basename(file)}:`, err.message));
  });
  lane.busy = mine.done.catch(() => {}).then(() => { if (!lane.next) lanes.delete(file); });
  return mine.done;
}
/** Resolves once nothing is being written any more (before the home goes). */
const allWritten = async () => { while (lanes.size) await Promise.all([...lanes.values()].map((l) => l.busy)); };

module.exports = { readSafe, writeSafe, allWritten, rename };
