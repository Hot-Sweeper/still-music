// Writes the fixture the phone and the computer are both tested against
// (android/app/src/test/resources/soundart-fixture.json): a few made-up songs, the neighbours
// app/soundart-near.js picks for each (whose covers lend their colours), and the song as the
// phone hands it to the drawing (ArtCovers.kt songInput). desktop/test/soundart-same.test.mjs and
// ArtCoversTest.kt check both sides still agree with it. Run it again only when the rule for
// picking neighbours changes on purpose (then change ArtCovers.kt neighbours the same way).
//   node scripts/soundart-fixture.mjs
import { writeFileSync } from 'node:fs';
import { packVec } from '../app/home.js';
import { inspireNeighbours } from '../app/soundart-near.js';

const OUT = new URL('../android/app/src/test/resources/soundart-fixture.json', import.meta.url);

function mulberry(a) {
  return () => {
    a = (a + 0x6d2b79f5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}
const r = mulberry(20261215);
const gauss = () => Math.sqrt(-2 * Math.log(r() + 1e-12)) * Math.cos(2 * Math.PI * r());
// A few sounds; each song is one of them plus its own bit, so some sound alike.
const centres = Array.from({ length: 4 }, () => Float32Array.from({ length: 512 }, () => gauss() * 0.04));
const vec = (n, base, spread) => Float32Array.from({ length: n }, (_, i) => (base ? base[i] : 0) + gauss() * spread);

const songs = [];
for (let i = 0; i < 18; i++) {
  const id = i === 5 ? 'peak-78a71c275ef0113e7ebb2c246f517719' : `song-${String.fromCharCode(97 + ((i * 7) % 26))}${i}`;
  const heard = i !== 3;
  const clap = heard ? vec(512, centres[i % 4], 0.02) : null;
  const s = {
    id,
    // Some arrive together (one import): then the id decides which came first.
    added: 1797300000000 + Math.floor(i / 3) * 60000,
    hasCover: i % 3 !== 1,
    clap: clap && packVec(clap),
    eg: heard && i % 2 === 0 ? packVec(vec(768, null, 0.03)) : null,
  };
  if (i % 4 !== 2) s.loud = -30 + r() * 20;
  if (i % 3 === 0) s.peaks = Array.from({ length: 40 }, () => Math.round(r() * 1000) / 1000);
  if (i % 5 === 0) s.bpm = 90 + Math.round(r() * 80);
  if (i % 2 === 1) s.feel = { bpm: 100 + i, pulse: 0.4, punch: 0.6, bright: 0.3, at: 3 };
  if (i === 7) s.feel = { bpm: 0, pulse: 0.1 }; // measured without a beat: no feel for the drawing
  songs.push(s);
}
// Two files of one recording: only one of them lends its colours.
songs.push({ ...songs[8], id: 'song-copy-of-8', added: songs[8].added + 1, hasCover: true });

const unpack = (s) => (s ? new Float32Array(new Uint8Array(Buffer.from(s, 'base64')).buffer) : null);
const live = songs.map((s) => ({ ...s, clap: unpack(s.clap), eg: unpack(s.eg) }));
const covered = live.filter((s) => s.hasCover);
const neighbours = Object.fromEntries(live.map((s) => [s.id, inspireNeighbours(s, covered, 3)]));

// The song as the phone hands it to the page (ArtCovers.kt songInput): only what it has.
const input = (s) => {
  const o = { id: s.id };
  if (s.clap) o.clap = s.clap;
  if (s.eg) o.eg = s.eg;
  if (s.loud != null) o.loud = s.loud;
  if (s.peaks) o.peaks = s.peaks;
  if (s.bpm > 0) o.bpm = s.bpm;
  if (s.feel?.bpm > 0) o.feel = s.feel;
  return o;
};
const inputs = Object.fromEntries(songs.map((s) => [s.id, input(s)]));

writeFileSync(OUT, JSON.stringify({ songs, neighbours, inputs }, null, 1) + '\n');
console.log(`soundart fixture: ${songs.length} songs, ${Object.values(neighbours).filter((n) => n.length).length} with neighbours -> ${OUT.pathname}`);
