import test from 'node:test';
import assert from 'node:assert/strict';
import { smartShuffle, keepPairs, hitAfter, mergeMemory, hitKey, hitOf, goodHitKey, RECENT, settleMemory } from '../../app/shuffle.js';

const H = 3600e3, now = 1_800_000_000_000;
const seeded = (seed) => () => { seed = (seed * 16807) % 2147483647; return seed / 2147483647; };
const list = ['song-a', 'song-b', 'song-c', 'song-d', 'song-e', 'song-f'];

test('songs not yet heard this round come first, heard ones last, oldest of them first', () => {
  const played = { 'song-a': now - 2 * H, 'song-b': now - 30 * H, 'song-c': now - 40 * H };
  const { order, roundAt } = smartShuffle(list, { played, roundAt: now - 50 * H, now, random: seeded(7) });
  assert.equal(roundAt, now - 50 * H);
  assert.deepEqual(new Set(order.slice(0, 3)), new Set(['song-d', 'song-e', 'song-f']));
  assert.equal(order.at(-1), 'song-a', 'the one heard two hours ago waits longest');
  assert.equal(order.length, list.length);
});

test('a round ends when every song had its turn; songs from the last 12 hours still wait', () => {
  const played = Object.fromEntries(list.map((id, i) => [id, now - (20 + i) * H]));
  played['song-c'] = now - H;
  const { order, roundAt } = smartShuffle(list, { played, roundAt: now - 100 * H, now, random: seeded(3) });
  assert.equal(roundAt, now);
  assert.equal(order.at(-1), 'song-c');
  assert.equal(new Set(order).size, list.length);
});

test('a chosen song plays first and is not repeated', () => {
  const { order } = smartShuffle(list, { first: 'song-e', now, random: seeded(11) });
  assert.equal(order[0], 'song-e');
  assert.equal(order.filter((x) => x === 'song-e').length, 1);
  assert.equal(order.length, list.length);
});

test('a song in a list twice keeps both places', () => {
  const ids = [...list, 'song-a'];
  const { order } = smartShuffle(ids, { now, random: seeded(5) });
  assert.equal(order.filter((x) => x === 'song-a').length, 2);
  assert.equal(order.length, ids.length);
});

test('a goosebumps moment keeps its pair together, unless the second played lately', () => {
  const hits = [{ from: 'song-b', to: 'song-f' }];
  for (let seed = 1; seed < 30; seed++) {
    const { order } = smartShuffle(list, { hits, now, random: seeded(seed) });
    const i = order.indexOf('song-b'), j = order.indexOf('song-f');
    assert.ok(j === i + 1 || j < i, `seed ${seed}: ${order}`);
  }
  const lately = keepPairs(['song-b', 'song-a', 'song-f'], hits, (id) => id === 'song-f');
  assert.deepEqual(lately, ['song-b', 'song-a', 'song-f']);
});

test('autoplay picks a moment\'s second song only when it is here and rested', () => {
  const hits = [{ from: 'song-a', to: 'song-b' }];
  assert.equal(hitAfter('song-a', hits, { now }), 'song-b');
  assert.equal(hitAfter('song-a', hits, { now, played: { 'song-b': now - H } }), null);
  assert.equal(hitAfter('song-a', hits, { now, played: { 'song-b': now - RECENT - 1 } }), 'song-b');
  assert.equal(hitAfter('song-a', hits, { now, have: () => false }), null);
  assert.equal(hitAfter('song-c', hits, { now }), null);
});

test('memories from two devices join: latest time wins, latest word on a moment wins', () => {
  const into = { played: { 'song-a': 5 }, rounds: { 'playlist:x': 9 }, hits: { [hitKey('song-a', 'song-b')]: { on: true, at: 10 } } };
  const changed = mergeMemory(into, {
    played: { 'song-a': 3, 'song-b': 7 }, rounds: { 'playlist:x': 12 },
    hits: { [hitKey('song-a', 'song-b')]: { on: false, at: 11 }, [hitKey(null, 'song-c')]: { on: true, at: 4 }, 'bad key': { on: true, at: 5 } },
  });
  assert.ok(changed);
  assert.deepEqual(into.played, { 'song-a': 5, 'song-b': 7 });
  assert.equal(into.rounds['playlist:x'], 12);
  assert.equal(into.hits['song-a>song-b'].on, false);
  assert.equal(into.hits['>song-c'].on, true);
  assert.equal(into.hits['bad key'], undefined);
  assert.equal(mergeMemory(into, { played: { 'song-a': 1 } }), false);
  assert.deepEqual(hitOf('>song-c'), { from: null, to: 'song-c' });
  assert.ok(goodHitKey('song-a>song-b') && !goodHitKey('a>b>c'));
});

test('sent shuffle memory waits for a home that keeps it; a change made meanwhile stays', () => {
  const out = () => ({ played: { 'song-a': now, 'song-b': now }, rounds: { liked: now - H }, hits: { 'song-a>song-b': { on: true, at: now } } });
  const sent = out();
  // An older home: the POST went through, but its library has no memory.
  const older = out();
  assert.equal(settleMemory(older, sent, { tracks: [], playlists: [] }), false);
  assert.deepEqual(older, out());
  // A home that keeps memory: what went is settled, a newer play since then is not.
  const kept = out();
  kept.played['song-b'] = now + 1000;
  assert.equal(settleMemory(kept, sent, { played: {}, rounds: {}, hits: {} }), true);
  assert.deepEqual(kept, { played: { 'song-b': now + 1000 }, rounds: {}, hits: {} });
});
