// The listening files: the two models that hear songs (embed-worker.mjs), about 603 MB. Nothing
// here goes to the network by itself: get() runs only after the person said yes in the window
// (app/app.js, "listening files"), and again at the next start when a yes was cut short. The files
// come from huggingface.co at fixed revisions, each checked by size and SHA-256 before it counts,
// and a cut download goes on from its .part. The same list and hashes as the phone's
// (android listen/Models.kt), plus the small files transformers.js reads.
//
// Where they are, first match wins:
//   1. STILL_MUSIC_MODELS;
//   2. the folder picked in Settings, Library (listening.json in the profile);
//   3. ~/Data/still-music/models when it is whole: where they lived until December 2026. Read in
//      place, never written, moved or deleted;
//   4. the app's own data folder: $XDG_DATA_HOME/still-music/models (~/.local/share), on Windows
//      %LOCALAPPDATA%\Still Music\models, on macOS ~/Library/Application Support/Still Music/models.
'use strict';

const path = require('node:path');
const os = require('node:os');
const fs = require('node:fs/promises');
const fsSync = require('node:fs');
const crypto = require('node:crypto');
const { Readable, Transform } = require('node:stream');
const { pipeline } = require('node:stream/promises');

const CLAP = 'Xenova/larger_clap_music_and_speech', CLAP_REV = 'e9fd5ac1dbf3280936a7fc3ec8a020453ff184db';
const GEMMA = 'onnx-community/embeddinggemma-2-ONNX', GEMMA_REV = 'daa72c51243991dfcaf9f9137d2c573d8f7790c0';
const item = (repo, rev) => (file, size, sha256) => ({ repo, rev, file, size, sha256 });
const clap = item(CLAP, CLAP_REV), gemma = item(GEMMA, GEMMA_REV);
// Small ones first, so a wrong address or a refused request shows before the long ones.
const FILES = [
  clap('config.json', 596, '82a388031546d4dd20069ed73a39990baf033fa5f3b057386bc05ed09ece3322'),
  clap('preprocessor_config.json', 541, '9739f58296aa6f9ac18008fd0150fb2649bc554985fbde86d0a4041c882ac753'),
  clap('tokenizer_config.json', 1392, '2c964a338683aec3695ea37687271e75b40905233f5d2a5bbb9be8cb40c4d0a0'),
  gemma('config.json', 5031, '8d011bfe08b5e345bbe0b81e5c6fd02c381920b345b986047bc2a33ce7b90d1d'),
  gemma('preprocessor_config.json', 560, '9344893f8d0573a46ebb2ca54c03f56d044cea194c8dcfb1f4d652240ac21daa'),
  gemma('processor_config.json', 1788, '168f6a08522f3ce5dea596d94d003af2fd691742d4f41fe1f9d8cce76bfbf69c'),
  gemma('tokenizer_config.json', 1599, '17bd5d6e9364ca49a534e1502076593317c298d4a663623091ed45388f004874'),
  gemma('chat_template.jinja', 1016, '4b852efc0b9960283e735363331e6f325b33bc74bdbaa076f595bc4e9b94d85e'),
  clap('tokenizer.json', 2108774, 'dc239041d98de27ffc3975473a1a23e3db4c937b23c138c38bbc66588bd247e5'),
  gemma('tokenizer.json', 32170510, '4d777ef5bdc1aa36227abdfb77c3e49e7b9c892d16e1b6bda41c393504828be4'),
  clap('onnx/audio_model_quantized.onnx', 78155433, '021dd4fb962b4ed20cc3a6730b09e0ccf9f9c49931047032118a3b64828513a6'),
  clap('onnx/text_model_quantized.onnx', 126603262, '8f9f29c5f6adee917553d4b3a70729c731c0d18b88efca0ae67c1a1fc278f3b6'),
  gemma('onnx/audio_encoder_q4.onnx', 245543, 'c4cce3370e72262280d00293cac038896050a03a8e9a27e10b061ca97510296e'),
  gemma('onnx/audio_encoder_q4.onnx_data', 189075968, 'ba9328e6341360974083085b44b2bba265003bda564740f7c4c23ed9928f17e2'),
  gemma('onnx/model_q4.onnx', 490742, 'f9eeba97acddf139b8ee2ddf04bc30dceafa88de93fadf74d7644e0d61a477a9'),
  gemma('onnx/model_q4.onnx_data', 174028800, 'c3975f2d1ab7a1878ae31a7d7a9b7804a827aff3800b60dfceafce21cac3df49'),
];
const SOURCE = 'https://huggingface.co';
/** Room left on the drive once the files are here. */
const SPARE = 1024 ** 3;

