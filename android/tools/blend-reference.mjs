// The desktop's crossfade planner (planBlend in app/blend.js) on a few hundred
// made up pairs of songs, for the phone's port (Blend.kt, BlendParityTest) to
// match. Some songs are measured from synthetic signals with chain.js's own
// edgesOf, loudnessOf and feelOf, the rest have edges made by hand: fade-outs
// of every length, hard cuts, last hits that ring, quiet and slow intros,
// silence at either side, clear and unclear beats, old measures without the
// envelopes, unmeasured songs. Seeded, so the reference is always the same.
//   node android/tools/blend-reference.mjs
// writes android/app/src/test/resources/blend-cases.json.
import fs from 'node:fs';
import path from 'node:path';
import { runInNewContext } from 'node:vm';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, '../..');
const { planBlend } = await import(path.join(root, 'app/blend.js'));
const { edgesOf, feelOf, loudnessOf, EDGE_STEP, TARGET, CREST, LEVELS, levelGain } = await import(path.join(root, 'app/chain.js'));

// Run app.js's own levelRef and levelTarget without starting its UI. Android has
// no volume attenuation before the song processor, like desktop at full volume.
const app = fs.readFileSync(path.join(root, 'app/app.js'), 'utf8');
const source = app.match(/const LVL = [\s\S]*?(?=function syncLevel\(\))/)?.[0];
if (!source) throw new Error('Cannot locate levelRef and levelTarget in app.js');
function reference(every) {
  let choice;
  const store = { get: () => choice };
  const { levelTarget, crest } = runInNewContext(`${source}levelRef(); ({ levelTarget, crest: LVL.crest })`,
    { S: { every }, store, TARGET, CREST, LEVELS });
  const targets = {};
  for (choice of Object.keys(LEVELS)) targets[choice] = levelTarget();
  return { targets, crest };
}

