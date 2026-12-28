// The desktop's mood on a made up library, for the phone to match (MoodParityTest): which events make
// a session (session), the mood read from them (moodOf: its energy and line, and its word on every song:
// near, away, tier, score), and radio walks with that mood and a dice (radio, seeded random). The library
// is radio-reference.mjs's, made the same way; written to the phone's test resources.
//   node tools/mood-reference.mjs
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, '../..');
const { prepare, prepareFeel, radio } = await import(path.join(root, 'app/sound.js'));
const { moodOf, session, SESSION_GAP } = await import(path.join(root, 'app/mood.js'));
const { learned, arcOf } = await import(path.join(root, 'app/goosebumps.js'));

let seed = 23;
const rand = () => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648; };
const gauss = () => Math.sqrt(-2 * Math.log(rand() + 1e-12)) * Math.cos(2 * Math.PI * rand());
const unit = (v) => { const n = Math.hypot(...v) || 1; return Float32Array.from(v, (x) => x / n); };
const around = (c, spread) => unit(Array.from(c, (x) => x + spread * gauss()));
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
// Six sounds, each with its own loudness and hits: calm ones and loud ones, so the energy line means something.
const centers = Array.from({ length: 6 }, () => ({ clap: unit(Array.from({ length: 48 }, gauss)), eg: unit(Array.from({ length: 32 }, gauss)), name: unit(Array.from({ length: 16 }, gauss)) }));
const LOUD = [-19, -16, -9, -13, -7, -6], PUNCH = [.1, .25, .7, .4, .85, .9];
const tracks = [];
for (let i = 0; i < 96; i++) {
  const g = i % 6, c = centers[g];
  const artist = ARTISTS[Math.floor(rand() * ARTISTS.length)];
  const title = `${WORDS[Math.floor(rand() * WORDS.length)]} ${WORDS[Math.floor(rand() * WORDS.length)]} ${i}`;
  const base = [80, 96, 140, 110, 160, 174][g];
  const feel = rand() < .1 ? null : {
    v: 2, bpm: r3(base * (1 + (rand() - .5) * .08)), beat: r3(rand() * .5),
    pulse: r3(Math.min(1, Math.max(0, PUNCH[g] + (rand() - .5) * .3))), punch: r3(Math.min(1, Math.max(0, PUNCH[g] + (rand() - .5) * .3))), bright: r3(rand()),
  };
  tracks.push({
    id: `m${String(i).padStart(3, '0')}`, artist, title,
    loud: rand() < .08 ? null : r3(LOUD[g] + 3 * (rand() - .5)), feel,
    clap: i % 17 === 5 ? undefined : around(c.clap, .35), eg: i % 17 === 5 ? undefined : around(c.eg, .3), name: i % 4 ? around(c.name, .4) : undefined,
  });
}
for (const i of [2, 19]) tracks.push({ ...tracks[i], id: tracks[i].id + 'v', title: tracks[i].title + ' (Slowed)', clap: around(tracks[i].clap, .05), eg: around(tracks[i].eg, .05) });

prepare(tracks);
prepareFeel(tracks);

const NOW = 1766600000000;
const stats = {};
tracks.forEach((t, i) => {
  if (i % 4 === 0) return;
  stats[t.id] = { plays: Math.floor(rand() * 12), skips: Math.floor(rand() * 5), last: rand() < .3 ? NOW - Math.floor(rand() * 6 * 864e5) : 0, liked: rand() < .2, listed: i % 7 === 1 };
});
const taste = (t) => stats[t.id] ?? null;
const byId = new Map(tracks.map((t) => [t.id, t]));
const song = (id) => byId.get(id);
const affinity = new Map(tracks.filter((_, i) => i % 5 === 1).map((t, k) => [t.id, r3(((k * 37) % 11) / 11 - .3)]));
const ofGroup = (g, n, from = 0) => tracks.filter((t, i) => i < 96 && i % 6 === g && t.v).slice(from, from + n).map((t) => t.id);
const ev = (ids, how, at = NOW) => ids.map((id, k) => ({ id, how, at: at - (ids.length - k) * 200000 }));

// Event lists like a real one: a loud start heard, calm songs somebody queued, a skip, a liked loud song skipped, songs without sound or feel.
const loudStart = ev(ofGroup(4, 3), 'heard', NOW - 1500000);
const calm = ev(ofGroup(0, 3), 'picked', NOW - 700000);
const lists = {
  empty: [],
  heardOnly: ev(ofGroup(2, 4), 'heard'),
  drive: [...loudStart, ...calm],
  driveEnded: [...loudStart, ...calm, ...ev(ofGroup(1, 2), 'heard', NOW - 100000)],
  driveSkip: [...loudStart, ...calm, { id: ofGroup(4, 1, 3)[0], how: 'skipped', at: NOW - 30000 }],
  driveTwoSkips: [...loudStart, ...calm, { id: ofGroup(4, 1, 3)[0], how: 'skipped', at: NOW - 60000 }, { id: ofGroup(5, 1)[0], how: 'skipped', at: NOW - 20000 }],
  onlySkips: ev(ofGroup(5, 2), 'skipped'),
  calmSkipped: [...ev(ofGroup(4, 3), 'heard'), { id: ofGroup(0, 1)[0], how: 'skipped', at: NOW }],
  mixed: [...ev(ofGroup(3, 2), 'picked', NOW - 900000), ...ev(ofGroup(1, 2), 'heard', NOW - 500000), ...ev(ofGroup(2, 1), 'picked', NOW - 200000), { id: 'm005', how: 'heard', at: NOW - 100000 }, { id: 'missing', how: 'picked', at: NOW - 50000 }],
  long: Array.from({ length: 30 }, (_, k) => ({ id: tracks[(k * 7) % 96].id, how: k % 5 === 4 ? 'skipped' : k % 3 ? 'heard' : 'picked', at: NOW - (30 - k) * 100000 })),
  noFeel: tracks.filter((t) => t.v && !t.feel).slice(0, 3).map((t) => ({ id: t.id, how: 'picked', at: NOW })),
};

