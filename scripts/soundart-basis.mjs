// Makes app/soundart-basis.js (and the same numbers as a file in the Android app's assets): the fixed numbers a
// sound-drawn cover is read with, so a song's picture depends on the song alone, never on the
// library around it (see "Same picture everywhere" in app/soundart.js).
//
//   node scripts/soundart-basis.mjs <library.json>
//
// library.json: { words: { clap: [packed], eg: [packed] }, tracks: [{ clap: packed, eg: packed }] },
// packed = home.js packVec (little endian float32 as base64). The words are the seven fixed cover prompts
// in soundart-basis.js order ("This is a <word> track." for CLAP, "<word> music" for Gemma); the tracks are the songs of a big library that have both sound vectors.
//
// The numbers are float32 little endian (base64 in the desktop's module), in this order:
//   mean CLAP (512), mean EmbeddingGemma (768),           what all songs share, taken off first
//   word CLAP (7 x 512), word EmbeddingGemma (7 x 768),   the mood words as vectors
//   word mean (7), word spread (7)                        each word's score over the library
// Made once. Changing it redraws every cover: bump the cover version on both sides with it.
import { readFileSync, writeFileSync } from 'node:fs';
import { WORDS as VIBES } from '../app/soundart-basis.js';

const src = JSON.parse(readFileSync(process.argv[2], 'utf8'));
const unpack = (s) => { const b = Buffer.from(s, 'base64'); return new Float32Array(b.buffer, b.byteOffset, b.length / 4); };
const words = { clap: src.words.clap.map(unpack), eg: src.words.eg.map(unpack) };
if (words.clap.length !== VIBES.length || words.eg.length !== VIBES.length) throw new Error('the words are not VIBES');
const songs = src.tracks.filter((t) => t.clap && t.eg).map((t) => ({ clap: unpack(t.clap), eg: unpack(t.eg) }))
  .filter((t) => t.clap.length === 512 && t.eg.length === 768);
if (songs.length < 200) throw new Error(`only ${songs.length} songs: the basis needs a big library`);

const mean = (vs, n) => { const m = new Float64Array(n); for (const v of vs) for (let i = 0; i < n; i++) m[i] += v[i] / vs.length; return m; };
const mc = mean(songs.map((s) => s.clap), 512), me = mean(songs.map((s) => s.eg), 768);
const dot = (a, b) => { let s = 0; for (let i = 0; i < a.length; i++) s += a[i] * b[i]; return s; };
// The word scores as sound.js prepareCore makes them (raw, before the per-library z-score).
const mu = [], sd = [];
VIBES.forEach((_, j) => {
  const col = songs.map((s) => 0.5 * dot(s.clap, words.clap[j]) + 0.5 * dot(s.eg, words.eg[j]));
  const m = col.reduce((a, b) => a + b, 0) / col.length;
  mu.push(m);
  sd.push(Math.sqrt(col.reduce((a, b) => a + (b - m) ** 2, 0) / col.length) || 1);
});
const out = new Float32Array(512 + 768 + VIBES.length * (512 + 768) + VIBES.length * 2);
let o = 0;
const put = (v) => { out.set(v, o); o += v.length; };
put(mc); put(me);
for (const v of words.clap) put(v);
for (const v of words.eg) put(v);
put(mu); put(sd);
if (o !== out.length) throw new Error('layout');
const bytes = Buffer.from(out.buffer);
writeFileSync(new URL('../android/app/src/main/assets/soundart-basis.bin', import.meta.url), bytes);
// The desktop loads it as a module (a page from file:// cannot fetch files).
writeFileSync(new URL('../app/soundart-basis.js', import.meta.url), '// Made by scripts/soundart-basis.mjs: the fixed numbers sound-drawn covers are read with (soundart.js).\n'
  + `export const WORDS = ${JSON.stringify(VIBES)};\nexport const BASIS = '${bytes.toString('base64')}';\n`);
console.log(`basis from ${songs.length} songs, ${bytes.length} bytes`);
