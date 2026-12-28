#!/usr/bin/env node
// Still Music home: one library for all your devices.
//
// Runs on the machine that keeps the music. It listens on 127.0.0.1
// only; `tailscale serve --bg --https=4747 http://127.0.0.1:4747` puts it on
// the tailnet with a real certificate and tells it who is asking
// (Tailscale-User-Login). Only the owner of this machine's Tailscale login
// gets in: your Tailscale sign in is the login, there is no password.
//
//   GET  /api/hello                 name, song count (no token)
//   POST /api/pair                  a token for this device
//   DELETE /api/pair                forget this device's token (Disconnect)
//   GET  /api/devices               the devices connected here, by name (the computer watches it while its code is scanned)
//   GET  /api/library?since=rev     what changed since rev
//   POST /api/discover             find releases and suggestions through enabled sources
//   GET  /api/suggestions?device=   what was found lately, looked for by the home or a computer of yours (suggestions.mjs)
//   POST /api/recommend            rank library embeddings with a paired device’s temporary votes
//   POST /api/changes               likes, archived songs, playlists, what a device heard, sound settings,
//                                   shuffle memory (played, rounds, goosebumps hits: app/shuffle.js),
//                                   the icons picked for devices (app/device-icons.js)
//   PUT  /api/songs/:id             upload a song (body = the file)
//   GET  /api/songs/:id             the file, with Range
//   GET  /api/songs/:id/cover       its artwork
//   GET  /api/songs/:id/drawn       its drawn cover (no artwork: drawn from its sound by a device), ?s= small copies
//   POST /api/songs/:id/drawn       a device's drawing { v, key, image: base64 webp }: kept only when home has none
//   DELETE /api/songs/:id           delete it everywhere (the file goes to "<music>/.Still Music trash")
//   GET  /api/files                 every song file, light: what devices mirror
//   GET  /api/places?ids=a,b        which of your devices keep these songs (places.mjs, docs/song-places.md);
//                                   a device tells it with POST /api/changes { keeps }
//   GET  /api/models/<repo>/<file>  a listening model file for phones that hear songs themselves, with Range
//   POST /api/scan                 look for new files in the music folder
//   POST /api/import { url }        import a public Spotify or Apple Music playlist, album or song
//                                   (also { songs, name, like }: copied Spotify songs; get: false leaves them missing)
//   POST /api/import/look { text }  what a pasted text offers: a profile's playlists, links, copied songs
//   GET  /api/import                every import and how far it is (saved, skipped songs)
//   POST /api/import/:id/retry      try its skipped and failed songs again
//   POST /api/import/:id/first      get this import's songs (or a playlist's, by its id) before all others
//   GET  /api/playlists/:id/cover   a playlist's own cover (imported ones)
//   GET  /api/web/sources          the music source plugins that are on, in order
//   GET  /api/web/search?q         songs from the first source that answers (none: { songs: [], sources: 0 })
//   GET  /api/web/stream/:id       listen before keeping (POST warms it up), with Range
//   POST /api/web/get {song}       save a found song into the library
//   GET  /api/web/album?id|title&artist   a whole album from a source, kept songs marked
//   POST /api/web/warm {ids}       start fetching these found songs (the page being looked at)
//   GET  /api/web/progress         songs being saved now: { fetching: [{ id, phase, p, want? }] },
//                                   phase finding | downloading (p = 0..1 of the bytes) | saving
//   GET  /api/web/artist?id|name           an artist: top songs, albums, singles, artists like them
//   GET  /api/web/faces?names=a|b|c        up to 16 artists' faces { id, name, image } (or null), in order
//   /api/plugins/...               add, look at, switch, order, set up, update, share and remove
//                                   plugins (plugins.mjs; still-ecosystem/plugins/SPEC.md)
//   GET  /api/plugins/:id/account  a source's account (its cookies.txt) for the owner's own devices;
//                                   /api/library names each one with its rev and, once its service was asked,
//                                   whether it still works ({ accounts: { id: { rev, prefix, state, premium, checked } } })
//   GET  /api/live, GET|PUT /api/session, POST /api/command
//                                   Still Connect: what you listen to, on every device (connect.mjs)
//   GET  /app                       download page for the Android app
//   GET  /app/still-music.apk|.json the newest build and its note (data/app/, else the public release; release.mjs)
//   GET  /app/whatsnew.json, /app/whatsnew/<picture> What's new for that build (data/app/, release.mjs)
//   GET  /                          the app itself
//
// No dependencies. Node 20 or newer.

import { discoverAtHome } from './discover.mjs';
import { openProfile } from './profile.mjs';
import { createSuggestions } from './suggestions.mjs';
import { homeListening } from './listen.mjs';
import { rankAtHome } from './recommend.mjs';
import { PLACES_V, nameNow, takeKeeps, placesOf, seenNow } from './places.mjs';
import http from 'node:http';
import net from 'node:net';
import fs from 'node:fs';
import fsp from 'node:fs/promises';
import path from 'node:path';
import os from 'node:os';
import crypto from 'node:crypto';
import { execFile } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { mergeMeasurements } from '../app/edge-sync.js';
import { readTags } from '../app/tags.js';
import { versionOf } from '../app/importers.js';
import { cleanAdjust, newerAdjust } from '../app/adjust.js';
import { mergeMemory } from '../app/shuffle.js';
import { mergeIcons } from '../app/device-icons.js';
import { oldFolder, ownFolder } from '../desktop/listening-files.js';
import { createImports } from './imports.mjs';
import { lookAt } from './links.mjs';
import { createPlugins } from './plugins.mjs';
import { supportsAccount } from '../app/plugin-capabilities.js';
import { createSources } from './sources.mjs';
import { createConnect } from './connect.mjs';
import { releaseNotes, releaseFile, publicRelease } from './release.mjs';
import { readSafe, writeSafe, allWritten, rename } from './safe-file.cjs';
import { fileKey, isGone, sameSong, joinDoubles } from './song-files.mjs';
import { Readable, pipeline } from 'node:stream';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const APP = path.join(HERE, '..', 'app');
const conf = {
  port: 4747,
  music: path.join(os.homedir(), 'Music'),
  data: path.join(HERE, 'data'),
  name: os.hostname(),
  owner: null,
  ...await readSafe(path.join(HERE, 'home.config.json'), { copy: false }),
};
if (process.env.STILL_MUSIC_LIBRARY) conf.music = process.env.STILL_MUSIC_LIBRARY;
if (process.env.STILL_MUSIC_DATA) conf.data = process.env.STILL_MUSIC_DATA;
if (process.env.STILL_MUSIC_PORT) conf.port = +process.env.STILL_MUSIC_PORT;
if (process.env.STILL_MUSIC_NAME) conf.name = process.env.STILL_MUSIC_NAME;
if (process.env.STILL_MUSIC_OWNER) conf.owner = process.env.STILL_MUSIC_OWNER;
if (process.env.STILL_MUSIC_HOSTS) conf.hosts = process.env.STILL_MUSIC_HOSTS.split(',');
// The listening files where the desktop keeps them (desktop/listening-files.js), when it runs on this machine
// too. The home only reads them, it never downloads any.
conf.models = process.env.STILL_MUSIC_MODELS || conf.models || (fs.existsSync(oldFolder()) ? oldFolder() : ownFolder());
// Started by the desktop app, as this computer's own home: it ends with the app.
const HOSTED = process.env.STILL_MUSIC_HOSTED === '1' && !!process.send;
const UPLOADS = 'Still Music';
const TRASH = '.Still Music trash'; // deleted songs; a dot folder, so scans skip it
const AUDIO = /\.(mp3|flac|wav|m4a|aac|alac|ogg|oga|opus|aiff?|wma)$/i;
const TYPES = { mp3: 'audio/mpeg', flac: 'audio/flac', wav: 'audio/wav', m4a: 'audio/mp4', aac: 'audio/aac', alac: 'audio/mp4', ogg: 'audio/ogg', oga: 'audio/ogg', opus: 'audio/ogg', aif: 'audio/aiff', aiff: 'audio/aiff', wma: 'audio/x-ms-wma' };
const STATIC = { html: 'text/html; charset=utf-8', js: 'text/javascript; charset=utf-8', css: 'text/css; charset=utf-8', svg: 'image/svg+xml', woff2: 'font/woff2', png: 'image/png', json: 'application/json' };
// What a device may tell the home about a song it has heard or measured.
const HEARD = ['duration', 'loud', 'peakDb', 'edges', 'feel', 'peaks', 'clap', 'eg', 'name', 'heardFailed', 'title', 'artist', 'album'];
// A song's own sound settings (app/adjust.js): kept apart from HEARD, since the newest `at` wins, not the last word.
const KEPT = [...HEARD, 'adjust'];

