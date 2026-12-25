#!/usr/bin/env node
// Moves a Peak and Peak Studio library into Still Music.
//
// On the phone, Peak's Transfer, Share library uploads every song and playlist
// and shows a link (https://<peak>/r/XXXX-XXXX). Give that link to this script:
//
//   node scripts/import-peak.mjs https://<peak>/r/XXXX-XXXX [--dry-run]
//
// Every song goes home (<music>/Still Music/<artist>) through the same upload
// the apps use, so every device mirrors it with its next sync. A song the
// library already has (same title, version and artist, length within 3 s) is
// not stored twice; Peak's playlists point at the copy already there.
// Peak's playlists become Still Music playlists (source "Peak Studio").
// Running it again with the same link adds nothing twice.
//
// Home and device key: STILL_MUSIC_HOME and STILL_MUSIC_TOKEN, else the
// desktop app's own (~/.config/Still Music).

import fs from 'node:fs';
import fsp from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import crypto from 'node:crypto';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { readTags } from '../app/tags.js';
import { songKey } from '../server/links.mjs';

const args = process.argv.slice(2);
const dry = args.includes('--dry-run');
const link = args.find((a) => !a.startsWith('--'));
if (!link) {
  console.error('Usage: node scripts/import-peak.mjs <Peak transfer link> [--dry-run]');
  process.exit(2);
}

/* ------------------------------------------------------------ Peak link */
const ALPHABET = '23456789ABCDEFGHJKMNPQRSTUVWXYZ';
function peakOf(text) {
  let u;
  try { u = new URL(text.trim()); } catch { throw new Error('Give the whole link Peak shows, starting with https://'); }
  const raw = u.searchParams.get('receive') || (u.pathname.match(/\/r\/([^/]+)/) || [])[1] || '';
  const code = decodeURIComponent(raw).toUpperCase().replace(/[\s-]/g, '');
  if (code.length !== 8 || [...code].some((c) => !ALPHABET.includes(c))) throw new Error(`No transfer code in ${text}`);
  return { origin: u.origin, code };
}
const peak = peakOf(link);
const peakApi = (p) => `${peak.origin}/api/share/${peak.code}${p}`;

/* ------------------------------------------------------------ home */
function desktopConf() {
  const dir = path.join(os.homedir(), '.config', 'Still Music', 'Local Storage', 'leveldb');
  let last = null;
  let files = [];
  try { files = fs.readdirSync(dir).filter((f) => /\.(log|ldb)$/.test(f)).map((f) => path.join(dir, f)); } catch { return null; }
  files.sort((a, b) => fs.statSync(a).mtimeMs - fs.statSync(b).mtimeMs);
  for (const f of files) {
    const text = fs.readFileSync(f).toString('latin1');
    for (const m of text.matchAll(/\{"base":"(https?:\/\/[^"]+)","name":"[^"]*","token":"([\w-]+)"/g)) last = { base: m[1], token: m[2] };
  }
  return last;
}
const found = process.env.STILL_MUSIC_TOKEN ? null : desktopConf();
const home = {
  base: (process.env.STILL_MUSIC_HOME || found?.base || '').replace(/\/$/, ''),
  token: process.env.STILL_MUSIC_TOKEN || found?.token || '',
};
if (!home.base || !home.token) {
  console.error('No Still Music home: connect the desktop app once, or set STILL_MUSIC_HOME and STILL_MUSIC_TOKEN.');
  process.exit(2);
}
async function homeCall(route, init = {}) {
  const r = await fetch(home.base + route, { ...init, headers: { authorization: `Bearer ${home.token}`, ...(init.headers || {}) } });
  if (!r.ok && r.status !== 410) throw new Error(`home said ${r.status} to ${route}: ${(await r.text()).slice(0, 200)}`);
  return r;
}

/* ------------------------------------------------------------ helpers */
const sleep = (ms) => new Promise((ok) => setTimeout(ok, ms));
const hash = (s) => crypto.createHash('sha256').update(s).digest('hex');
const mb = (n) => `${(n / 1024 / 1024).toFixed(1)} MB`;
const run = promisify(execFile);
const tmpDir = await fsp.mkdtemp(path.join(process.env.PEAK_IMPORT_TMP || os.tmpdir(), 'peak-import-'));

