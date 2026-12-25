// One picture per song on every device: the phone draws with these very files (android
// SoundArtWeb.kt runs app/soundart.js in a hidden page), so what must agree is what goes in.
// These check, against the shared fixture the phone's tests read too
// (android/app/src/test/resources/soundart-fixture.json, scripts/soundart-fixture.mjs):
// the neighbours whose covers lend a song its colours, and that the song as the phone hands it
// over (packed vectors, only the fields it has) plans the same cover as the song on the computer.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { unpackVec } from '../../app/home.js';
import { inspireNeighbours } from '../../app/soundart-near.js';
import { planOf, songFeatures } from '../../app/soundart.js';

const F = JSON.parse(readFileSync(new URL('../../android/app/src/test/resources/soundart-fixture.json', import.meta.url), 'utf8'));
const live = (s) => ({ ...s, clap: s.clap ? unpackVec(s.clap) : null, eg: s.eg ? unpackVec(s.eg) : null });
const songs = F.songs.map(live);
const covered = () => songs.filter((s) => s.hasCover);

// app.js songArt and feelArt: what the computer's worker gets for a song.
const feelArt = (f) => (f?.bpm ? { bpm: f.bpm, pulse: f.pulse, punch: f.punch, bright: f.bright } : null);
const songArt = (t) => ({ id: t.id, clap: t.clap || null, eg: t.eg || null, loud: t.loud ?? null, peaks: t.peaks || null, bpm: t.bpm ?? null, feel: feelArt(t.feel) });
// host.js (the phone's page): the vectors arrive packed as home sends them.
const unpack = (s) => (s ? new Float32Array(Uint8Array.from(atob(s), (c) => c.charCodeAt(0)).buffer) : null);
const fromPhone = (o) => ({ ...o, clap: unpack(o.clap), eg: unpack(o.eg) });
// A plan as plain data (typed arrays as lists), to compare whole.
const plain = (p) => JSON.parse(JSON.stringify(p, (k, v) => (ArrayBuffer.isView(v) ? Array.from(v) : typeof v === 'function' ? undefined : v)));

test('the neighbours are the fixture\'s (the phone picks the same: ArtCoversTest)', () => {
  for (const s of songs) assert.deepEqual(inspireNeighbours(s, covered(), 3), F.neighbours[s.id], s.id);
});

test('songs added later never change an older song\'s neighbours', () => {
  const later = songs.map((s, i) => ({ ...s, id: `later-${i}`, added: s.added + 1e9, clap: s.clap }));
  for (const s of songs) assert.deepEqual(inspireNeighbours(s, [...covered(), ...later], 3), F.neighbours[s.id], s.id);
});

test('neither a copy of the song itself nor two copies of one recording lend colours twice', () => {
  for (const [id, near] of Object.entries(F.neighbours)) {
    assert.ok(!near.some((n) => n.id === id), id);
    assert.ok(!(near.some((n) => n.id === 'song-e8') && near.some((n) => n.id === 'song-copy-of-8')), id);
  }
});

test('the song as the phone hands it over plans the very cover the computer plans', () => {
  const colours = [[200, 120, 40, 0.5], [60, 30, 90, 0.3], [240, 230, 200, 0.2]];
  for (const s of songs) {
    const phone = F.inputs[s.id];
    for (const inspire of [null, colours]) {
      const desk = songFeatures({ ...songArt(s), inspire });
      const mine = songFeatures({ ...fromPhone(phone), inspire });
      assert.deepEqual(plain(planOf(mine)), plain(planOf(desk)), `${s.id} ${inspire ? 'with' : 'without'} colours`);
    }
  }
});

test('the phone\'s fixture inputs carry only what the computer draws from', () => {
  for (const s of F.songs) {
    const o = F.inputs[s.id];
    for (const k of Object.keys(o)) assert.ok(['id', 'clap', 'eg', 'loud', 'peaks', 'bpm', 'feel'].includes(k), k);
  }
});
