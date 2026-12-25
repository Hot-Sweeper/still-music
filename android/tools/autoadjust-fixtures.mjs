// Writes the fixtures AutoAdjustParityTest checks the phone's Auto against
// (AutoAdjust.kt, a port of app/autoadjust.js): test songs made from a
// recipe both sides can build exactly (16 bit samples of noise from a
// xorshift32, sines and noise bursts, at 22050 Hz), each with a checksum of
// its samples and what app/autoadjust.js finds in it.
//
//   node android/tools/autoadjust-fixtures.mjs
//
// Run it again when the rules in app/autoadjust.js change.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { autoAdjust } from '../../app/autoadjust.js';

const RATE = 22050;
const here = path.dirname(fileURLToPath(import.meta.url));
const out = path.join(here, '../app/src/test/resources/autoadjust-fixtures.json');

/** Each source is one signal added to the left with `l` and to the right with `r` (negative: out of phase). */
const CASES = [
  { name: 'centred', secs: 3, parts: [{ type: 'noise', seed: 1, l: 0.3, r: 0.3 }, { type: 'sine', f: 110, l: 0.2, r: 0.2 }] },
  { name: 'left louder', secs: 3, parts: [{ type: 'noise', seed: 2, l: 0.4, r: 0.2 }, { type: 'noise', seed: 3, l: 0.05, r: 0.05 }] },
  { name: 'right a little louder', secs: 3, parts: [{ type: 'noise', seed: 4, l: 0.25, r: 0.3 }, { type: 'noise', seed: 5, l: 0.08, r: 0 }, { type: 'noise', seed: 6, l: 0, r: 0.08 }] },
  { name: 'sixties stereo', secs: 4, parts: [{ type: 'burst', seed: 7, period: 0.5, on: 0.12, l: 0.6, r: 0 }, { type: 'sine', f: 220, l: 0, r: 0.3 }, { type: 'sine', f: 330, l: 0.02, r: 0.2 }] },
  { name: 'sixties, drums louder', secs: 4, parts: [{ type: 'burst', seed: 17, period: 0.4, on: 0.15, l: 0.7, r: 0.05 }, { type: 'sine', f: 196, l: 0.03, r: 0.12 }, { type: 'noise', seed: 18, l: 0.03, r: 0.03 }] },
  { name: 'partly apart', secs: 3, parts: [{ type: 'noise', seed: 19, l: 0.12, r: 0.12 }, { type: 'noise', seed: 20, l: 0.2, r: 0 }, { type: 'noise', seed: 21, l: 0, r: 0.2 }] },
  { name: 'one side only', secs: 3, parts: [{ type: 'noise', seed: 8, l: 0, r: 0.3 }, { type: 'sine', f: 440, l: 0, r: 0.2 }] },
  { name: 'out of phase', secs: 3, parts: [{ type: 'noise', seed: 9, l: 0.3, r: -0.3 }, { type: 'noise', seed: 10, l: 0.05, r: 0.05 }] },
  { name: 'wide but fine', secs: 3, parts: [{ type: 'noise', seed: 11, l: 0.2, r: 0.2 }, { type: 'noise', seed: 12, l: 0.15, r: 0 }, { type: 'noise', seed: 13, l: 0, r: 0.15 }] },
  { name: 'quiet then loud', secs: 4, parts: [{ type: 'burst', seed: 14, period: 2, on: 1, l: 0.5, r: 0.3 }, { type: 'noise', seed: 15, l: 0.002, r: 0.002 }] },
  { name: 'too short', secs: 0.5, parts: [{ type: 'noise', seed: 16, l: 0.3, r: 0.3 }] },
  { name: 'silence', secs: 2, parts: [] },
];

/** xorshift32, as an unsigned 32 bit state; each call gives a number in [-1, 1). */
function noise(seed) {
  let x = seed >>> 0 || 1;
  return () => { x ^= x << 13; x >>>= 0; x ^= x >>> 17; x ^= x << 5; x >>>= 0; return x / 2147483648 - 1; };
}

export function render(c) {
  const n = Math.round(c.secs * RATE), L = new Float64Array(n), R = new Float64Array(n);
  for (const p of c.parts) {
    const rnd = p.seed ? noise(p.seed) : null;
    for (let i = 0; i < n; i++) {
      let v;
      if (p.type === 'sine') v = Math.sin(2 * Math.PI * p.f * i / RATE);
      else if (p.type === 'noise') v = rnd();
      else { const r = rnd(); v = (i / RATE) % p.period < p.on ? r : 0; }
      L[i] += p.l * v; R[i] += p.r * v;
    }
  }
  const q = (x) => Math.max(-32768, Math.min(32767, Math.round(x * 32767)));
  const qL = Int16Array.from(L, q), qR = Int16Array.from(R, q);
  let sum = 0;
  for (let i = 0; i < n; i++) sum = (sum * 31 + qL[i] * 7 + qR[i]) % 2147483647;
  return { L: Float32Array.from(qL, (x) => x / 32768), R: Float32Array.from(qR, (x) => x / 32768), sum };
}

const fixtures = CASES.map((c) => {
  const { L, R, sum } = render(c);
  const r = autoAdjust(L, R, RATE);
  return { ...c, rate: RATE, sum, want: { pan: r.pan, width: r.width, feed: r.feed, ...r.found } };
});
fs.writeFileSync(out, JSON.stringify({ note: 'Made by android/tools/autoadjust-fixtures.mjs from app/autoadjust.js; do not edit.', cases: fixtures }, null, 1) + '\n');
for (const f of fixtures) console.log(f.name.padEnd(24), JSON.stringify(f.want));