await fsp.mkdir(conf.data, { recursive: true });
await fsp.mkdir(path.join(conf.data, 'covers'), { recursive: true });
/* Covers at the size a screen shows them: a 48 px row gets a 128 px JPEG of a
   few KB, not the 600 KB original. Made once with ffmpeg at low priority, two
   at a time, kept in covers/thumbs and remade when the original changes. */
const THUMBS = path.join(conf.data, 'covers', 'thumbs');
await fsp.mkdir(THUMBS, { recursive: true });
const THUMB_SIZES = [128, 480];
// A song keeps the first finished picture. Thumbnails derive from that file.
// Parallel uploads share one write, even if the two devices use different engines.
const drawingWrites = new Map();
const DRAWN = path.join(conf.data, 'drawn');
await fsp.mkdir(path.join(DRAWN, 'thumbs'), { recursive: true });
const DRAWN_V = 1; // what this home knows of drawings (told to devices in /api/library)
const thumbJobs = new Map();
// No ffmpeg on this computer (Windows brings none): said once, then covers go out
// in full size until the next start, instead of failing for every cover and size.
let noFfmpeg = false;
let thumbBusy = 0;
const thumbQueue = [];
const thumbSlot = () => (thumbBusy < 2 ? (thumbBusy++, Promise.resolve()) : new Promise((r) => thumbQueue.push(r)));
const thumbFree = () => { const n = thumbQueue.shift(); if (n) n(); else thumbBusy--; };
async function thumb(id, s, dir = path.join(conf.data, 'covers'), thumbs = THUMBS) {
  const src = path.join(dir, id), out = path.join(thumbs, `${id}-${s}.jpg`);
  const [i, o] = await Promise.all([fsp.stat(src).catch(() => null), fsp.stat(out).catch(() => null)]);
  if (!i) return null;
  // A cover that is small already is sent as it is.
  if (o && o.mtimeMs >= i.mtimeMs) return o.size < i.size ? out : null;
  if (noFfmpeg) return null;
  if (!thumbJobs.has(out)) {
    thumbJobs.set(out, (async () => {
      await thumbSlot();
      const tmp = `${out}.part.jpg`;
      try {
        await new Promise((ok, fail) => {
          const child = execFile(conf.ffmpeg || 'ffmpeg', ['-v', 'error', '-y', '-i', src,
            '-vf', `scale=${s}:${s}:force_original_aspect_ratio=increase:flags=lanczos,crop=${s}:${s}`,
            '-frames:v', '1', '-q:v', '3', tmp], { timeout: 20000, windowsHide: true }, (err) => (err ? fail(err) : ok()));
          try { os.setPriority(child.pid, 19); } catch {}
        });
        await fsp.rename(tmp, out);
        return (await fsp.stat(out)).size < i.size ? out : null;
      } catch (err) {
        if (err.code === 'ENOENT' && String(err.syscall).startsWith('spawn')) {
          if (!noFfmpeg) console.warn('No ffmpeg on this computer: covers are sent in full size, small ones are not made.');
          noFfmpeg = true;
        } else console.warn(`cover ${id} at ${s}: ${err.message}`);
        await fsp.rm(tmp, { force: true });
        return null;
      } finally { thumbFree(); thumbJobs.delete(out); }
    })());
  }
  return thumbJobs.get(out);
}
// Songs listened to before anyone kept them now live in each source plugin's own
// temp folder; the old shared folder is cleared away.
await fsp.rm(path.join(conf.data, 'previews'), { recursive: true, force: true });

/* ------------------------------------------------------------------ store */

const LIB = path.join(conf.data, 'library.json');
const DEV = path.join(conf.data, 'devices.json');
// A library that cannot be read is never an empty one: the home stops instead (safe-file.cjs), and nothing is lost.
const stop = (err) => { console.error(`The home does not start: ${err.message}`); process.exit(1); };
const lib = { rev: 0, tracks: {}, playlists: {}, likes: {}, archived: {}, icons: {}, ...await readSafe(LIB, { renew: true }).catch(stop) };
// Taken away, it means that no device gets in any more, so its copy does not count then.
const devices = await readSafe(DEV, { gone: 'new' }).catch(stop) || {};
const writeDevices = () => writeSafe(DEV, JSON.stringify(devices, null, 1), { copy: true });
// What devices keep and when they were last heard from (places.mjs) go in devices.json too, gently.
let devTimer = 0;
function saveDevices() {
  clearTimeout(devTimer);
  devTimer = setTimeout(() => writeDevices().catch((e) => console.error('saving devices failed', e)), 2000);
}
// Any change writes the whole library, a tenth of a gigabyte once thousands of songs were heard. Played
// times and rounds come with every song, so they alone wait up to a minute and go together.
const PLAYED_WAIT = 60e3;
let saveTimer = null;
function saveNow() {
  clearTimeout(saveTimer);
  saveTimer = null;
  return writeSafe(LIB, JSON.stringify(lib)).catch((e) => { console.error('saving failed, again in a minute', e); save(PLAYED_WAIT); });
}
function save(wait = 400) {
  if (wait > 400 && saveTimer) return; // one is due anyway, by then at the latest
  clearTimeout(saveTimer);
  saveTimer = setTimeout(saveNow, wait);
}
// Every change tells the open devices on their live line (Connect): the first of a burst at once
// (right after the request that made it has written all of its changes), the rest once the burst
// has been quiet for 150 ms, and only if it went past what was told.
let revTimer = null, tellRev = null, revQuiet = true, revTold = 0;
const tellNow = () => { if (lib.rev > revTold) { revTold = lib.rev; tellRev?.(lib.rev); } };
const bump = () => {
  if (revQuiet) { revQuiet = false; setImmediate(tellNow); }
  clearTimeout(revTimer);
  revTimer = setTimeout(() => { revQuiet = true; tellNow(); }, 150);
  return ++lib.rev;
};

/* --------------------------------------------------------------- identity */

const TS = process.platform === 'win32' ? 'C:\\Program Files\\Tailscale\\tailscale.exe' : 'tailscale';
const run = (cmd, args) => new Promise((res) => execFile(cmd, args, { timeout: 8000, windowsHide: true }, (err, out) => res(err ? null : out)));
async function ownerLogin() {
  if (conf.owner) return conf.owner;
  const out = await run(TS, ['status', '--json']);
  try {
    const st = JSON.parse(out);
    conf.owner = st.User?.[st.Self?.UserID]?.LoginName || null;
  } catch { /* no tailscale here: only this machine itself gets in */ }
  return conf.owner;
}
await ownerLogin();
let ownerAsked = 0;
const lateOwner = async () => { if (Date.now() - ownerAsked > 5000) { ownerAsked = Date.now(); await ownerLogin(); } };

const loopback = (a = '') => a === '127.0.0.1' || a === '::1' || a === '::ffff:127.0.0.1';
/**
 * Who is asking: this machine itself (straight to 127.0.0.1, nothing
 * forwarded) or a device of the owner through `tailscale serve` (which adds
 * Tailscale-User-Login). Anyone else, including Funnel, gets nothing.
 */
function who(req) {
  if (!loopback(req.socket.remoteAddress)) return null;
  const login = req.headers['tailscale-user-login'];
  const forwarded = req.headers['x-forwarded-for'] || req.headers['tailscale-funnel-request'];
  if (!login && !forwarded) return { login: 'this machine', local: true };
  if (login && conf.owner && login.toLowerCase() === conf.owner.toLowerCase()) return { login };
  return null;
}
/**
 * DNS rebinding: a web page on this machine whose own name was pointed at
 * 127.0.0.1 reaches the home as "this machine", with an Origin that matches
 * its Host, so it could pair. Real callers name the home by an address,
 * localhost or its tailnet name (tailscale serve, whose certificate is for
 * *.ts.net); a page can never take those names. `hosts` in the config (or
 * STILL_MUSIC_HOSTS) adds other names.
 */
