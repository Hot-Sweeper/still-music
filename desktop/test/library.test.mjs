// The library in the page (app/app.js): a save that the database gives up on, and finding a list's songs.
import test from 'node:test';
import assert from 'node:assert/strict';
import { buildIndex, findMatch } from '../../app/importers.js';
import { run } from './app-source.mjs';

test('a save the database gives up on (a full disk) says so instead of never answering', async () => {
  const writes = [];
  const db = { transaction: () => { const tx = { error: null, objectStore: () => ({ put() {}, delete() {} }) }; writes.push(tx); return tx; } };
  const { putAll, remove } = run(['settle', 'putAll', 'remove'], { db });
  const full = putAll('tracks', [{ id: 'a' }]);
  writes[0].error = new Error('QuotaExceededError');
  writes[0].onabort();
  await assert.rejects(full, /Quota/);
  const gone = remove('tracks', 'a');
  writes[1].onabort();
  await assert.rejects(gone, /stopped the save/);
  const fine = putAll('tracks', []);
  writes[2].oncomplete();
  await fine;
});

test('a list\'s row asks for its name only when its own song is not there', () => {
  const song = (id, title, duration = 180) => ({ id, title, artist: 'Ann', duration });
  const tracks = [song('a', 'One'), song('b', 'Two'), song('c', 'Three', 11)];
  let asked = 0;
  const env = { S: { byId: new Map(tracks.map((t) => [t.id, t])), index: buildIndex(tracks) }, findMatch: (...x) => { asked++; return findMatch(...x); } };
  const { resolve } = run(['sameLength', 'whenSame', 'resolve'], env);
  const items = [
    { title: 'One', artist: 'Ann', trackId: 'a', seconds: 180 },
    { title: 'Two', artist: 'Ann' },
    { title: 'Two', artist: 'Ann', trackId: 'gone' },
    // Its own song is another cut (11 s for 3 minutes): the list's song is missing, as before.
    { title: 'Three', artist: 'Ann', trackId: 'c', seconds: 180 },
    { title: 'Four', artist: 'Ann' },
  ];
  assert.deepEqual(resolve({ items }).map((r) => r.track?.id ?? null), ['a', 'b', 'b', null, null]);
  assert.equal(asked, 4, 'not for the first row');
});