const at = (dir, f) => path.join(dir, ...f.repo.split('/'), ...f.file.split('/'));
const sizeOf = (p) => fs.stat(p).then((s) => (s.isFile() ? s.size : 0), () => 0);
/** Every file there at its full size (each was checked by its hash when it came). */
async function whole(dir, files = FILES) {
  for (const f of files) if (await sizeOf(at(dir, f)) !== f.size) return false;
  return true;
}
/** Bytes here so far, whole files and parts. */
async function have(dir, files = FILES) {
  let n = 0;
  for (const f of files) {
    const full = await sizeOf(at(dir, f));
    n += full === f.size ? f.size : Math.min(await sizeOf(`${at(dir, f)}.part`), f.size);
  }
  return n;
}
const oldFolder = (home = os.homedir()) => path.join(home, 'Data', 'still-music', 'models');
function ownFolder({ env = process.env, home = os.homedir(), platform = process.platform } = {}) {
  if (platform === 'win32') return path.join(env.LOCALAPPDATA || path.join(home, 'AppData', 'Local'), 'Still Music', 'models');
  if (platform === 'darwin') return path.join(home, 'Library', 'Application Support', 'Still Music', 'models');
  const data = env.XDG_DATA_HOME && path.isAbsolute(env.XDG_DATA_HOME) ? env.XDG_DATA_HOME : path.join(home, '.local', 'share');
  return path.join(data, 'still-music', 'models');
}
/** { dir, kind: 'env' | 'picked' | 'old' | 'own' }, in the order above. */
async function findFolder({ env = process.env, home = os.homedir(), platform = process.platform, picked = null, files = FILES } = {}) {
  if (env.STILL_MUSIC_MODELS) return { dir: env.STILL_MUSIC_MODELS, kind: 'env' };
  if (picked) return { dir: picked, kind: 'picked' };
  const old = oldFolder(home);
  if (await whole(old, files)) return { dir: old, kind: 'old' };
  return { dir: ownFolder({ env, home, platform }), kind: 'own' };
}

async function hashOf(file) {
  const h = crypto.createHash('sha256');
  for await (const chunk of fsSync.createReadStream(file, { highWaterMark: 1 << 20 })) h.update(chunk);
  return h.digest('hex');
}
const fail = (code, message = code) => Object.assign(new Error(message), { code });

/**
 * The files of one profile. `conf` is where the answer and a picked folder are kept, `tell(state)`
 * hears every change, `ready()` runs once the files are whole. Nothing is fetched before get().
 */
