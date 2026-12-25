// Tunes the family priors so a library spreads (the variety guard): node tools/art-calibrate.mjs real.json
// Plans songs (a real library plus jittered synthetic ones), nudges each family's prior down while
// its share is above the cap and up while it is rarely picked, and prints the FAMILY_PRIOR table for
// vibe.js. Only plans are made, nothing is drawn.
import fs from 'fs';
import { planOf } from '../app/soundart.js';
import { FAMILY_PRIOR } from '../app/art/vibe.js';
import { FAMILY } from '../app/art/registry.js';
import { ARCHETYPES } from './art-archetypes.mjs';

const real = process.argv[2] ? JSON.parse(fs.readFileSync(process.argv[2])).map((s) => s.f) : [];
const synth = [];
for (const [name, a] of Object.entries(ARCHETYPES)) for (let k = 0; k < 40; k++) synth.push({ seed: `cal:${name}:${k}`, words: a.words.map(([w, s], j) => [w, s * (0.7 + 0.6 * (((k * 31 + j * 17) % 100) / 100))]), energy: a.energy, feel: a.feel });
const songs = [...real, ...synth];
const names = Object.keys(FAMILY);
const cap = +(process.argv[3] || 0.06), floor = 0.012;
// The favourites (December 2026) aim higher: each at least 4.5 % and at most 9 %.
const LIKED = new Set(['origami', 'painting', 'blocks', 'risegrid', 'pixelscape', 'pixel', 'galaxy', 'milkyway']);
// mosh is one bold poster look: striking once, tiring when every tenth song wears it
const RARE = new Set(['mosh']);
const capOf = (f) => (LIKED.has(f) ? 0.09 : RARE.has(f) ? 0.035 : cap), floorOf = (f) => (LIKED.has(f) ? 0.045 : floor);
for (let it = 0; it < 60; it++) {
  const n = Object.fromEntries(names.map((f) => [f, 0]));
  // real songs and synthetic ones weigh the same
  for (const f of real) n[planOf(f).family] += 0.5 / Math.max(1, real.length);
  for (const f of synth) n[planOf(f).family] += (real.length ? 0.5 : 1) / synth.length;
  let worst = 0;
  for (const f of names) {
    const s = n[f];
    worst = Math.max(worst, s);
    if (s > capOf(f)) FAMILY_PRIOR[f] = (FAMILY_PRIOR[f] || 0) - 0.02 * Math.min(3, s / capOf(f));
    else if (s < floorOf(f)) FAMILY_PRIOR[f] = (FAMILY_PRIOR[f] || 0) + 0.015;
  }
  if (it % 5 === 0 || it === 59) console.error(`round ${it}: largest share ${(worst * 100).toFixed(1)} %`);
}
const r2 = (x) => Math.round(x * 100) / 100;
console.log('export const FAMILY_PRIOR = {');
for (const f of names) console.log(`  ${f}: ${r2(FAMILY_PRIOR[f] || 0)},`);
console.log('};');
