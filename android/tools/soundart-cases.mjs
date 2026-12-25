// Writes the desktop's choices for a set of inputs, for SoundArtTest to check the phone's port
// against: node tools/soundart-cases.mjs <dir>
//   cases.tsv  features in, style / palette family out (describe in app/soundart.js)
//   songs.tsv  songs in (made-up sound vectors, loudness, peaks), words and style / family out
//              (songFeatures: the same song gives the same picture on every device)
import { describe, songFeatures } from '../../app/soundart.js';
import { writeFileSync } from 'node:fs';

const dir = process.argv[2];
const words = ['dreamy', 'happy upbeat', 'house', 'aggressive', 'calm', 'jazz', 'boom bap hip hop', 'video game chiptune', 'drum and bass',
  'late night', 'melancholic', 'phonk', 'piano', 'techno', 'hyperpop', 'r&b', 'acoustic guitar', 'metal', 'k-pop', 'ambient pad'];
const short = (d) => d.split(' / ').slice(0, 2).join(' / ').replace(/ [+-]?\d+deg$/, '');
const lines = [];
for (let i = 0; i < 60; i++) {
  const w = i % 3 === 0 ? [] : [[words[i % words.length], 0.6 + (i % 7) * 0.25], [words[(i * 7 + 3) % words.length], 0.4 + (i % 5) * 0.2]];
  const seed = `case-${i}`;
  lines.push([seed, w.map(([k, v]) => `${k}=${v}`).join(','), short(describe({ seed, words: w }))].join('\t'));
}
writeFileSync(`${dir}/cases.tsv`, lines.join('\n') + '\n');

// Songs: vectors from a fixed generator, some with one vector or none, some without loudness or peaks.
function rng(a) { return () => { a = (a + 0x6d2b79f5) | 0; let t = Math.imul(a ^ (a >>> 15), 1 | a); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296; }; }
const pack = (v) => (v ? Buffer.from(v.buffer, v.byteOffset, v.byteLength).toString('base64') : '');
const songs = [];
for (let i = 0; i < 40; i++) {
  const r = rng(1000 + i);
  const vec = (n) => { const v = new Float32Array(n); for (let k = 0; k < n; k++) v[k] = (r() - 0.5) * 0.09 + (k % 7 === 0 ? 0.02 : 0); return v; };
  const clap = i % 10 === 9 ? null : vec(512), eg = i % 10 >= 8 ? null : vec(768);
  const loud = i % 4 === 3 ? null : -20 + r() * 16;
  const peaks = i % 3 === 0 ? Array.from({ length: 48 }, () => Math.round(r() * 1000) / 1000) : null;
  const song = { id: `song-${i}`, clap, eg, loud, peaks, bpm: i % 5 === 4 ? 90 + i : null };
  const f = songFeatures(song);
  songs.push([song.id, pack(clap), pack(eg), loud ?? '', peaks ? peaks.join(',') : '', song.bpm ?? '',
    f.words.map(([w, s]) => `${w}=${s.toFixed(9)}`).join(','), short(describe(f))].join('\t'));
}
writeFileSync(`${dir}/songs.tsv`, songs.join('\n') + '\n');
console.log(`${lines.length} cases, ${songs.length} songs`);