/** mulberry32, seeded. */
function mulberry(s) {
  return () => {
    s = (s + 0x6d2b79f5) | 0;
    let t = Math.imul(s ^ (s >>> 15), 1 | s);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}
const rand = mulberry(20261215);
const pick = (xs) => xs[Math.floor(rand() * xs.length)];
const between = (lo, hi) => lo + (hi - lo) * rand();
const r2 = (x) => Math.round(x * 100) / 100;
const r3 = (x) => Math.round(x * 1000) / 1000;
const half = (x) => Math.max(-60, Math.round(x * 2) / 2);

const songs = [];

// Songs measured from synthetic signals (8 kHz mono, kicks and hats on a grid,
// or loose noise bursts for no clear beat), shaped by an intro and an ending.
const RATE = 8000;
function synth(i) {
  const len = between(20, 34), lead = pick([0, 0, 0.3, 1.1, 2.4]), trail = pick([0, 0, 0.4, 1.5, 3]);
  const bpm = between(72, 176), phase = between(0, 60 / bpm), beaty = rand() < .7;
  const intro = pick(['hit', 'slow', 'quiet']), introLen = between(.5, 7);
  const ending = pick(['fade', 'fade', 'cut', 'ring', 'ring']), endLen = ending === 'fade' ? between(2, 12) : between(.6, 3.5);
  const total = lead + len + trail, n = Math.floor(total * RATE), ch = new Float32Array(n);
  const noise = mulberry(1000 + i);
  const hits = [];
  if (beaty) for (let t = lead + phase; t < lead + len; t += 60 / bpm) hits.push([t, 1]), hits.push([t + 30 / bpm, .35]);
  else for (let t = lead; t < lead + len; t += between(.05, .6)) hits.push([t, between(.2, 1)]);
  for (const [t, v] of hits) {
    const at = Math.floor(t * RATE);
    for (let k = 0; k < RATE * .18 && at + k < n; k++) {
      const d = Math.exp(-k / (RATE * .04));
      ch[at + k] += v * d * (v > .5 ? Math.sin(2 * Math.PI * 70 * k / RATE) : noise() * 2 - 1);
    }
  }
  for (let k = 0; k < n; k++) ch[k] += .08 * (noise() * 2 - 1) * (k / RATE >= lead && k / RATE < lead + len ? 1 : 0);
  // The shape over time: the intro, then the ending.
  for (let k = 0; k < n; k++) {
    const t = k / RATE - lead;
    let g = t < 0 || t >= len ? 0 : 1;
    if (g && intro === 'slow' && t < introLen) g = t / introLen;
    if (g && intro === 'quiet' && t < introLen) g = .2;
    const left = len - t;
    if (g && ending === 'fade' && left < endLen) g *= (left / endLen) ** 2;
    if (g && ending === 'ring' && left < endLen) g *= Math.exp(-3.5 * (endLen - left) / endLen);
    ch[k] *= g;
  }
  if (ending === 'ring') { // one last big hit at the start of the ring
    const at = Math.floor((lead + len - endLen) * RATE);
    for (let k = 0; at + k < n && k < endLen * RATE; k++) ch[at + k] += .9 * Math.exp(-k / (RATE * endLen / 4)) * Math.sin(2 * Math.PI * 55 * k / RATE);
  }
  const loud = loudnessOf(ch, RATE), edges = edgesOf(ch, RATE, loud), feel = feelOf(ch, RATE, edges);
  return { id: `synth-${i}`, loud, duration: r3(n / RATE), edges, feel };
}
for (let i = 0; i < 44; i++) songs.push(synth(i));

// Songs with edges made by hand, as the home would sync them.
function handmade(i) {
  const inAt = pick([0, 0, 0, .05, .4, 1.3, 3.2]), body = between(60, 280);
  const end = r2(inAt + body), duration = pick([r3(end + between(0, 4)), r3(end), r3(end + .5), 0]);
  const ending = pick(['fade', 'fade', 'long', 'cut', 'cut', 'ring', 'ring', 'quietOutro']);
  const intro = pick(['hit', 'hit', 'slow', 'quiet', 'swell']);
  const jitter = () => pick([0, 0, .5, -.5, 1, -1, -1.5]);
  const steps = Math.min(48, Math.floor(body / EDGE_STEP)), hsteps = Math.min(32, Math.floor(body / EDGE_STEP));
  let tail, last, out;
  if (ending === 'fade' || ending === 'long') {
    const len = ending === 'long' ? between(9, 16) : between(1.5, 9), floor = between(-55, -25);
    tail = Array.from({ length: steps }, (_, k) => { const left = (steps - k) * EDGE_STEP; return half(left > len ? jitter() : floor * (1 - left / len) + jitter() * (left / len)); });
    out = r2(end - len); last = r2(end - len * between(.3, .8));
  } else if (ending === 'cut') {
    tail = Array.from({ length: steps }, () => half(jitter()));
    if (rand() < .4) tail[steps - 1] = -4;
    out = r2(end - between(0, .2)); last = r2(end - between(0, .1));
  } else if (ending === 'ring') {
    const len = between(.3, 4), floor = between(-50, -20);
    tail = Array.from({ length: steps }, (_, k) => { const left = (steps - k) * EDGE_STEP; return half(left > len ? jitter() : floor * (1 - left / len)); });
    out = r2(end - len); last = r2(end - len * .8);
  } else {
    const q = between(10, 30);
    tail = Array.from({ length: steps }, (_, k) => half((steps - k) * EDGE_STEP > q ? jitter() : -9 + jitter() - ((steps - k) * EDGE_STEP < 2 ? 20 : 0)));
    out = r2(end - q); last = r2(end - 2);
  }
  let head, rise;
  if (intro === 'hit') { head = Array.from({ length: hsteps }, () => half(jitter())); rise = r2(between(0, .2)); }
  else if (intro === 'slow') { const len = between(1, 10); head = Array.from({ length: hsteps }, (_, k) => half(k * EDGE_STEP < len ? -30 + 30 * k * EDGE_STEP / len : jitter())); rise = r2(len); }
  else if (intro === 'quiet') { const len = between(2, 12), lvl = between(-25, -8); head = Array.from({ length: hsteps }, (_, k) => half(k * EDGE_STEP < len ? lvl + jitter() : jitter())); rise = r2(len); }
  else { const len = between(.5, 3); head = Array.from({ length: hsteps }, (_, k) => half(k * EDGE_STEP < len ? -60 + 55 * k * EDGE_STEP / len : jitter())); rise = r2(len); }
  const old = rand() < .18; // measured before the envelopes were
  const edges = old ? { in: inAt, rise, out, end, last } : { v: 2, in: inAt, rise, out, end, last, head, tail };
  if (old && rand() < .3) delete edges.last;
  const loud = rand() < .15 ? null : r2(between(-24, -6));
  const fk = rand();
  const bpm = r3(between(60, 190));
  const feel = fk < .12 ? null : fk < .2 ? { v: 2, bpm: null, beat: null, pulse: 0, punch: 0, bright: .1 }
    : { v: 2, bpm, beat: r3(inAt + between(0, 60 / bpm)), pulse: r3(fk < .45 ? between(0, .3) : between(.3, 1)), punch: .2, bright: .1 };
  const s = { id: `hand-${i}`, loud, duration, edges, feel };
  if (loud === null && rand() < .5) delete s.loud;
  if (!feel && rand() < .5) delete s.feel;
  return s;
}
for (let i = 0; i < 70; i++) songs.push(handmade(i));
// Edges exactly on the grid's edge cases: a pulse of exactly .3, a song whose ending is all quiet.
songs.push({ id: 'edge-pulse', loud: -14, duration: 200, edges: { v: 2, in: 0, rise: 0, out: 190, end: 199.5, last: 199, head: Array(32).fill(0), tail: Array.from({ length: 48 }, (_, k) => (k < 30 ? 0 : -2 * (k - 30))) }, feel: { v: 2, bpm: 120, beat: .25, pulse: .3 } });
songs.push({ id: 'edge-allquiet', loud: -30, duration: 100, edges: { v: 2, in: 2, rise: 4, out: 3, end: 98, last: 3, head: Array(32).fill(-20), tail: Array(48).fill(-40) }, feel: { v: 2, bpm: 100, beat: 2.1, pulse: .9 } });
songs.push({ id: 'edge-short', loud: -12, duration: 6, edges: { v: 2, in: .1, rise: .2, out: 5, end: 5.6, last: 5.5, head: Array(21).fill(0), tail: Array(21).fill(0) }, feel: null });
// Not measured: found songs, with or without a duration.
for (let i = 0; i < 10; i++) songs.push({ id: `found-${i}`, duration: i < 2 ? 0 : r3(between(90, 300)), ...(rand() < .5 ? { loud: r2(between(-20, -8)) } : {}) });

// Include both known peak headroom and the conservative unknown-peak path.
songs.forEach((s, i) => { if (i % 3 === 0) s.peakDb = -(i % 9) - .25; });
const cases = [];
const library = reference(songs);
const small = reference(songs.filter(s => s.loud != null && s.peakDb != null).slice(0, 19));
const targets = Object.values(library.targets);
const room = { head: 0, crest: library.crest };
const measured = songs.map((s, i) => i).filter((i) => songs[i].edges);
for (let c = 0; c < 360; c++) {
  const ai = c < 330 ? pick(measured) : Math.floor(rand() * songs.length);
  const bi = Math.floor(rand() * songs.length);
  const level = rand() < .75, target = pick(targets);
  const opt = { level, target };
  if (rand() < .2) opt.duration = pick([r3(between(60, 300)), 0, 180]);
  cases.push({ a: ai, b: bi, ...opt });
}
// Found songs on the A side: a plain blend from the duration (theirs, or the one given), or none at all.
for (const [ai, d] of [[songs.length - 1, undefined], [songs.length - 10, undefined], [songs.length - 10, 150], [songs.length - 9, 0], [songs.length - 3, 75.5]]) cases.push({ a: ai, b: 0, level: true, target: library.targets.normal, ...(d !== undefined ? { duration: d } : {}) });

/** The shortest decimal that reads back as the same float32. */
const f32 = (v) => { for (let p = 1; p < 10; p++) { const x = Number(v.toPrecision(p)); if (Math.fround(x) === v) return x; } return v; };
const curve = (arr, step) => ({ n: arr.length, step, v: Array.from(arr).filter((_, i) => i % step === 0 || i === arr.length - 1).map(f32) });

for (const [k, c] of cases.entries()) {
  const opt = { level: c.level, target: c.target, room };
  if ('duration' in c) opt.duration = c.duration;
  const p = planBlend(songs[c.a], songs[c.b], opt);
  if (!p) { c.plan = null; continue; }
  const step = k % 5 === 0 ? 1 : 11; // whole curves for every fifth case, every 11th point (and the last) for the rest
  c.plan = { ...p, out: p.out && curve(p.out, step), in: p.in && curve(p.in, step) };
  if (!p.out) { delete c.plan.out; delete c.plan.in; }
}
const kinds = {};
for (const c of cases) kinds[c.plan?.kind ?? 'none'] = (kinds[c.plan?.kind ?? 'none'] || 0) + 1;
const outFile = path.join(root, 'android/app/src/test/resources/blend-cases.json');
// Keep the level that feeds the planner and the player checked against chain.js too.
const gains = songs.map(s => targets.map(target => levelGain(s.loud, target, s.peakDb, room)));
const measuredLoud = songs.filter(s => s.loud != null);
const short = measuredLoud.filter(s => library.targets.normal - s.loud - levelGain(s.loud, library.targets.normal, s.peakDb, room) > 1);
console.error(`${songs.length * targets.length} gains, Normal ${library.targets.normal} dB, crest ${room.crest} dB, ${short.length} of ${measuredLoud.length} measured songs more than 1 dB short`);
const text = JSON.stringify({ songs, cases, library, small, gains });
fs.writeFileSync(outFile, text + '\n');
console.error(`${cases.length} cases (${Object.entries(kinds).map(([k, n]) => `${n} ${k}`).join(', ')}), ${songs.length} songs, ${(text.length / 1024).toFixed(0)} KB`);
