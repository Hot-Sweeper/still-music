// Writes the fixtures CoverBounceTest checks the phone's cover bounce against: test songs made
// from a recipe (sines and xorshift32 noise at 22050 Hz), each run through the page's own
// map.js (android/app/src/main/assets/impacts, which imports the desktop's app/impacts.js),
// with what the desktop finds in it (kicks, tempo, punch), the kick map the phone keeps, the
// desktop's pulseAt sampled every 10 ms, and the reference spring for docs/connect-clock.md
// run frame by frame. The desktop owner can use the same reference for beatFrame.
//
//   node android/tools/impacts-fixtures.mjs [--wav <dir>]
//
// --wav also writes each song as a 16 bit WAV (to try the page itself in a browser).
// Run it again when app/impacts.js or beatFrame changes.
import fs from 'node:fs';
import path from 'node:path';
import { registerHooks } from 'node:module';
import { fileURLToPath, pathToFileURL } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const assets = path.join(here, '../app/src/main/assets/impacts');
const app = path.join(here, '../../app');
// In the app map.js sits next to app/impacts.js (the soundArtAssets task copies it there); here it is read where it is.
registerHooks({
  resolve(spec, ctx, next) {
    if (spec === './app/impacts.js' && ctx.parentURL?.endsWith('/assets/impacts/map.js')) return next(pathToFileURL(path.join(app, 'impacts.js')).href, ctx);
    return next(spec, ctx);
  },
});
const { kickMap, songMap } = await import(pathToFileURL(path.join(assets, 'map.js')).href);
const { findImpacts, pulseAt, bounceOf } = await import(pathToFileURL(path.join(app, 'impacts.js')).href);

const RATE = 22050;
const out = path.join(here, '../app/src/test/resources/impacts-fixtures.json');
const wavAt = process.argv.indexOf('--wav');
const wavDir = wavAt > 0 ? process.argv[wavAt + 1] : null;

function xorshift(seed) {
  let s = seed >>> 0 || 1;
  return () => { s ^= s << 13; s >>>= 0; s ^= s >>> 17; s ^= s << 5; s >>>= 0; return s / 4294967296 * 2 - 1; };
}

/** A song: kicks every `beat` s from `first` (falling 150 to 50 Hz), hats on the eighths, a snare on 2 and 4, a quiet chord under it. */
function song({ secs, beat = 0.5, first = 0.25, kicks = true, seed = 1 }) {
  const n = Math.round(secs * RATE);
  const x = new Float32Array(n);
  const noise = xorshift(seed);
  // a quiet chord all through
  for (let i = 0; i < n; i++) { const t = i / RATE; x[i] = 0.04 * (Math.sin(2 * Math.PI * 220 * t) + Math.sin(2 * Math.PI * 277.2 * t) + Math.sin(2 * Math.PI * 329.6 * t)); }
  if (!kicks) return x;
  for (let b = 0; first + b * beat < secs; b++) {
    const at = first + b * beat;
    const i0 = Math.round(at * RATE);
    // the kick: a sine falling from 150 to 50 Hz, the phase integrated
    let ph = 0;
    for (let i = 0; i < 0.35 * RATE && i0 + i < n; i++) {
      const t = i / RATE;
      ph += 2 * Math.PI * (50 + 100 * Math.exp(-t / 0.03)) / RATE;
      x[i0 + i] += 0.8 * Math.exp(-t / 0.16) * Math.sin(ph);
    }
    // the snare on 2 and 4: noise and a 200 Hz body
    if (b % 2 === 1) for (let i = 0; i < 0.2 * RATE && i0 + i < n; i++) { const t = i / RATE; x[i0 + i] += Math.exp(-t / 0.06) * (0.25 * noise() + 0.15 * Math.sin(2 * Math.PI * 200 * t)); }
    // hats on the eighths: short noise, its low end taken out by a first difference
    for (const off of [0, beat / 2]) {
      const j0 = Math.round((at + off) * RATE);
      let last = 0;
      for (let i = 0; i < 0.04 * RATE && j0 + i < n; i++) { const v = noise(); x[j0 + i] += 0.12 * Math.exp(-i / RATE / 0.012) * (v - last); last = v; }
    }
  }
  return x;
}

// Reference for the desktop handover. Measure the strongest kernel in
// isolation, including the spring's response, in 4 ms song-time steps.
function peakLead(idx, W) {
  if (!idx?.ht.length) return 0;
  let j = 0;
  for (let i = 1; i < idx.hs.length; i++) if (idx.hs[i] > idx.hs[j]) j = i;
  const one = { ...idx, ht: [0] };
  for (const k of ['hs', 'hw', 'hr', 'hp', 'hq2', 'hq', 'hd']) one[k] = [idx[k][j]];
  let x = 0, v = 0, peak = 0, lead = 0;
  for (let i = -75; i <= 75; i++) {
    const t = i * .004;
    v += (W * W * (pulseAt(one, t) - x) - 2 * W * v) * .004;
    x += v * .004;
    if (x > peak) { peak = x; lead = t; }
  }
  return lead;
}


