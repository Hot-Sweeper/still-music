// Decodes songs with ffmpeg (at low priority) on a worker thread of the main
// process and works out what the app needs from them there: the measure
// (loudness, edges, tempo and beat), the impacts the full view moves to and the
// listening clips, and Auto's sound settings (autoadjust.js). Only small results
// go back, so the window's own thread never decodes or copies a song and never
// misses a frame for it.
import { parentPort } from 'node:worker_threads';
import { spawn, spawnSync } from 'node:child_process';
import os from 'node:os';
import { measureSamples } from '../app/chain.js';
import { clipsFrom } from '../app/sound.js';
import { findImpacts } from '../app/impacts.js';
import { autoAdjust } from '../app/autoadjust.js';

// Background work runs at nice 15 and only on idle CPU time (SCHED_IDLE, where chrt is there),
// one song at a time with one thread; what someone is waiting for (the full view's impacts) at 5,
// at once. The levels are the computer's own, not added to the app's: a desktop that raises
// the app's priority (a negative nice) would otherwise lift ffmpeg along with it. With `peak`, ffmpeg's astats also reads the song's highest
// sample on the way, at the file's own rate and channels (before the mix down
// and the resampling, which would hide some of it): the decoded samples come
// back with `peakDb` (dBFS, rounded up to 0.1 dB, null for silence).
const PEAK_LINE = /Peak level dB:\s*(-?inf|-?[\d.]+)/;
function decode(src, rate, nice = 15, channels = 1, peak = false) {
  return new Promise((ok, fail) => {
    const input = src.path || src.url;
    const ff = [...(peak ? ['-v', 'info', '-hide_banner', '-nostats'] : ['-v', 'error']), '-nostdin', ...(src.url ? ['-rw_timeout', '30000000'] : []), '-i', input, '-vn',
      ...(peak ? ['-af', 'astats=metadata=0:measure_perchannel=none:measure_overall=Peak_level'] : []),
      '-ac', String(channels), '-ar', String(rate), '-threads', '1', '-f', 'f32le', '-'];
    const p = process.platform === 'win32' ? spawn('ffmpeg', ff, { windowsHide: true }) : spawn(...niced(nice, ['ffmpeg', ...ff]));
    if (process.platform === 'win32') try { os.setPriority(p.pid, nice >= 10 ? os.constants.priority.PRIORITY_LOW : os.constants.priority.PRIORITY_BELOW_NORMAL); } catch {}
    const chunks = [];
    let n = 0, err = '';
    p.stdout.on('data', (c) => { chunks.push(c); n += c.length; });
    p.stderr.on('data', (d) => { err += d; });
    const timer = setTimeout(() => p.kill('SIGKILL'), 180000);
    p.on('error', (e) => { clearTimeout(timer); fail(e); });
    p.on('close', (code) => {
      clearTimeout(timer);
      if (code !== 0 || n < 4096) return fail(new Error(err.trim().split('\n').filter((l) => !/^\[Parsed_astats|^\s*(Stream|Input|Output|Duration|Metadata|size=)/.test(l)).pop() || `ffmpeg ended with ${code}`));
      const b = Buffer.concat(chunks, n);
      const aligned = b.byteOffset % 4 ? Uint8Array.prototype.slice.call(b) : b;
      const samples = new Float32Array(aligned.buffer, aligned.byteOffset, Math.floor(n / 4));
      if (peak) {
        const m = PEAK_LINE.exec(err);
        // No line (an ffmpeg without astats): unknown, so the song is never turned up.
        samples.peakDb = !m || /inf/.test(m[1]) ? null : Math.ceil(Number(m[1]) * 10) / 10;
      }
      ok(samples);
    });
  });
}

// chrt (util-linux) is tried once: where it is missing or not allowed, nice alone.
let chrt = null;
const CHRT = () => (chrt ??= process.platform === 'linux' && spawnSync('chrt', ['--idle', '0', 'true'], { timeout: 3000 }).status === 0);
/** The command that runs `cmd` at the computer's nice level `nice` (never above it), idle only when it is background work. */
function niced(nice, cmd) {
  const by = Math.max(0, nice - os.getPriority());
  return nice >= 10 && CHRT() ? ['chrt', ['--idle', '0', 'nice', '-n', String(by), ...cmd]] : ['nice', ['-n', String(by), ...cmd]];
}

// Background songs one after the other: the level pass and listening never decode two at once.
let line = Promise.resolve();
const BACKGROUND = new Set(['measure', 'clips']);
parentPort.on('message', (m) => {
  if (!BACKGROUND.has(m.type)) return job(m);
  line = line.then(() => job(m));
});
async function job({ id, type, src }) {
  try {
    if (type === 'measure') {
      const x = await decode(src, 22050, 15, 1, true);
      parentPort.postMessage({ id, result: measureSamples(x, 22050, x.peakDb) });
    } else if (type === 'impacts') {
      parentPort.postMessage({ id, result: findImpacts(await decode(src, 22050, 5), 22050) });
    } else if (type === 'auto') {
      // Someone is waiting for it (Auto in the sound settings): both channels, 22 kHz, nice 5.
      const x = await decode(src, 22050, 5, 2), n = x.length >> 1, L = new Float32Array(n), R = new Float32Array(n);
      for (let i = 0; i < n; i++) { L[i] = x[2 * i]; R[i] = x[2 * i + 1]; }
      parentPort.postMessage({ id, result: autoAdjust(L, R, 22050) });
    } else if (type === 'clips') {
      const ch = await decode(src, 48000, 15, 1, true);
      const { clap, eg } = clipsFrom(ch);
      parentPort.postMessage({ id, result: { clap, eg, measure: measureSamples(ch, 48000, ch.peakDb) } }, [...clap.map((c) => c.buffer), eg.buffer]);
    } else throw new Error(`unknown job ${type}`);
  } catch (err) {
    parentPort.postMessage({ id, error: String(err?.message || err) });
  }
}
