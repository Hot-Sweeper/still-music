// The desktop's radio on a made up library, for the phone to match
// (RadioParityTest): energy from feel (prepareFeel), radio walks at four
// hours with this device's taste and the session's skips (radio, with a
// seeded random), and shuffles spread by artist (spreadArtists). Seeded, so
// the reference is always the same; written to the phone's test resources.
//   node tools/radio-reference.mjs
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, '../..');
const { prepare, prepareFeel, radio, similar, spreadArtists } = await import(path.join(root, 'app/sound.js'));

let seed = 11;
const rand = () => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648; };
const gauss = () => Math.sqrt(-2 * Math.log(rand() + 1e-12)) * Math.cos(2 * Math.PI * rand());
const unit = (v) => { const n = Math.hypot(...v) || 1; return Float32Array.from(v, (x) => x / n); };
const around = (c, spread) => unit(Array.from(c, (x) => x + spread * gauss()));
/** sound.js rng (mulberry32): the same numbers in RadioParityTest. */
function mulberry(s) {
  return () => {
    s = (s + 0x6d2b79f5) | 0;
    let t = Math.imul(s ^ (s >>> 15), 1 | s);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}
const r3 = (x) => Math.round(x * 1000) / 1000;

const ARTISTS = ['Halden', 'Kaito', 'Mira Vale', 'DJ Fallthox', 'Sayfalse', 'ARXF', 'Nova & Rhee', 'Lumen', 'Kuro', 'Tessa feat. Ivo', 'Ravel X', 'Okon', '', 'Pale Moth', 'Zeno'];
const WORDS = ['night', 'drift', 'glass', 'pulse', 'ember', 'tide', 'neon', 'hollow', 'static', 'bloom', 'orbit', 'ash'];
const centers = Array.from({ length: 6 }, () => ({ clap: unit(Array.from({ length: 48 }, gauss)), eg: unit(Array.from({ length: 32 }, gauss)), name: unit(Array.from({ length: 16 }, gauss)) }));
const tracks = [];
for (let i = 0; i < 90; i++) {
  const g = i % 6, c = centers[g];
  const artist = ARTISTS[Math.floor(rand() * ARTISTS.length)];
  const title = `${WORDS[Math.floor(rand() * WORDS.length)]} ${WORDS[Math.floor(rand() * WORDS.length)]} ${i}`;
  const base = [90, 128, 140, 100, 160, 174][g];
  const feel = rand() < .12 ? null : {
    v: 2, bpm: r3(base * (rand() < .2 ? .5 : 1) * (1 + (rand() - .5) * .08)), beat: r3(rand() * .5),
    pulse: r3(rand()), punch: r3(rand()), bright: r3(rand()),
  };
  tracks.push({
    id: `s${String(i).padStart(3, '0')}`, artist, title,
    loud: rand() < .1 ? null : r3(-20 + 15 * rand()), feel,
    clap: around(c.clap, .35), eg: around(c.eg, .3), name: i % 4 ? around(c.name, .4) : undefined,
  });
}
// Other versions of a few songs ("x (Slowed)"), and other files of one recording.
for (const i of [3, 17, 40]) tracks.push({ ...tracks[i], id: tracks[i].id + 'v', title: tracks[i].title + ' (Slowed)', clap: around(tracks[i].clap, .05), eg: around(tracks[i].eg, .05) });
// Other versions that sound further apart: one song all the same (songName), for radio and similar songs.
for (const i of [12, 33]) tracks.push({ ...tracks[i], id: tracks[i].id + 's', title: tracks[i].title + ' - Sped Up', clap: around(tracks[i].clap, .25), eg: around(tracks[i].eg, .25) });
for (const i of [8, 25]) tracks.push({ ...tracks[i], id: tracks[i].id + 'c', artist: 'Someone Else', clap: around(tracks[i].clap, .003), eg: around(tracks[i].eg, .003) });

prepare(tracks);
prepareFeel(tracks);

const NOW = 1765800000000;
const stats = {};
tracks.forEach((t, i) => {
  if (i % 3 === 0) return;
  stats[t.id] = { plays: Math.floor(rand() * 12), skips: Math.floor(rand() * 5), last: rand() < .3 ? NOW - Math.floor(rand() * 6 * 864e5) : 0, liked: rand() < .15 };
});
const taste = (t) => stats[t.id] ?? null;
const byId = new Map(tracks.map((t) => [t.id, t]));
const avoid = ['s011', 's030'].map((id) => byId.get(id));
const ids = (ts) => ts.map((t) => t.id);
const arr = (v) => Array.from(v);

const walks = [];
for (const [s, hour, randomSeed] of [[0, 2, 1], [5, 8, 2], [13, 15, 3], [22, 21, 4], [47, 15, 5], [90, 11, 6]]) {
  const seedTrack = tracks[s];
  const skip = [tracks[(s + 7) % tracks.length].id];
  walks.push({ seed: seedTrack.id, hour, randomSeed, skip, avoid: avoid.map((t) => t.id),
    ids: ids(radio(seedTrack, tracks, 30, new Set(skip), { taste, avoid, hour, now: NOW, random: mulberry(randomSeed) })) });
}
// Without taste or skips (a phone that has not listened yet).
walks.push({ seed: tracks[9].id, hour: 12, randomSeed: 7, skip: [], avoid: [], plain: true,
  ids: ids(radio(tracks[9], tracks, 25, new Set(), { hour: 12, now: NOW, random: mulberry(7) })) });

// Similar songs: never the seed's other versions, nor two versions of one song.
const similars = [3, 12, 33, 17, 50].map((i) => ({ seed: tracks[i].id, ids: ids(similar(tracks[i], tracks, 8)) }));

const shuffles = [];
for (let k = 0; k < 4; k++) {
  const order = tracks.map((t) => t.id);
  const r = mulberry(100 + k);
  for (let i = order.length - 1; i > 0; i--) { const j = Math.floor(r() * (i + 1)); [order[i], order[j]] = [order[j], order[i]]; }
  const take = order.slice(0, 20 + 15 * k);
  shuffles.push({ in: take, out: spreadArtists(take.slice(), (id) => byId.get(id).artist) });
}

const ref = {
  now: NOW,
  tracks: tracks.map((t) => ({ id: t.id, artist: t.artist, title: t.title, loud: t.loud, feel: t.feel, clap: arr(t.clap), eg: arr(t.eg), name: t.name ? arr(t.name) : null, energy: t.energy ?? null })),
  stats, walks, similars, shuffles,
};
const out = path.join(root, 'android/app/src/test/resources/radio-parity.json');
fs.writeFileSync(out, JSON.stringify(ref));
console.log(`reference in ${path.relative(root, out)}: ${tracks.length} songs, ${walks.length} walks, ${similars.length} similars, ${shuffles.length} shuffles`);