function spring(map, frames) {
  const W = map.W || 60;
  const lead = peakLead(map.kidx, W);
  const B = { x: 0, v: 0, k: 0 };
  const rows = [];
  for (const { t, dt, playing } of frames) {
    B.k += ((playing ? 1 : 0) - B.k) * Math.min(1, dt * (playing ? 2.2 : 4));
    for (let n = Math.ceil(dt / .004), h = dt / n, i = 0; i < n; i++) {
      const target = playing && map.kidx ? pulseAt(map.kidx, t + lead - (n - 1 - i) * h) : 0;
      const a = W * W * (target * B.k - B.x) - 2 * W * B.v;
      B.v += a * h;
      B.x += B.v * h;
    }
    rows.push([+t.toFixed(5), +B.x.toFixed(7), +B.k.toFixed(7)]);
  }
  return rows;
}

function wav(file, x) {
  const b = Buffer.alloc(44 + x.length * 2);
  b.write('RIFF', 0); b.writeUInt32LE(36 + x.length * 2, 4); b.write('WAVE', 8); b.write('fmt ', 12);
  b.writeUInt32LE(16, 16); b.writeUInt16LE(1, 20); b.writeUInt16LE(1, 22); b.writeUInt32LE(RATE, 24); b.writeUInt32LE(RATE * 2, 28);
  b.writeUInt16LE(2, 32); b.writeUInt16LE(16, 34); b.write('data', 36); b.writeUInt32LE(x.length * 2, 40);
  for (let i = 0; i < x.length; i++) b.writeInt16LE(Math.max(-32768, Math.min(32767, Math.round(x[i] * 32767))), 44 + i * 2);
  fs.writeFileSync(file, b);
}

const CASES = [
  { name: 'kicks at 120 bpm', recipe: { secs: 16, beat: 0.5, first: 0.25, seed: 7 } },
  { name: 'no kicks', recipe: { secs: 10, kicks: false, seed: 3 } },
];
// Preview stream integration test. Pipe the same mono WAV through the
// phone's actual reader and back into the detector without a disk copy.
if (process.argv.includes('--preview-wav')) {
  wav(1, song(CASES[0].recipe));
  process.exit(0);
}
if (process.argv.includes('--preview-map')) {
  const b = fs.readFileSync(0);
  if (b.toString('ascii', 0, 4) !== 'RIFF' || b.readUInt32LE(24) !== RATE || b.length !== b.readUInt32LE(40) + 44)
    throw Error('Expected the complete preview WAV');
  const pcm = Float32Array.from({ length: (b.length - 44) / 2 }, (_, i) => b.readInt16LE(44 + 2 * i) / 32768);
  fs.writeFileSync(1, JSON.stringify(songMap(pcm, RATE)));
  process.exit(0);
}

const cases = [];
for (const c of CASES) {
  const x = song(c.recipe);
  if (wavDir) { fs.mkdirSync(wavDir, { recursive: true }); wav(path.join(wavDir, c.name.replace(/\W+/g, '-') + '.wav'), x); }
  const t0 = performance.now();
  const map = kickMap(x, RATE);
  const ms = performance.now() - t0;
  // What the desktop's app.js keeps for the same song (impactsOf): its kidx is the map's idx.
  const r = findImpacts(x, RATE);
  const b = bounceOf(r);
  const desk = { kidx: b?.idx || null, W: b?.W || 60 };
  const pulse = [];
  if (desk.kidx) for (let t = 0; t <= c.recipe.secs; t += 0.01) pulse.push([+t.toFixed(2), +pulseAt(desk.kidx, +t.toFixed(2)).toFixed(6)]);
  // Playing from 3 s for 2 s at 60 frames a second, then paused for half a second.
  const frames = [];
  let t = 3;
  for (let i = 0; i < 120; i++) { t += 1 / 60; frames.push({ t, dt: 1 / 60, playing: true }); }
  for (let i = 0; i < 30; i++) frames.push({ t, dt: 1 / 60, playing: false });
  cases.push({
    name: c.name, recipe: c.recipe,
    kicks: r.kicks.hits.map((h) => h.t), bpm: r.tempo.bpm, punch: r.character?.punch ?? null,
    map, pulse, spring: spring(desk, frames), ms: Math.round(ms),
  });
  console.log(`${c.name}: ${r.kicks.hits.length} kicks, ${r.tempo.bpm} bpm, punch ${r.character?.punch}, ${map.n} hits to follow, W ${map.W}, ${Math.round(ms)} ms`);
}
fs.writeFileSync(out, JSON.stringify({ note: 'Made by android/tools/impacts-fixtures.mjs from app/impacts.js and the page map.js; do not edit.', rate: RATE, cases }) + '\n');
console.log('wrote', path.relative(process.cwd(), out));

// Same isolated clicks as AudibleClockTest. Analyse the PCM once with the production page.
const clicks = new Float32Array(6 * RATE);
for (let t = .25; t < 6; t += .5) {
  let phase = 0;
  for (let i = 0; i < .1 * RATE; i++) {
    const u = i / RATE;
    phase += 2 * Math.PI * (50 + 100 * Math.exp(-u / .03)) / RATE;
    clicks[Math.round(t * RATE) + i] = Math.round(26000 * Math.exp(-u / .025) * Math.sin(phase)) / 32768;
  }
}
fs.writeFileSync(path.join(path.dirname(out), 'clock-clicks.json'), JSON.stringify(kickMap(clicks, RATE)) + '\n');
