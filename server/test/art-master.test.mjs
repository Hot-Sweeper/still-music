import test from 'node:test';
import assert from 'node:assert/strict';
import { isMaster, masterKey, savedCovers } from '../../app/art-master.js';
import { planOf, songFeatures } from '../../app/soundart.js';

const entry = (key, at = 1, v = 4) => ({ key, at, v, blob: new Blob([key]) });

test('a renamed song has the same seed and drawing plan', () => {
  const song = { id: 'song-a', loud: -12, bpm: 132, peaks: [.2,.1,.4,.2,.3] };
  const plan = title => JSON.stringify(planOf(songFeatures({ ...song, title })));
  assert.equal(plan('Old name'), plan('New name'));
  assert.equal(songFeatures(song).seed, song.id);
});

test('one master survives richer analysis, different display sizes and a newer renderer', () => {
  const pinned = { ...entry(masterKey('song-a')), homeAt: 123 };
  const newer = entry('song-a|vlpbi@960', 42, 9);
  const old = entry('song-a|s', 2);
  assert.deepEqual(savedCovers([old, newer, pinned], 9), [pinned]);
  assert.deepEqual(savedCovers([pinned, newer, old], 9), [pinned]);
  assert.ok(isMaster(pinned.key));
});

test('upgrade picks the sharpest saved image per song and leaves dynamic mixes separate', () => {
  const best = entry('song-b|vli@960', 3);
  const mix = entry('mix:Calm|v@640');
  const results = savedCovers([entry('song-b|vlpi@640', 8), entry('song-a|vli'), best, mix,
    entry('song-b|vl'), entry('mix:Quiet|v', 1, 2)], 4);
  assert.equal(results.length, 3);
  assert.ok(results.includes(mix));
  assert.equal(results.find(x => x.key === masterKey('song-b')).blob, best.blob);
  assert.ok(results.find(x => x.key === masterKey('song-a')));
});
