// A 48 kHz stereo WAV for the handover rig: left is seeded white noise (its place in the song is
// found by cross-correlation), right a 1 kHz pilot at 0.5 (its level is the gain).
import fs from 'node:fs';
const RATE = 48000, secs = +process.argv[3] || 40, n = RATE * secs;
const b = Buffer.alloc(44 + n * 4);
b.write('RIFF', 0); b.writeUInt32LE(36 + n * 4, 4); b.write('WAVE', 8); b.write('fmt ', 12);
b.writeUInt32LE(16, 16); b.writeUInt16LE(1, 20); b.writeUInt16LE(2, 22); b.writeUInt32LE(RATE, 24); b.writeUInt32LE(RATE * 4, 28);
b.writeUInt16LE(4, 32); b.writeUInt16LE(16, 34); b.write('data', 36); b.writeUInt32LE(n * 4, 40);
let seed = 12345;
// mulberry32: integer arithmetic only, so it never repeats within a song.
const rnd = () => { seed = (seed + 0x6D2B79F5) | 0; let t = Math.imul(seed ^ (seed >>> 15), 1 | seed); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296; };
for (let i = 0; i < n; i++) {
  b.writeInt16LE(Math.round((rnd() * 2 - 1) * 0.3 * 32767), 44 + i * 4);
  b.writeInt16LE(Math.round(0.5 * Math.sin(2 * Math.PI * 1000 * i / RATE) * 32767), 46 + i * 4);
}
// The phone shadow reads the left sample at each whole millisecond. Leave
// the other 47 samples for cross-correlation, and the pilot untouched.
if (process.argv.includes('--marks')) {
  if (secs > 65) throw new RangeError('16-bit millisecond markers');
  for (let ms = 0; ms < secs * 1000; ms++) b.writeUInt16LE(ms, 44 + ms * 48 * 4);
}
fs.writeFileSync(process.argv[2], b);