async function retry(what, fn, tries = 4) {
  for (let i = 1; ; i++) {
    try { return await fn(); } catch (err) {
      if (i >= tries) throw err;
      console.warn(`  ${what} failed (${err.message}), trying again`);
      await sleep(2000 * i);
    }
  }
}
async function getManifest() {
  const r = await fetch(peakApi(''), { cache: 'no-store' });
  if (r.status === 404) throw new Error('Peak does not know this code (wrong, stopped or older than 7 days).');
  if (!r.ok) throw new Error(`Peak said ${r.status}`);
  return r.json();
}
async function download(t) {
  const r = await fetch(peakApi(`/tracks/${encodeURIComponent(t.id)}`));
  if (!r.ok) throw new Error(`Peak said ${r.status}`);
  const buf = Buffer.from(await r.arrayBuffer());
  if (buf.length !== t.size) throw new Error(`got ${buf.length} of ${t.size} bytes`);
  return buf;
}
async function secondsOf(buf, name) {
  const file = path.join(tmpDir, `song${path.extname(name) || '.bin'}`);
  await fsp.writeFile(file, buf);
  try {
    const { stdout } = await run('ffprobe', ['-v', 'error', '-show_entries', 'format=duration', '-of', 'csv=p=0', file]);
    const s = parseFloat(stdout);
    return Number.isFinite(s) ? Math.round(s * 10) / 10 : null;
  } catch { return null; } finally { await fsp.rm(file, { force: true }); }
}