function createListening({ conf, tell = () => {}, env = process.env, home = os.homedir(), platform = process.platform, files = FILES, source = env.STILL_MUSIC_MODELS_FROM || SOURCE, spare = SPARE, retryMs = 5 * 60_000, stallMs = 60_000, fetcher = (...a) => fetch(...a) }) {
  const total = files.reduce((n, f) => n + f.size, 0);
  const S = { dir: '', kind: 'own', ready: false, have: 0, busy: null, error: null };
  let saved = { want: false, dir: null, found: false };
  let run = null; // { abort, done } while files come
  let again = 0, told = 0;

  // Only what the app put there itself may be taken away again.
  const removable = () => S.kind === 'own' || (S.kind === 'picked' && !saved.found && path.resolve(S.dir) !== path.resolve(oldFolder(home)));
  const view = () => ({ ready: S.ready, have: S.have, total, busy: S.busy, error: S.error, dir: S.dir, kind: S.kind, removable: removable(), wanted: saved.want });
  const push = (soon) => {
    const now = Date.now();
    if (soon && now - told < 250) return;
    told = now;
    tell(view());
  };
  async function save() {
    await fs.mkdir(path.dirname(conf), { recursive: true });
    await fs.writeFile(`${conf}.tmp`, JSON.stringify(saved, null, 2));
    await fs.rename(`${conf}.tmp`, conf);
  }
  async function look() {
    Object.assign(S, await findFolder({ env, home, platform, picked: saved.dir, files }));
    S.have = await have(S.dir, files);
    S.ready = await whole(S.dir, files);
  }
  /** At start: where they are. A download somebody said yes to and that was cut short goes on. */
  async function open() {
    try { saved = { ...saved, ...JSON.parse(await fs.readFile(conf, 'utf8')) }; } catch {}
    await look();
    if (!S.ready && saved.want) void get();
    push();
    return view();
  }

  async function one(f, base, signal) {
    const file = at(S.dir, f), part = `${file}.part`;
    await fs.mkdir(path.dirname(file), { recursive: true });
    let got = await sizeOf(part);
    if (got > f.size) { await fs.rm(part, { force: true }); got = 0; }
    if (got < f.size) {
      const stall = new AbortController();
      let timer = setTimeout(() => stall.abort(), stallMs);
      try {
        const r = await fetcher(`${source}/${f.repo}/resolve/${f.rev}/${f.file}`, {
          headers: { 'accept-encoding': 'identity', ...(got ? { range: `bytes=${got}-` } : {}) },
          signal: AbortSignal.any([signal, stall.signal]),
        });
        if (r.status !== 200 && r.status !== 206) { r.body?.cancel().catch(() => {}); throw fail('net', `answered ${r.status}`); }
        if (r.status === 200) got = 0;
        const count = new Transform({ transform(chunk, _e, done) {
          clearTimeout(timer);
          timer = setTimeout(() => stall.abort(), stallMs);
          got += chunk.length;
          S.have = base + Math.min(got, f.size);
          push(true);
          done(null, chunk);
        } });
        await pipeline(Readable.fromWeb(r.body), count, fsSync.createWriteStream(part, { flags: r.status === 206 ? 'a' : 'w' }));
      } finally { clearTimeout(timer); }
      if (got !== f.size) { if (got > f.size) await fs.rm(part, { force: true }); throw fail('net', `got ${got} of ${f.size} bytes`); }
    }
    if (await hashOf(part) !== f.sha256) { await fs.rm(part, { force: true }); throw fail('broken', `${f.file} did not match its hash`); }
    if (signal.aborted) throw fail('stopped');
    await fs.rename(part, file);
  }
  async function fetchAll(signal) {
    // A picked folder that is gone (its drive is not mounted) is never made anew on another drive.
    if (S.kind === 'picked') await fs.access(S.dir).catch(() => { throw fail('folder'); });
    else await fs.mkdir(S.dir, { recursive: true }).catch(() => { throw fail('folder'); });
    await fs.access(S.dir, fsSync.constants.W_OK).catch(() => { throw fail('folder'); });
    const disk = await fs.statfs(S.dir);
    if (disk.bavail * disk.bsize < total - S.have + spare) throw fail('space');
    let base = 0;
    for (const f of files) {
      if (signal.aborted) throw fail('stopped');
      if (await sizeOf(at(S.dir, f)) !== f.size) {
        for (let tries = 0; ; tries++) {
          try { await one(f, base, signal); break; } catch (err) {
            if (signal.aborted || tries >= 2 || err.code === 'ENOSPC') throw err;
            await new Promise((r) => setTimeout(r, Math.min(retryMs, 1500 * 2 ** tries)));
          }
        }
      }
      base += f.size;
      S.have = base;
      push(true);
    }
  }
  /** Yes: gets what is missing. Settles when done, stopped or failed; the state says which. */
  function get() {
    clearTimeout(again);
    if (run) return run.done;
    if (S.ready || S.busy) return Promise.resolve(view());
    const abort = new AbortController();
    S.busy = 'getting';
    S.error = null;
    const me = { abort };
    run = me;
    me.done = (async () => {
      try {
        if (!saved.want) { saved.want = true; await save(); }
        push();
        await fetchAll(abort.signal);
        S.ready = true;
        saved.want = false;
        await save();
      } catch (err) {
        if (!abort.signal.aborted) {
          S.error = err.code === 'ENOSPC' ? 'space' : ['space', 'folder', 'broken'].includes(err.code) ? err.code : 'net';
          // The yes still stands: it tries again by itself in a while.
          again = setTimeout(get, retryMs);
          again.unref?.();
        }
      }
      S.busy = null;
      run = null;
      push();
      return view();
    })();
    return me.done;
  }
  /** Cancel: what came stays, and nothing more comes until the person goes on. */
  async function stop() {
    clearTimeout(again);
    saved.want = false;
    S.error = null;
    run?.abort.abort();
    await run?.done;
    await save();
    S.have = await have(S.dir, files);
    push();
    return view();
  }
  /** The app closes: the part stays and the yes with it. */
  function close() { clearTimeout(again); run?.abort.abort(); }

  /** Deletes exactly the files this list names, then the folders that are empty after it. */
  async function drop(dir) {
    const dirs = new Set();
    for (const f of files) {
      for (const p of [at(dir, f), `${at(dir, f)}.part`]) await fs.rm(p, { force: true });
      for (let d = path.dirname(at(dir, f)); d.startsWith(dir + path.sep); d = path.dirname(d)) dirs.add(d);
    }
    for (const d of [...dirs].sort((a, b) => b.length - a.length)) await fs.rmdir(d).catch(() => {});
  }
  async function remove() {
    if (!removable()) return view();
    await stop();
    await drop(S.dir);
    await look();
    push();
    return view();
  }
  /**
   * Another folder. Files already whole in it are used as they are; else what is here goes along
   * (copied, and the copies checked by size, before the old ones go), so nothing comes down twice.
   */
  async function use(to) {
    if (S.kind === 'env' || S.busy === 'moving' || !path.isAbsolute(to || '')) return view();
    const on = !!run;
    if (on) { run.abort.abort(); await run.done; }
    clearTimeout(again);
    let dir = path.resolve(to), found = await whole(dir, files);
    if (!found) {
      // The files get a folder of their own unless the picked one is empty or already theirs.
      const names = await fs.readdir(dir).catch(() => []);
      if (names.some((n) => !files.some((f) => f.repo.startsWith(`${n}/`)))) dir = path.join(dir, 'still-music-models');
      found = await whole(dir, files);
    }
    const from = S.dir;
    if (dir === path.resolve(from)) { if (on) void get(); return view(); }
    const mine = removable();
    S.busy = 'moving';
    S.error = null;
    push();
    const made = [];
    try {
      await fs.mkdir(dir, { recursive: true });
      if (!found) {
        const disk = await fs.statfs(dir);
        if (disk.bavail * disk.bsize < S.have + spare) throw fail('space');
        for (const f of files) {
          for (const end of ['', '.part']) {
            const a = at(from, f) + end, b = at(dir, f) + end, size = await sizeOf(a);
            if (!size || await sizeOf(b) === size) continue;
            await fs.mkdir(path.dirname(b), { recursive: true });
            made.push(b);
            await fs.copyFile(a, b);
            if (await sizeOf(b) !== size) throw fail('folder');
          }
        }
      }
      saved.dir = dir;
      saved.found = found;
      await save();
      if (mine) await drop(from);
    } catch (err) {
      for (const p of made) await fs.rm(p, { force: true }).catch(() => {});
      S.error = err.code === 'ENOSPC' || err.code === 'space' ? 'space' : 'folder';
    }
    S.busy = null;
    await look();
    if (on && !S.ready) void get();
    push();
    return view();
  }

  return { open, view, get, stop, remove, use, close, total };
}

module.exports = { FILES, SOURCE, createListening, findFolder, oldFolder, ownFolder, whole, have, at };