const extraHosts = new Set((Array.isArray(conf.hosts) ? conf.hosts : []).map((h) => String(h).trim().toLowerCase()).filter(Boolean));
function hostOk(header, extra = extraHosts) {
  const raw = String(header || '').trim().toLowerCase();
  if (!raw) return true; // no Host at all: not a browser
  const host = (raw.startsWith('[') ? raw.slice(1, raw.indexOf(']')) : raw.replace(/:\d*$/, '')).replace(/\.$/, '');
  return net.isIP(host) > 0 || host === 'localhost' || host.endsWith('.ts.net') || extra.has(host);
}
const tokenOf = (req, url) => (req.headers.authorization || '').replace(/^Bearer\s+/i, '') || url.searchParams.get('t') || '';
/** Browsers name their page in Origin; only the app's own pages may pair. */
function originOk(req) {
  const o = req.headers.origin;
  if (!o) return true;
  if (['capacitor://localhost', 'https://localhost', 'http://localhost'].includes(o)) return true;
  try { return new URL(o).host === req.headers.host; } catch { return false; }
}

/* ------------------------------------------------------------------ files */

const safe = (s) => (s || '').replace(/[<>:"/\\|?*\x00-\x1f]/g, ' ').replace(/\s+/g, ' ').trim().replace(/[. ]+$/, '').slice(0, 120) || 'Unknown';
const abs = (t) => path.join(conf.music, t.file);
const extOf = (f) => (f.split('.').pop() || '').toLowerCase();
const blobOf = async (file) => Object.assign(await fs.openAsBlob(file), { name: path.basename(file) });

async function* walk(dir) {
  let entries = [];
  try { entries = await fsp.readdir(dir, { withFileTypes: true }); } catch { return; }
  for (const e of entries) {
    if (e.name.startsWith('.')) continue;
    const p = path.join(dir, e.name);
    if (e.isDirectory()) yield* walk(p);
    else if (AUDIO.test(e.name)) yield p;
  }
}

const exists = (file) => fsp.access(file).then(() => true, () => false);
const missing = (file) => fsp.access(file).then(() => false, isGone);
/** Files being received or saved right now, until their song is in the library: the scan leaves them alone. */
const arriving = new Set();
/** A name nobody has in a folder, taken at once. The caller lets it go again (`landed`), whatever happens. */
async function takeName(dir, name) {
  for (let n = 1; ; n++) {
    const file = path.join(dir, n === 1 ? name : name.replace(/(\.[^.]+)?$/, ` (${n})$1`));
    const key = fileKey(path.relative(conf.music, file));
    if (await exists(file) || arriving.has(key)) continue;
    arriving.add(key);
    return file;
  }
}
const landed = (file) => { arriving.delete(fileKey(path.relative(conf.music, file))); };
let known = null; // the library by its files, while a scan runs
function addSong(t) {
  lib.tracks[t.id] = t;
  known?.set(fileKey(t.file), t);
  return t;
}

/**
 * Adds songs that appeared in the music folder (copied in by hand, bought, ripped). A file that is a
 * known song under a new name or in another folder stays that song (song-files.mjs).
 */
let scanning = null;
function scan() {
  scanning ||= (async () => {
    try {
      const doubles = joinDoubles(lib, bump);
      for (const id of doubles) await dropSong(id);
      if (doubles.length) console.log(`scan: ${doubles.length} songs were listed twice`);
      known = new Map();
      const bySize = new Map(); // for songs that moved
      for (const t of Object.values(lib.tracks)) {
        known.set(fileKey(t.file), t);
        if (!bySize.has(t.size)) bySize.set(t.size, []);
        bySize.get(t.size).push(t);
      }
      let checked = 0;
      let added = 0;
      let moved = 0;
      for await (const file of walk(conf.music)) {
        const rel = path.relative(conf.music, file);
        const key = fileKey(rel);
        if (arriving.has(key)) continue;
        const old = known.get(key);
        if (old && typeof old.explicit === 'boolean') continue;
        try {
          const st = await fsp.stat(file);
          const tags = await readTags(await blobOf(file));
          if (old) {
            // Backfill existing files once. Keep edits, ids, drawings and measurements.
            if (lib.tracks[old.id] !== old) continue;
            old.explicit = tags.explicit;
            if (old.explicit) old.rev = bump();
            checked++;
            continue;
          }
          let was = null;
          for (const t of bySize.get(st.size) || []) {
            if (sameSong(t, { ...tags, size: st.size, file: rel }) && await missing(abs(t)) && lib.tracks[t.id] === t) { was = t; break; }
          }
          // A song may have come in by another way since this scan began.
          if (arriving.has(key) || known.has(key)) continue;
          if (was) {
            was.file = rel;
            was.rev = bump();
            known.set(key, was);
            moved++;
            continue;
          }
          const id = crypto.randomUUID();
          addSong({ id, ...tagFields(tags), file: rel, size: st.size, added: Date.now(), hasCover: !!tags.cover, rev: bump() });
          if (tags.cover) await saveCover(id, tags.cover);
          added++;
        } catch (err) { console.warn('could not read', rel, err.message); }
      }
      if (added || checked || moved) save();
      if (added) console.log(`scan: ${added} new songs`);
      if (moved) console.log(`scan: ${moved} songs have a new place in the folder`);
      await sweep();
      return added;
    } finally { scanning = known = null; }
  })();
  return scanning;
}
/**
 * Songs whose file was taken out of the music folder by hand leave the
 * library too, so devices drop their copies: once two scans in a row missed
 * it, so a folder caught in the middle of a move loses nothing. Never while the
 * folder itself is missing (drive not mounted) or when most songs seem gone at once.
 */
let lost = new Set(); // songs the last scan did not find
async function sweep() {
  const before = lost;
  lost = new Set();
  if (!(await fsp.stat(conf.music).then((s) => s.isDirectory(), () => false))) return;
  const gone = [];
  for (const t of Object.values(lib.tracks)) if (await missing(abs(t))) gone.push(t);
  if (!gone.length) return;
  const all = Object.keys(lib.tracks).length;
  if (gone.length > 5 && gone.length > all / 2) { console.warn(`scan: ${gone.length} of ${all} files missing, left as they are`); return; }
  lost = new Set(gone.map((t) => t.id));
  const twice = gone.filter((t) => before.has(t.id));
  for (const t of twice) await dropSong(t.id);
  if (twice.length) console.log(`scan: ${twice.length} songs gone from the folder`);
}
/** Deletes a song everywhere: the file moves to the trash folder, devices drop it on their next sync. */
async function dropSong(id) {
  const t = lib.tracks[id];
  if (!t) return false;
  // Another entry with the same file keeps it: only this one leaves the library.
  if (!Object.values(lib.tracks).some((o) => o !== t && fileKey(o.file) === fileKey(t.file))) {
    const trash = path.join(conf.music, TRASH);
    await fsp.mkdir(trash, { recursive: true });
    await rename(abs(t), path.join(trash, `${id.slice(0, 8)} ${path.basename(t.file)}`)).catch((e) => { if (!isGone(e)) throw e; });
  }
  await fsp.rm(path.join(conf.data, 'covers', id), { force: true });
  for (const s of THUMB_SIZES) await fsp.rm(path.join(THUMBS, `${id}-${s}.jpg`), { force: true });
  await fsp.rm(path.join(DRAWN, id), { force: true });
  for (const s of THUMB_SIZES) await fsp.rm(path.join(DRAWN, 'thumbs', `${id}-${s}.jpg`), { force: true });
  delete lib.tracks[id];
  lib.removed = [...(lib.removed || []).filter((r) => r.id !== id), { id, rev: bump(), at: Date.now() }].slice(-20000);
  save();
  return true;
}
const tagFields = (t) => ({ explicit: t.explicit, title: t.title, artist: t.artist, album: t.album, format: t.format, quality: t.quality });
async function saveCover(id, blob) {
  await fsp.writeFile(path.join(conf.data, 'covers', id), Buffer.from(await blob.arrayBuffer()));
}

/* ------------------------------------------------------------------- http */

const send = (res, code, body, headers = {}) => {
  const json = typeof body !== 'string' && !Buffer.isBuffer(body);
  res.writeHead(code, { 'content-type': json ? 'application/json' : 'text/plain; charset=utf-8', ...headers });
  res.end(json ? JSON.stringify(body) : body);
};
async function readBody(req, limit = 64 * 1024 * 1024) {
  const parts = [];
  let size = 0;
  for await (const c of req) { size += c.length; if (size > limit) throw new Error('too big'); parts.push(c); }
  return Buffer.concat(parts);
}
const publicTrack = ({ rev, ...t }) => ({ ...t, file: path.basename(t.file) });

/** Sends a stream: a read error only ends this answer, and the file is closed when the listener leaves (a skip, a seek). */
function pour(from, res) {
  try { pipeline(from, res, () => {}); } catch { from.destroy(); } // gone before the first byte: pipeline throws then
}

function streamFile(req, res, file, type, extra) {
  fs.stat(file, (err, st) => {
    if (err || !st.isFile()) return send(res, 404, 'gone', extra);
    const range = /bytes=(\d*)-(\d*)/.exec(req.headers.range || '');
    const head = { 'content-type': type, 'accept-ranges': 'bytes', 'cache-control': 'private, max-age=86400', 'last-modified': st.mtime.toUTCString(), ...extra };
    // Asked again after a day: unchanged files answer in a few bytes.
    const since = Date.parse(req.headers['if-modified-since'] || '');
    if (!range && since && Math.floor(st.mtimeMs / 1000) * 1000 <= since) { res.writeHead(304, head); return res.end(); }
    if (!range) {
      res.writeHead(200, { ...head, 'content-length': st.size });
      return req.method === 'HEAD' ? res.end() : pour(fs.createReadStream(file), res);
    }
    let start = range[1] ? +range[1] : st.size - +range[2];
    let end = range[1] && range[2] ? +range[2] : st.size - 1;
    if (!range[1]) end = st.size - 1;
    if (start >= st.size || start < 0 || end < start) { res.writeHead(416, { ...extra, 'content-range': `bytes */${st.size}` }); return res.end(); }
    end = Math.min(end, st.size - 1);
    res.writeHead(206, { ...head, 'content-length': end - start + 1, 'content-range': `bytes ${start}-${end}/${st.size}` });
    if (req.method === 'HEAD') return res.end();
    pour(fs.createReadStream(file, { start, end }), res);
  });
}

async function downloadPage(req, res) {
  const note = JSON.parse(await fsp.readFile(path.join(conf.data, 'app', 'still-music.json'), 'utf8').catch(() => 'null'));
  const esc = (v) => String(v ?? '').replace(/[&<>"']/g, (c) => `&#${c.charCodeAt(0)};`);
  const html = (await fsp.readFile(path.join(HERE, 'download.html'), 'utf8'))
    .replaceAll('{{NAME}}', esc(conf.name))
    .replaceAll('{{HOST}}', esc((req.headers.host || conf.name).replace(/:\d+$/, '')))
    // Opens the app on this phone and names this home; the app asks before it connects.
    .replaceAll('{{JOIN}}', esc(`stillmusic://join?home=${encodeURIComponent(`https://${req.headers.host || ''}`)}`))
    .replaceAll('{{VERSION}}', note ? esc(`Version ${note.versionName} · ${(note.size / 1048576).toFixed(1)} MB`) : 'The newest release, from GitHub')
    // What's new, when the build's note has it (three lines at most, release.mjs).
    .replaceAll('{{NOTES}}', releaseNotes(note).map((l) => `<li>${esc(l)}</li>`).join(''));
  send(res, 200, html, { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-cache' });
}

const fetching = new Map(); // `${prefix}:${id}` → its saving, so two taps save once
const progress = new Map(); // the same key → { id, phase, p, want } while it is saved (GET /api/web/progress)
const plainName = (s) => (s || '').toLowerCase().normalize('NFKD').replace(/[^\p{L}\p{N}]+/gu, '');
/** A name without its extras ("(Deluxe)", "[Remastered]", "feat. …"), for matching. */
const core = (s) => plainName((s || '').replace(/\(.*?\)|\[.*?\]|\s(feat|ft|with)\.?\s.*$/gi, ''));
const firstArtist = (s) => core((s || '').split(/,|&|\sx\s|\sand\s/i)[0]);
/** The kept song a source's song already is: the library keeps a source's own id under its prefix. */
const findKept = (song) => (song?.prefix && song.id ? Object.values(lib.tracks).find((t) => t[song.prefix] === song.id) || null : null);
const safeFile = (s) => (s || '').replace(/[<>:"/\\|?*\x00-\x1f]/g, ' ').replace(/\s+/g, ' ').trim().replace(/[. ]+$/, '').slice(0, 100) || 'Unknown';
/**
 * Saves a song a source found into the library (once, however often it is
 * asked for). The source fetches and tags it in its own temp folder; the home
 * moves it to "<music>/Still Music/<artist>". `low` runs the download at low
 * priority (imports). `want` ({ title, artist }) is the list's own name for it,
 * so an import's row can find its progress.
 */
function keepSong(song, { by = 'home', low = false, isrc, want } = {}) {
  const had = findKept(song);
  if (had) return Promise.resolve(had);
  const key = `${song.prefix || ''}:${song.id}`;
  if (!fetching.has(key)) {
    const prog = { id: song.id, phase: 'finding', p: 0, ...(want ? { want: { title: String(want.title || ''), artist: String(want.artist || '') } } : {}) };
    progress.set(key, prog);
    fetching.set(key, (async () => {
      const { more, ...plainSong } = song;
      const got = await sources.save(plainSong, {
        low, more,
        onProgress: (phase, f) => { prog.phase = phase; prog.p = Math.round((+f || 0) * 1000) / 1000; },
      });
      let file = null;
      try {
        const dir = path.join(conf.music, UPLOADS, safeFile(String(song.artist || got.artist || 'Unknown artist').split(',')[0]));
        await fsp.mkdir(dir, { recursive: true });
        file = await takeName(dir, `${safeFile(got.artist.split(',')[0])} - ${safeFile(got.title)}${path.extname(got.file)}`);
        await fsp.copyFile(got.file, file);
        const id = crypto.randomUUID();
        const st = await fsp.stat(file);
        const tags = await readTags(await blobOf(file)).catch(() => ({}));
        if (got.cover) await fsp.copyFile(got.cover, path.join(conf.data, 'covers', id)).catch(() => { got.cover = null; });
        addSong({
          id, explicit: tags.explicit === true, title: got.title, artist: got.artist, album: got.album, format: got.format, quality: got.quality,
          file: path.relative(conf.music, file), size: st.size, added: Date.now(), hasCover: !!got.cover,
          duration: +song.duration || undefined, [got.prefix]: song.id, ...(isrc ? { isrc } : {}), rev: bump(),
        });
        save();
        console.log(`saved ${lib.tracks[id].file} from ${got.source} for ${by}`);
        return lib.tracks[id];
      } finally {
        if (file) landed(file);
        await fsp.rm(got.file, { force: true });
        if (got.cover) await fsp.rm(got.cover, { force: true });
      }
    })().finally(() => { fetching.delete(key); progress.delete(key); }));
  }
  return fetching.get(key);
}
/** Which kept song a source's song is: the same source id, or the same title by the same artist. */
function keptSongs() {
  const prefixes = [...new Set(sources.list().map((s) => s.prefix))];
  const bySrc = new Map(), byName = new Map();
  for (const t of Object.values(lib.tracks)) {
    for (const p of prefixes) if (t[p]) bySrc.set(`${p}:${t[p]}`, t.id);
    const k = `${core(t.title)}|${versionOf(t.title)}|${firstArtist(t.artist)}`;
    if (!byName.has(k)) byName.set(k, t.id);
  }
  return (s) => bySrc.get(`${s.prefix}:${s.id}`) || byName.get(`${core(s.title)}|${versionOf(s.title)}|${firstArtist(s.artist)}`) || null;
}
/** Bytes [from, to] of a stream that may still be arriving. */
async function* streamBytes(s, from, to) {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  let fh = null;
  for (let i = 0; i < 300 && !fh; i++) { fh = await fsp.open(s.file, 'r').catch(() => null); if (!fh) await sleep(100); }
  if (!fh) return;
  try {
    let at = from;
    const buf = Buffer.alloc(256 * 1024);
    for (let idle = 0; at <= to && idle < 600;) {
      const { bytesRead } = await fh.read(buf, 0, Math.min(buf.length, to - at + 1), at);
      if (bytesRead) { idle = 0; at += bytesRead; yield Buffer.from(buf.subarray(0, bytesRead)); continue; }
      if (s.done && !s.failed && at >= (await fh.stat()).size) return;
      if (s.failed) return;
      idle++;
      await sleep(100);
    }
  } finally { await fh.close(); }
}
/** A playlist's own cover (from the service it was imported from), kept at home. */
async function fetchPlaylistCover(url, id) {
  if (!/^https:\/\/([\w-]+\.)*(scdn\.co|spotifycdn\.com|mzstatic\.com)\//.test(url || '')) return false;
  const r = await fetch(url, { signal: AbortSignal.timeout(15000) });
  if (!r.ok) return false;
  await fsp.writeFile(path.join(conf.data, 'covers', `pl-${id}`), Buffer.from(await r.arrayBuffer()));
  return true;
}
async function handle(req, res) {
  const url = new URL(req.url, 'http://home');
  const p = url.pathname;
  // Signed in to Tailscale only after the home began (a computer that has just started): the owner is known from now on.
  if (!conf.owner && req.headers['tailscale-user-login']) await lateOwner();
  const me = who(req);
  // Token-gated answers can be read by the app from anywhere (file://, capacitor).
  const cors = { 'access-control-allow-origin': '*', 'access-control-allow-headers': 'authorization, content-type, x-still-meta, x-still-twin', 'access-control-allow-methods': 'GET, HEAD, POST, PUT, DELETE, OPTIONS' };
  if (!hostOk(req.headers.host)) return send(res, 403, 'This library belongs to someone else.');
  if (req.method === 'OPTIONS') { res.writeHead(204, cors); return res.end(); }
  if (!me) return send(res, 403, 'This library belongs to someone else.');

  // The Android app: a download page, the newest build and its note (android/tools/build.sh publishes them).
  if (p === '/app' || p === '/app/') return downloadPage(req, res);
  // The release beside them: What's new (whatsnew.json) and its pictures (release.mjs says which files).
  const rel = p.startsWith('/app/') ? releaseFile(p) : null;
  if (rel) {
    // No build of its own here: the public one. The phone fetches it itself, the home asks nobody.
    if (!fs.existsSync(path.join(conf.data, 'app', 'still-music.json'))) {
      const at = publicRelease(rel.rel);
      if (!at) return send(res, 404, 'not here');
      res.writeHead(302, { location: at, 'cache-control': 'no-cache' });
      return res.end();
    }
    return streamFile(req, res, path.join(conf.data, 'app', ...rel.rel.split('/')), rel.type, {
      'cache-control': 'no-cache',
      ...(rel.download ? { 'content-disposition': 'attachment; filename="still-music.apk"' } : {}),
    });
  }

  if (!p.startsWith('/api/')) {
    const rel = p === '/' ? 'index.html' : decodeURIComponent(p.slice(1));
    const file = path.join(APP, rel);
    if (!file.startsWith(APP + path.sep) || rel.includes('dev-media')) return send(res, 404, 'not here');
    return streamFile(req, res, file, STATIC[extOf(file)] || 'application/octet-stream', { 'cache-control': 'no-cache' });
  }

  if (p === '/api/hello') {
    return send(res, 200, { app: 'still-music-home', v: 1, name: conf.name, songs: Object.keys(lib.tracks).length, rev: lib.rev }, cors);
  }
  if (p === '/api/pair' && req.method === 'POST') {
    if (!originOk(req)) return send(res, 403, 'Pair from the Still Music app.');
    const body = JSON.parse((await readBody(req, 4096)).toString() || '{}');
    const token = crypto.randomBytes(24).toString('base64url');
    devices[token] = { device: String(body.device || 'device').slice(0, 60), login: me.login, at: Date.now() };
    await writeDevices();
    console.log(`paired ${devices[token].device} (${me.login})`);
    return send(res, 200, { token, name: conf.name }, originOk(req) && req.headers.origin ? { 'access-control-allow-origin': req.headers.origin } : {});
  }

  const token = tokenOf(req, url);
  const dev = Object.hasOwn(devices, token) && devices[token];
  if (!dev) return send(res, 401, 'Connect this device first.', cors);
  if (seenNow(dev)) saveDevices();
  // What it is and calls itself, said as it opens its live line, known then also while it is away (a phone
  // connects by its model and plays by its own name). A watch comes in with its phone's key: that is not the phone.
  if (p === '/api/live' && !String(url.searchParams.get('id')).startsWith('watch-') && nameNow(dev, url.searchParams.get('name'), url.searchParams.get('kind'))) saveDevices();
  // Disconnect on a device: its own token stops working here too (apps up to 0.9.25 never ask; theirs stay).
  if (p === '/api/pair' && req.method === 'DELETE') {
    delete devices[token]; // and with it what it kept (places.mjs)
    clearTimeout(devTimer);
    await writeDevices();
    console.log(`unpaired ${dev.device} (${me.login})`);
    return send(res, 200, { ok: true }, cors);
  }

  if (p === '/api/devices') return send(res, 200, { devices: Object.entries(devices).map(([k, d]) => ({ device: d.device, name: d.name || d.device, at: d.at, kind: d.kind || null, you: k === token })) }, cors);

  if (p === '/api/discover' && req.method === 'POST') {
    const body = JSON.parse((await readBody(req, 4 * 1024 * 1024)).toString());
    if (!Array.isArray(body?.signals)) return send(res, 400, 'Missing song votes', cors);
    const result = suggestions.prepared() || await discoverAtHome({
      lib, sources, signals: body.signals, kept: keptSongs(),
      active: () => !res.destroyed,
    });
    if (!res.destroyed) return send(res, 200, result, cors);
    return;
  }

  if (p === '/api/suggestions') {
    const device = url.searchParams.get('device');
    if (req.method === 'GET') return send(res, 200, await suggestions.ask({ device, name: url.searchParams.get('name'), finds: url.searchParams.get('finds') === '1' }), cors);
    if (req.method === 'DELETE') { await suggestions.drop(device); return send(res, 200, { ok: true }, cors); }
    if (req.method === 'POST') {
      let body;
      try { body = JSON.parse(await readBody(req, 1024 * 1024)); } catch { return send(res, 400, 'Invalid suggestions', cors); }
      const answer = body?.finder !== undefined ? await suggestions.choose(body.device, body.finder) : await suggestions.report(body?.device, body?.found);
      return answer ? send(res, 200, answer, cors) : send(res, 409, 'Someone else looks for songs', cors);
    }
  }

  if (p === '/api/profile' && req.method === 'POST') {
    let body;
    try { body = JSON.parse(await readBody(req, 4 * 1024 * 1024)); }
    catch { return send(res, 400, 'Invalid profile', cors); }
    const result = await exchangeProfile(body);
    if (!result) return send(res, 400, 'Invalid profile', cors);
    const { changed, ...profile } = result;
    // Something new was learned on one device: the others fetch the profile at once (live line).
    if (changed) { connect.profile(body.device); suggestions.look(); }
    return send(res, 200, { ...profile, ...(body.learn === true ? listen(body.words === true) : {}) }, cors);
  }
  if (p === '/api/recommend' && req.method === 'POST') {
    const body = JSON.parse((await readBody(req, 4 * 1024 * 1024)).toString());
    if (!Array.isArray(body?.signals)) return send(res, 400, 'Missing song votes', cors);
    return send(res, 200, await rankAtHome(lib, body.signals, body.candidates, body.artists), cors);
  }

  if (p === '/api/library' && req.method === 'GET') {
    const since = +url.searchParams.get('since') || 0;
    const tracks = Object.values(lib.tracks).filter((t) => t.rev > since).map(publicTrack);
    const playlists = Object.values(lib.playlists).filter((pl) => pl.rev > since).map(({ rev, ...pl }) => pl);
    const ids = since ? undefined : Object.keys(lib.tracks);
    // Played times of the last 60 days are enough for shuffle (a round older than that starts fresh).
    const lately = Date.now() - 60 * 864e5;
    const played = Object.fromEntries(Object.entries(lib.played || {}).filter(([, t]) => t > lately));
    return send(res, 200, { rev: lib.rev, name: conf.name, tracks, playlists, likes: lib.likes, archived: lib.archived || {}, played, rounds: lib.rounds || {}, hits: lib.hits || {}, icons: lib.icons, ids, removed: (lib.removed || []).filter((r) => r.rev > since).map((r) => r.id), drawn: DRAWN_V, places: PLACES_V, accounts: plugins.accounts() }, cors);
  }
  // What devices mirror: every song file, without the heavy fields.
  if (p === '/api/files' && req.method === 'GET') {
    const files = Object.values(lib.tracks).map((t) => ({ id: t.id, file: path.basename(t.file), title: t.title || '', artist: t.artist || '', size: t.size, hasCover: !!t.hasCover }));
    return send(res, 200, { rev: lib.rev, files }, cors);
  }
  // Which of your devices keep these songs, as far as each one told (places.mjs).
  if (p === '/api/places' && req.method === 'GET') {
    const asked = String(url.searchParams.get('ids') || '').split(',').filter(Boolean);
    return send(res, 200, { v: PLACES_V, name: conf.name, devices: placesOf(devices, token, asked.filter((id) => lib.tracks[id])) }, cors);
  }

  // The listening models, read from the model cache as transformers.js left them. Phones check
  // every file's hash themselves (android listen/Models.kt) and fall back to Hugging Face.
  const model = /^\/api\/models\/([\w.-]+\/[\w.-]+)\/([\w./-]+)$/.exec(p);
  if (model && (req.method === 'GET' || req.method === 'HEAD')) {
    const root = path.resolve(conf.models);
    const file = path.resolve(root, model[1], model[2]);
    if (p.includes('..') || !file.startsWith(root + path.sep)) return send(res, 404, 'not here', cors);
    return streamFile(req, res, file, 'application/octet-stream', cors);
  }

  if (p === '/api/changes' && req.method === 'POST') {
    const body = JSON.parse((await readBody(req)).toString() || '{}');
    let changed = 0;
    for (const u of body.tracks || []) {
      const t = lib.tracks[u.id];
      if (!t) continue;
      let any = mergeMeasurements(t, u);
      for (const k of HEARD) {
        if (k === 'edges' || k === 'feel' || u[k] == null) continue;
        if (JSON.stringify(u[k]) !== JSON.stringify(t[k])) { t[k] = u[k]; any = true; }
      }
      // Sound settings: only the known keys, clamped; an older change never overwrites a newer one.
      const adj = u.adjust != null ? cleanAdjust(u.adjust) : null;
      if (adj && newerAdjust(adj, t.adjust)) { t.adjust = adj; any = true; }
      if (any) { t.rev = bump(); changed++; }
    }
    for (const pl of body.playlists || []) {
      const have = lib.playlists[pl.id];
      if (have && (have.updated || 0) >= (pl.updated || 0)) continue;
      lib.playlists[pl.id] = { ...pl, rev: bump() };
      changed++;
    }
    for (const [id, l] of Object.entries(body.likes || {})) {
      const have = lib.likes[id];
      if (have && have.at >= l.at) continue;
      lib.likes[id] = { on: !!l.on, at: +l.at || Date.now() };
      changed++;
    }
    // Archived songs: out of sight on every device, still kept (same rule as likes: the latest word wins).
    lib.archived ||= {};
    for (const [id, a] of Object.entries(body.archived || {})) {
      const have = lib.archived[id];
      if (have && have.at >= a.at) continue;
      lib.archived[id] = { on: !!a.on, at: +a.at || Date.now() };
      changed++;
    }
    // Shuffle memory (app/shuffle.js, docs/shuffle-memory.md): when songs last played, when each
    // list's round began, goosebumps moments. Played times ride along with the next sync; a
    // moment is told at once, like a like.
    const memory = { played: lib.played ||= {}, rounds: lib.rounds ||= {}, hits: lib.hits ||= {} };
    const soon = Date.now() + 864e5;
    const sane = (m) => Object.fromEntries(Object.entries(m && typeof m === 'object' ? m : {}).filter(([k, t]) => k.length <= 300 && +t > 0 && +t < soon).slice(0, 20000));
    const hitsBefore = JSON.stringify(lib.hits);
    let wait = changed ? undefined : PLAYED_WAIT;
    if (mergeMemory(memory, { played: sane(body.played), rounds: sane(body.rounds), hits: body.hits && typeof body.hits === 'object' ? body.hits : {} })) {
      changed++;
      if (JSON.stringify(lib.hits) !== hitsBefore) { bump(); wait = undefined; }
    }
    // The icon picked for a device (app/device-icons.js): every device shows it, so they hear at once.
    if (mergeIcons(lib.icons, body.icons).length) { changed++; bump(); wait = undefined; }
    if (changed) { if (Object.keys(body.likes || {}).length || Object.keys(body.archived || {}).length) bump(); save(wait); }
    // What this device keeps (places.mjs): not the library, so no rev.
    const kept = body.keeps ? takeKeeps(dev, body.keeps) : null;
    if (kept?.changed) saveDevices();
    // `fields`: what home keeps of a song, so devices know what really arrived.
    return send(res, 200, { rev: lib.rev, changed, fields: KEPT, ...(kept ? { keeps: kept.answer } : {}) }, cors);
  }

  const song = /^\/api\/songs\/([\w-]{6,64})(\/cover|\/drawn)?$/.exec(p);
  if (song?.[2] === '/drawn') {
    const id = song[1], t = lib.tracks[id];
    if (!t) return send(res, 404, 'no such song', cors);
    if (req.method === 'POST') {
      const body = JSON.parse((await readBody(req, 8 * 1024 * 1024)).toString() || '{}');
      const rec = { v: Math.floor(+body.v) || 0, key: String(body.key || '').slice(0, 120) };
      const image = typeof body.image === 'string' ? Buffer.from(body.image, 'base64') : null;
      if (!rec.v || !rec.key.startsWith(`${id}|`) || !image?.length || image.length > 4 * 1024 * 1024) return send(res, 400, 'a drawing needs v, key and image', cors);
      const pending = drawingWrites.get(id);
      if (pending) await pending;
      if (t.drawn || t.hasCover) return send(res, 200, { id, drawn: t.drawn, kept: false }, cors);
      const saveDrawing = async () => {
        await writeSafe(path.join(DRAWN, id), image);
        t.drawn = { ...rec, at: Date.now() };
        t.rev = bump();
        save();
      };
      const writing = saveDrawing();
      drawingWrites.set(id, writing);
      try { await writing; } finally { drawingWrites.delete(id); }
      return send(res, 200, { id, drawn: t.drawn, kept: true }, cors);
    }
    if (!t.drawn) return send(res, 404, 'not drawn yet', cors);
    const want = +url.searchParams.get('s') || 0;
    const size = want && THUMB_SIZES.find((x) => x >= want);
    const small = size ? await thumb(id, size, DRAWN, path.join(DRAWN, 'thumbs')) : null;
    return streamFile(req, res, small || path.join(DRAWN, id), small ? 'image/jpeg' : 'image/webp', cors);
  }
  if (song) {
    const [, id, isCover] = song;
    const t = lib.tracks[id];
    if (req.method === 'DELETE' && !isCover) {
      const gone = await dropSong(id);
      if (gone) console.log(`deleted ${id} for ${dev.device}`);
      return send(res, 200, { id, rev: lib.rev }, cors);
    }
    if (req.method === 'PUT' && !isCover) {
      if (t) { req.resume(); return send(res, 200, { id, have: true }, cors); }
      // Deleted on some device: it does not come back from another one.
      if ((lib.removed || []).some((r) => r.id === id)) { req.resume(); return send(res, 410, 'deleted', cors); }
      const meta = JSON.parse(Buffer.from(req.headers['x-still-meta'] || 'e30=', 'base64').toString());
      // A song a phone kept itself names its source id under the source's prefix: the same song kept here already is that one.
      const prefix = /^[a-z0-9]{2,8}$/.test(meta.prefix || '') && !['id', 'file', 'title', 'artist', 'album', 'format', 'quality', 'size', 'added', 'rev', 'adjust', 'explicit', ...HEARD].includes(meta.prefix)
        && /^[\w.~-]{1,80}$/.test(String(meta[meta.prefix] || '')) ? meta.prefix : null;
      const had = prefix && findKept({ prefix, id: String(meta[prefix]) });
      if (had) { req.resume(); return send(res, 200, { id: had.id, have: true }, cors); }
      // The same file is here already under another id (scanned from the music folder): an app that says so takes that one.
      const about = { size: +req.headers['content-length'], title: meta.title, artist: meta.artist, file: String(meta.file || '') };
      const twin = req.headers['x-still-twin'] && Object.values(lib.tracks).find((x) => sameSong(x, about));
      if (twin && !(await missing(abs(twin)))) { req.resume(); return send(res, 200, { id: twin.id, have: true }, cors); }
      const name = safe(meta.file || `${meta.title || id}.${(meta.format || 'mp3').toLowerCase()}`);
      const dir = path.join(conf.music, UPLOADS, safe(meta.artist || 'Unknown artist'));
      await fsp.mkdir(dir, { recursive: true });
      const file = await takeName(dir, name);
      try {
        const tmp = `${file}.part`;
        // The app on this same computer (desktop/home-host.js) names its file: a second name for it takes no
        // room, and neither place loses the song when the other lets go of it. Another drive: it comes as bytes.
        const here = HOSTED && me.local && Buffer.from(String(req.headers['x-still-file'] || ''), 'base64').toString();
        const linked = !!here && path.isAbsolute(here) && AUDIO.test(here)
          && await fsp.link(here, file).then(() => true, () => false);
        if (linked) req.resume();
        const w = linked ? null : fs.createWriteStream(tmp);
        if (w) try {
          await new Promise((ok, fail) => {
            req.pipe(w);
            w.on('close', ok);
            w.on('error', fail);
            req.on('error', fail);
            req.on('close', () => { if (!req.complete) fail(new Error('upload cut off')); });
          });
          await rename(tmp, file);
        } catch (err) {
          // Closed first: Windows does not remove a file that is still open.
          if (!w.closed) await new Promise((r) => { w.once('close', r); w.destroy(); });
          await fsp.rm(tmp, { force: true });
          throw err;
        }
        const st = await fsp.stat(file);
        const tags = await readTags(await blobOf(file)).catch(() => ({}));
        const rec = { id, explicit: tags.explicit === true, title: meta.title, artist: meta.artist, album: meta.album, format: meta.format, quality: meta.quality, added: +meta.added || Date.now(), file: path.relative(conf.music, file), size: st.size, hasCover: !!tags.cover };
        for (const k of HEARD) if (meta[k] != null) rec[k] = meta[k];
        if (prefix) rec[prefix] = String(meta[prefix]);
        if (+meta.duration > 0 && !rec.duration) rec.duration = +meta.duration;
        if (tags.cover) await saveCover(id, tags.cover);
        addSong({ ...rec, rev: bump() });
        save();
        console.log(`received ${rec.file} from ${dev.device}`);
      } finally { landed(file); }
      return send(res, 201, { id }, cors);
    }
    if (!t) return send(res, 404, 'no such song', cors);
    if (isCover) {
      const want = +url.searchParams.get('s') || 0;
      const size = want && THUMB_SIZES.find((x) => x >= want);
      const small = size && t.hasCover !== false ? await thumb(id, size) : null;
      return streamFile(req, res, small || path.join(conf.data, 'covers', id), 'image/jpeg', cors);
    }
    return streamFile(req, res, abs(t), TYPES[extOf(t.file)] || 'application/octet-stream', cors);
  }

  // Plugins: add, look at, switch, order, set up, update, share and remove (plugins.mjs).
  if (await plugins.handle(req, res, p, url, cors, send)) return;

  // Any song in the world, through the music source plugins that are on. With
  // none, search answers empty and says so (sources: 0); the app then shows only
  // the library, and missing songs stay in Wanted.
  if (p === '/api/web/sources' && req.method === 'GET') {
    return send(res, 200, { sources: sources.list().map(({ id, name, prefix, caps }) => ({ id, name, prefix, capabilities: caps, ...(supportsAccount(plugins.entryOf(id)) ? { signIn: true } : {}) })) }, { ...cors, 'cache-control': 'no-store' });
  }
  if (p === '/api/web/search' && req.method === 'GET') {
    const q = (url.searchParams.get('q') || '').trim().slice(0, 200);
    const count = sources.withCap('search').length;
    if (!q || !count) return send(res, 200, { songs: [], sources: count, source: null }, cors);
    let found;
    try { found = await sources.search(q); } catch (err) { return send(res, 502, `The source is not answering: ${err.message}`, cors); }
    const have = keptSongs();
    const songs = found.songs.map((s) => ({ ...s, have: have(s) }));
    if (url.searchParams.get('background') !== '1') sources.warm(songs.filter((s) => !s.have).slice(0, 8).map((s) => s.id));
    return send(res, 200, { songs, sources: count, source: found.source }, cors);
  }
  // Whole albums and artists from the sources; songs already kept say which they are.
  if (p === '/api/web/album' && req.method === 'GET') {
    const id = url.searchParams.get('id');
    const album = (id ? /^[\w.~:-]{1,120}$/.test(id) : true) ? await sources.album({ id, background: url.searchParams.get('background') === '1', title: url.searchParams.get('title') || '', artist: url.searchParams.get('artist') || '', source: url.searchParams.get('source') }).catch(() => null) : null;
    if (album) {
      const have = keptSongs();
      album.tracks = album.tracks.map((s) => ({ ...s, have: have(s) }));
      if (url.searchParams.get('background') !== '1') sources.warm(album.tracks.filter((s) => !s.have).slice(0, 4).map((s) => s.id));
    }
    return send(res, 200, { album }, cors);
  }
  if (p === '/api/web/artist' && req.method === 'GET') {
    const id = url.searchParams.get('id');
    const artist = (id ? /^[\w.~:-]{1,120}$/.test(id) : true) ? await sources.artist({ id, name: url.searchParams.get('name') || '', source: url.searchParams.get('source') }).catch(() => null) : null;
    if (artist) { const have = keptSongs(); artist.top = artist.top.map((s) => ({ ...s, have: have(s) })); }
    return send(res, 200, { artist }, cors);
  }
  if (p === '/api/web/faces' && req.method === 'GET') {
    const names = (url.searchParams.get('names') || '').split('|').map((s) => s.trim()).filter(Boolean).slice(0, 16);
    return send(res, 200, { faces: await sources.faces(names) }, cors);
  }
  // The songs on the page a device shows, warmed ahead. A new list replaces what
  // is still waiting, so leaving a page drops what had not started.
  if (p === '/api/web/warm' && req.method === 'POST') {
    const { ids = [] } = JSON.parse((await readBody(req, 16 * 1024)).toString() || '{}');
    sources.warm((Array.isArray(ids) ? ids : []).map(String).filter((id) => /^[\w.~-]{1,80}$/.test(id)).slice(0, 8));
    return send(res, 202, { ok: true }, cors);
  }
  // Listening before keeping: the song plays while its source fetches it. POST warms it up.
  const preview = /^\/api\/web\/stream\/([\w.~-]{1,80})$/.exec(p);
  if (preview) {
    if (req.method === 'POST') { sources.warm([preview[1]]); return send(res, 202, { ok: true }, cors); }
    let pv;
    try { pv = await sources.stream(preview[1]); } catch (err) { return send(res, err.status || 502, `Could not reach this song: ${err.message}`, cors); }
    const head = { ...cors, 'content-type': pv.type, 'cache-control': 'no-store' };
    const m = /bytes=(\d*)-(\d*)/.exec(req.headers.range || '');
    let from = 0, to = Infinity;
    if (pv.size) {
      head['accept-ranges'] = 'bytes';
      from = m && m[1] ? +m[1] : 0;
      to = m && m[2] ? Math.min(+m[2], pv.size - 1) : pv.size - 1;
      if (from >= pv.size) { res.writeHead(416, { ...head, 'content-range': `bytes */${pv.size}` }); return res.end(); }
      head['content-length'] = to - from + 1;
      if (m) head['content-range'] = `bytes ${from}-${to}/${pv.size}`;
    }
    res.writeHead(m && pv.size ? 206 : 200, head);
    if (req.method === 'HEAD') return res.end();
    return pour(Readable.from(streamBytes(pv, from, to)), res);
  }
  // How far every song being saved is: finding (no bytes yet), downloading (p = share of the bytes), saving.
  if (p === '/api/web/progress' && req.method === 'GET') {
    return send(res, 200, { fetching: [...progress.values()] }, { ...cors, 'cache-control': 'no-store' });
  }
  if (p === '/api/web/get' && req.method === 'POST') {
    const { song } = JSON.parse((await readBody(req, 64 * 1024)).toString() || '{}');
    if (!song?.id) return send(res, 400, 'Which song?', cors);
    // A device that kept only the id (older apps): the source that found it, or the first that saves.
    if (!song.prefix) {
      const src = sources.list().find((x) => x.id === (song.source || sources.owner(song.id))) || sources.withCap('save')[0];
      if (src) Object.assign(song, { prefix: src.prefix, source: src.id });
    }
    const had = findKept(song);
    if (had) return send(res, 200, { track: publicTrack(had) }, cors);
    if (!sources.has('save')) return send(res, 404, 'No source can save songs', cors);
    try {
      return send(res, 201, { track: publicTrack(await keepSong(song, { by: dev.device })) }, cors);
    } catch (err) {
      console.warn('saving failed', song.id, err.message);
      return send(res, 502, `Could not get this song: ${err.message}`, cors);
    }
  }

  // Import from a link: the playlist is there at once, its songs arrive in the background.
  // What a pasted text offers (a profile's playlists, links, a pile of copied songs), before anything is brought over.
  if (p === '/api/import/look' && req.method === 'POST') {
    try {
      const { text } = JSON.parse((await readBody(req, 4 * 1024 * 1024)).toString() || '{}');
      return send(res, 200, await lookAt(text), cors);
    } catch (err) {
      return send(res, err.code ? 422 : 502, { error: err.message, code: err.code || 'away' }, cors);
    }
  }
  if (p === '/api/import' && req.method === 'POST') {
    const { url: link, songs, name, like, get } = JSON.parse((await readBody(req, 4 * 1024 * 1024)).toString() || '{}');
    try {
      const job = await imports.start(String(link || ''), { songs: Array.isArray(songs) ? songs.map(String) : undefined, name, like: !!like, get: get !== false });
      const pl = job.playlistId && lib.playlists[job.playlistId];
      return send(res, 202, { job: imports.summary(job), playlist: pl ? (({ rev, ...x }) => x)(pl) : null, rev: lib.rev }, cors);
    } catch (err) {
      console.warn('import failed', link, err.message);
      return send(res, err.status || 502, err.message, cors);
    }
  }
  if (p === '/api/import' && req.method === 'GET') return send(res, 200, { jobs: imports.list() }, cors);
  const first = /^\/api\/import\/([\w-]{6,64})\/first$/.exec(p);
  if (first && req.method === 'POST') {
    const jobs = imports.first(first[1]);
    return jobs.length ? send(res, 200, { jobs }, cors) : send(res, 404, 'no such import or playlist', cors);
  }
  const retry = /^\/api\/import\/([\w-]{6,64})\/retry$/.exec(p);
  if (retry && req.method === 'POST') {
    const job = imports.retry(retry[1]);
    return job ? send(res, 200, { job }, cors) : send(res, 404, 'no such import', cors);
  }
  const plCover = /^\/api\/playlists\/([\w-]{6,64})\/cover$/.exec(p);
  if (plCover) return streamFile(req, res, path.join(conf.data, 'covers', `pl-${plCover[1]}`), 'image/jpeg', cors);

  if (p === '/api/scan' && req.method === 'POST') return send(res, 200, { added: await scan() }, cors);
  if (await connect.handle(req, res, p, url, cors, me.login)) return;
  return send(res, 404, 'nothing here', cors);
}

// Plugins (none ship with the home). Settings a plugin takes over from this
// config (its fields' "homeConfig") are filled in when it is added.
const plugins = await createPlugins({ data: conf.data, app: 'still-music', homeConfig: conf });
const sources = createSources({ plugins });
const imports = await createImports({ lib, save, bump, data: conf.data, music: conf.music, keepSong, sources, findKept, fetchCover: fetchPlaylistCover });
plugins.onChange(() => imports.sourcesChanged());
const connect = await createConnect({ data: conf.data, writeAtomic: writeSafe, readBody, send });
tellRev = (rev) => connect.library(rev);
const exchangeProfile = await openProfile(conf.data, lib, writeSafe);
const suggestions = await createSuggestions({
  data: conf.data, lib, kept: keptSongs, writeAtomic: writeSafe, tell: () => connect.suggestions(), ready: () => sources.list().length > 0,
  async find({ known, active }) {
    const { signals, artists, less } = exchangeProfile.votes();
    // Nothing liked or played yet: nothing to go by.
    if (!signals.some(([, w]) => w > 0)) return null;
    return discoverAtHome({ lib, sources, signals, artists, less, known, active, kept: keptSongs() });
  },
});
const listen = await homeListening(conf, lib, abs, t => { t.rev = bump(); save(); }, writeSafe);
// A song's sound vectors come in one header with it (x-still-meta, about 16 KB): Node's own limit of
// 16 KB for all headers turned away songs with long or non Latin names and those without a cover.
const server = http.createServer({ maxHeaderSize: 64 * 1024 }, (req, res) => handle(req, res).catch((err) => { console.error(err); if (!res.headersSent) send(res, 500, 'something went wrong'); else res.end(); }));
// What devices keep and library changes still waiting to be written are written before the home goes
// (a song received in the last 400 ms was otherwise found again by the next scan, without its details).
const flushDevices = () => { if (devTimer) { clearTimeout(devTimer); return writeDevices().catch(() => {}); } };
const flushLibrary = () => { if (saveTimer) return saveNow(); };
const leave = () => { suggestions.close(); Promise.all([plugins.close(), flushDevices(), flushLibrary(), imports.flush(), connect.flush()]).then(allWritten).finally(() => process.exit(0)); setTimeout(() => process.exit(0), 4000).unref(); };
// SIGHUP: its window was closed (Windows says it that way too), SIGBREAK: Ctrl+Break there.
for (const sig of ['SIGINT', 'SIGTERM', 'SIGHUP', ...(process.platform === 'win32' ? ['SIGBREAK'] : [])]) process.on(sig, leave);
if (HOSTED) { process.on('message', (m) => { if (m === 'leave') leave(); }); process.on('disconnect', leave); }
server.on('error', (err) => { console.error(`The home does not start: ${err.code === 'EADDRINUSE' ? `port ${conf.port} is taken` : err.message}`); process.exit(1); });
server.listen(conf.port, '127.0.0.1', () => {
  if (HOSTED) process.send({ up: conf.port });
  console.log(`Still Music home "${conf.name}" on 127.0.0.1:${conf.port}`);
  console.log(`  music: ${conf.music}`);
  console.log(`  owner: ${conf.owner || '(no Tailscale: this machine only)'}`);
  console.log(`  songs: ${Object.keys(lib.tracks).length}`);
  console.log(`  plugins: ${plugins.list().map((x) => `${x.name} ${x.version}${x.enabled ? '' : ' (off)'}`).join(', ') || 'none'}`);
});
// One that fails (a full or missing drive) is tried again at the next turn.
const rescan = () => scan().catch((err) => console.error('scan failed', err));
rescan();
setInterval(rescan, 10 * 60 * 1000);
// Small covers made ahead, one at a time, so the first scroll through a big list is quick too.
setTimeout(async () => {
  for (const s of THUMB_SIZES) for (const id of Object.keys(lib.tracks)) if (lib.tracks[id]?.hasCover) await thumb(id, s);
}, 30 * 1000);