/* ------------------------------------------------------------ import */
try {
  let manifest = await getManifest();
  console.log(`Peak library ${peak.code.slice(0, 4)}-${peak.code.slice(4)}: ${manifest.tracks.length} songs (${mb(manifest.totalBytes)}), ${manifest.playlists.length} playlists, ${manifest.status === 'ready' ? 'all uploaded' : `${manifest.uploaded.length} uploaded so far`}`);

  const lib = await (await homeCall('/api/library')).json();
  console.log(`Still Music home: ${lib.tracks.length} songs, ${lib.playlists.length} playlists`);
  const byKey = new Map();
  for (const t of lib.tracks) {
    const k = songKey(t.title || '', t.artist || '');
    if (!byKey.has(k)) byKey.set(k, []);
    byKey.get(k).push(t);
  }
  const haveIds = new Set(lib.tracks.map((t) => t.id));

  const stillIdOf = new Map(); // Peak track id → Still Music song id
  const items = new Map(); // Peak track id → playlist item
  const counts = { added: 0, already: 0, same: 0, failed: [] };
  const queue = [...manifest.tracks].sort((a, b) => a.createdAt - b.createdAt);
  let lastProgress = Date.now();

  while (queue.length) {
    const ready = new Set(manifest.uploaded);
    const i = queue.findIndex((t) => manifest.status === 'ready' || ready.has(t.id));
    if (i < 0) {
      if (Date.now() - lastProgress > 20 * 60 * 1000) throw new Error('Peak has not uploaded anything new for 20 minutes. Keep Peak open on the phone, then run this again.');
      process.stdout.write(`  waiting for the phone (${manifest.uploaded.length} of ${manifest.tracks.length} uploaded)\r`);
      await sleep(5000);
      manifest = await retry('reading Peak', getManifest);
      continue;
    }
    const [t] = queue.splice(i, 1);
    lastProgress = Date.now();
    const n = manifest.tracks.length - queue.length;
    const id = `peak-${hash(`${peak.origin}|${t.id}|${t.name}|${t.size}`).slice(0, 32)}`;
    if (haveIds.has(id)) {
      stillIdOf.set(t.id, id);
      const h = lib.tracks.find((x) => x.id === id);
      items.set(t.id, { title: h.title, artist: h.artist, album: h.album, seconds: h.duration, trackId: id });
      counts.already++;
      console.log(`[${n}/${manifest.tracks.length}] already moved: ${t.name}`);
      continue;
    }
    try {
      const buf = await retry(`downloading ${t.name}`, () => download(t));
      const tags = await readTags(new File([buf], t.name, { type: t.type }));
      // Peak keeps renders as "<song> - Original": that is the song's name, not "Original" by <song>.
      if (/^original$/i.test(tags.title || '') && tags.artist) { tags.title = tags.artist; tags.artist = ''; }
      const seconds = await secondsOf(buf, t.name);
      const twin = (byKey.get(songKey(tags.title || '', tags.artist || '')) || [])
        .find((x) => seconds && x.duration && Math.abs(x.duration - seconds) <= 3)
        // Untagged files have no artist: the same name at the same length (within half a second) is the same song.
        || (!tags.artist && seconds && lib.tracks.find((x) => x.duration && Math.abs(x.duration - seconds) <= 0.5
          && songKey(x.title || '', '').split('|').slice(0, 2).join('|') === songKey(tags.title || '', '').split('|').slice(0, 2).join('|')));
      if (twin) {
        stillIdOf.set(t.id, twin.id);
        items.set(t.id, { title: twin.title, artist: twin.artist, album: twin.album, seconds: twin.duration, trackId: twin.id });
        counts.same++;
        console.log(`[${n}/${manifest.tracks.length}] in the library already: ${tags.artist ? `${tags.artist} - ` : ''}${tags.title}`);
        continue;
      }
      const meta = { title: tags.title, artist: tags.artist, album: tags.album, format: tags.format, quality: tags.quality, added: t.createdAt || Date.now(), file: t.name };
      if (seconds) meta.duration = seconds;
      if (!dry) {
        await retry(`sending ${t.name} home`, async () => {
          const r = await homeCall(`/api/songs/${id}`, {
            method: 'PUT',
            headers: { 'content-length': String(buf.length), 'x-still-meta': Buffer.from(JSON.stringify(meta)).toString('base64') },
            body: buf,
          });
          if (r.status === 410) throw Object.assign(new Error('deleted in Still Music before'), { final: true });
        }, 3).catch((err) => { if (err.final) return; throw err; });
      }
      stillIdOf.set(t.id, id);
      items.set(t.id, { title: meta.title, artist: meta.artist, album: meta.album, seconds, trackId: id });
      const k = songKey(meta.title || '', meta.artist || '');
      if (!byKey.has(k)) byKey.set(k, []);
      byKey.get(k).push({ id, ...meta, duration: seconds });
      counts.added++;
      console.log(`[${n}/${manifest.tracks.length}] ${dry ? 'would add' : 'added'}: ${meta.artist ? `${meta.artist} - ` : ''}${meta.title} (${mb(buf.length)})`);
    } catch (err) {
      counts.failed.push(`${t.name}: ${err.message}`);
      console.error(`[${n}/${manifest.tracks.length}] FAILED ${t.name}: ${err.message}`);
    }
  }

  // Playlists: Peak's names, songs in Peak's order. A name another playlist has gets "(Peak Studio)".
  const taken = new Map(lib.playlists.map((p) => [p.name.toLowerCase(), p.id]));
  const lists = [];
  for (const pl of manifest.playlists) {
    const id = `peak-pl-${hash(`${peak.origin}|${pl.id}`).slice(0, 32)}`;
    const owner = taken.get(pl.name.toLowerCase());
    const name = owner && owner !== id ? `${pl.name} (Peak Studio)` : pl.name;
    const songs = pl.trackIds.map((x) => items.get(x)).filter(Boolean);
    lists.push({ id, name, source: 'Peak Studio', items: songs, created: pl.createdAt || Date.now(), updated: Date.now() });
    console.log(`playlist ${name}: ${songs.length} of ${pl.trackIds.length} songs`);
  }
  if (lists.length && !dry) await homeCall('/api/changes', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ playlists: lists }) });

  console.log(`\n${dry ? 'Dry run: would add' : 'Added'} ${counts.added} songs, ${counts.same} were in the library already, ${counts.already} moved before; ${lists.length} playlists.`);
  if (counts.failed.length) {
    console.log(`${counts.failed.length} failed (run again to retry them):`);
    for (const f of counts.failed) console.log(`  ${f}`);
    process.exitCode = 1;
  }
} catch (err) {
  console.error(err.message);
  process.exitCode = 1;
} finally {
  await fsp.rm(tmpDir, { recursive: true, force: true });
}