const sessions = [
  { events: lists.drive, now: NOW },
  { events: [...ev(ofGroup(2, 3), 'heard', NOW - 2 * SESSION_GAP - 3 * 200000), ...lists.drive], now: NOW },
  { events: lists.drive, now: NOW + SESSION_GAP + 1 },
  { events: [{ id: 'a', how: 'heard', at: 0 }, { id: 'b', how: 'heard', at: SESSION_GAP - 1 }, { id: 'c', how: 'heard', at: 2 * SESSION_GAP }], now: 2 * SESSION_GAP + 10 },
  { events: [], now: NOW },
].map((s) => ({ ...s, from: s.events.length - session(s.events, s.now).length }));

const moods = {};
for (const [name, events] of Object.entries(lists)) {
  const m = moodOf(events, song);
  if (!m) { moods[name] = null; continue; }
  const each = {};
  for (const t of tracks) if (t.v) each[t.id] = [m.near(t.v), m.away(t.v), m.tier(t), m.score(t)];
  moods[name] = { energy: m.energy, hi: m.hi, lo: m.lo, each };
}

const walks = [];
const cases = [
  ['drive', 5, .12, 1, 21], ['drive', 12, .12, 2, 21], ['driveEnded', 8, .12, 3, 15], ['driveSkip', 8, .12, 4, 21],
  ['driveTwoSkips', 8, .12, 5, 21], ['onlySkips', 10, .12, 6, 9], ['calmSkipped', 6, .12, 7, 2], ['mixed', 10, .03, 8, 15],
  ['long', 20, .12, 9, 15], ['noFeel', 6, .12, 10, 15], ['heardOnly', 15, 0, 11, 15], ['driveSkip', 30, .35, 12, 21],
];
for (const [name, n, dice, rs, hour] of cases) {
  const events = lists[name];
  const mood = moodOf(events, song);
  const seedEvent = events.filter((x) => x.how !== 'skipped' && song(x.id)?.v).at(-1) ?? events.filter((x) => song(x.id)?.v).at(-1);
  const seedTrack = song(seedEvent.id);
  const skip = [...new Set(events.map((x) => x.id))];
  const avoid = name === 'mixed' ? ['m011'] : [];
  const ids = radio(seedTrack, tracks, n, new Set(skip), {
    taste, affinity, avoid: avoid.map(song), hour, now: NOW, random: mulberry(rs), mood, dice, explore: name === 'long',
  }).map((t) => t.id);
  walks.push({ events: name, seed: seedTrack.id, n, dice, randomSeed: rs, hour, skip, avoid, explore: name === 'long', ids });
}

// Goosebumps (goosebumps.js): a loud song after calm ones, a calm one after a skip and loud ones, and what they say in every list.
const moments = [
  { path: ev(ofGroup(0, 4, 4), 'heard'), to: ofGroup(4, 1, 6)[0] },
  { path: [...ev(ofGroup(5, 2, 3), 'picked'), { id: ofGroup(2, 1, 5)[0], how: 'skipped', at: NOW }, ...ev(ofGroup(4, 1, 7), 'heard')], to: ofGroup(1, 1, 5)[0] },
  { path: [{ id: 'missing', how: 'heard', at: NOW }], to: ofGroup(1, 1, 5)[0] },
];
const goosebumps = {};
for (const [name, events] of Object.entries(lists)) {
  const g = learned(events, moments, song), a = arcOf(events, song);
  goosebumps[name] = { arc: a && { level: a.level, rise: a.rise, run: a.run }, learned: g && { fit: g.fit, gain: Object.fromEntries(tracks.filter((t) => t.v).map((t) => [t.id, g.gain(t)])) } };
}
// Song by song with what the last songs were, and the moments' worth.
for (const [name, rs, mix] of [['drive', 21, { n: 10, liked: 3, new: 1, gem: 0 }], ['heardOnly', 22, { n: 4, liked: 0, new: 2, gem: 1 }]]) {
  const events = lists[name], mood = moodOf(events, song), g = learned(events, moments, song), seedTrack = song(events.at(-1).id), skip = events.map((x) => x.id);
  walks.push({ events: name, seed: seedTrack.id, n: 6, dice: .12, randomSeed: rs, hour: 15, skip, avoid: [], explore: false, mix, goosebumps: true,
    ids: radio(seedTrack, tracks, 6, new Set(skip), { taste, affinity, hour: 15, now: NOW, random: mulberry(rs), mood, dice: .12, mix, gain: g && ((t) => .2 * g.gain(t)) }).map((t) => t.id) });
}

const arr = (v) => (v ? Array.from(v) : null);
const ref = {
  now: NOW, gap: SESSION_GAP,
  tracks: tracks.map((t) => ({ id: t.id, artist: t.artist, title: t.title, loud: t.loud, feel: t.feel, clap: arr(t.clap), eg: arr(t.eg), name: arr(t.name), energy: t.energy ?? null })),
  stats, affinity: Object.fromEntries(affinity), lists, sessions, moods, walks, moments, goosebumps,
};
const out = path.join(root, 'android/app/src/test/resources/mood-parity.json');
fs.writeFileSync(out, JSON.stringify(ref));
console.log(`reference in ${path.relative(root, out)}: ${tracks.length} songs, ${Object.keys(lists).length} event lists, ${sessions.length} sessions, ${walks.length} walks`);
