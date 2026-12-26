// A sound mix shows four of its songs' covers (app/app.js mixCover), each album once; drawn pictures fill up.
import test from 'node:test';
import assert from 'node:assert/strict';
import { run } from './app-source.mjs';

const song = (id, art, album = '') => ({ id, art, album, artist: 'Ann' });
const env = { small: (c) => c === 'q', PACK_COVER: { url: '' }, coverUrl: (t) => t.art, cover: (t) => `[${t.id}]`, groupCover: (ts) => `group of ${ts.length}` };
const { mixCover } = run(['mixCover'], env);

test('four songs with artwork: the same four pictures as a playlist', () => {
  assert.equal(mixCover({ tracks: [song('a', 'x'), song('b', 'x'), song('c', 'x'), song('d', 'x'), song('e')] }, 'md'), 'group of 5');
});
test('too few: songs without artwork fill up, one album counts once', () => {
  const tracks = [song('a', 'x', 'One'), song('b', 'x', 'One'), song('c'), song('d', 'x', 'Two'), song('e'), song('f')];
  assert.equal(mixCover({ tracks }, 'md'), '<span class="cover grid4 md">[a][d][c][e]</span>');
});
test('fewer than four to show, a small tile or a pack\'s own default cover: one picture', () => {
  assert.equal(mixCover({ tracks: [song('a', 'x'), song('b')] }, 'md'), 'group of 2');
  assert.equal(mixCover({ tracks: 'abcd'.split('').map((i) => song(i)) }, 'q'), 'group of 4');
  env.PACK_COVER.url = 'pack';
  assert.equal(mixCover({ tracks: 'abcd'.split('').map((i) => song(i)) }, 'md'), 'group of 4');
});
