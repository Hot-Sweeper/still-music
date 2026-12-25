// Taking a song out of a playlist: it says so, and Undo puts the same entry back at its old place.
import test from 'node:test';
import assert from 'node:assert/strict';
import './words-setup.mjs';
import { run, source } from './app-source.mjs';

const item = (n, trackId = 't' + n) => ({ title: 'Song ' + n, artist: 'Ann', ...(trackId ? { trackId } : {}) });
function page(items) {
  const env = {
    S: { playlists: [{ id: 'p', name: 'Drive', items }] }, T: { removedFrom: (n) => `Removed from ${n}` },
    saves: 0, toasts: [],
    // Saving reads the lists anew, as the page does: every object is another one afterwards.
    async savePlaylist(pl) { env.saves++; env.S.playlists = env.S.playlists.map((p) => structuredClone(p.id === pl.id ? pl : p)); },
    listToast: (pl, msg, undo) => env.toasts.push({ msg, undo }),
  };
  const { removeFromPlaylist } = run(['entryAt', 'removeFromPlaylist'], env);
  return { env, remove: removeFromPlaylist, names: () => env.S.playlists[0]?.items.map((x) => x.title.slice(5)).join('') };
}

test('it says so, and Undo puts it back where it was, with all it knew', async () => {
  const items = [item(1), { ...item(2), album: 'One', seconds: 90 }, item(3)];
  const p = page(items);
  await p.remove('p', items[1], 1);
  assert.equal(p.names(), '13');
  assert.equal(p.env.toasts[0].msg, 'Removed from Drive');
  await p.env.toasts[0].undo();
  assert.equal(p.names(), '123');
  assert.deepEqual(p.env.S.playlists[0].items[1], { ...item(2), album: 'One', seconds: 90 });
  assert.equal(p.env.saves, 2);
});

test('a sync while the menu was open: the song pressed goes, not the one now in its place', async () => {
  const items = [item(1), item(2), item(3)];
  const p = page(items);
  // Another device took the first one out; the list is a new one.
  p.env.S.playlists = [{ id: 'p', name: 'Drive', items: [item(2), item(3)] }];
  await p.remove('p', items[1], 1);
  assert.equal(p.names(), '3');
  // Gone already: nothing to do and nothing to say.
  await p.remove('p', items[1], 1);
  assert.equal(p.env.toasts.length, 1);
});

test('of two copies of a song the pressed one goes; a missing row counts by its name', async () => {
  const items = [item(1), item(2), item(1), item(4, null)], missing = items[3];
  const p = page(items);
  await p.remove('p', structuredClone(items[2]), 2);
  assert.equal(p.names(), '124');
  await p.remove('p', missing, 2);
  assert.equal(p.names(), '12');
});

test('Undo after the list got shorter, or was deleted', async () => {
  const items = [item(1), item(2), item(3)];
  const p = page(items);
  await p.remove('p', items[2], 2);
  p.env.S.playlists[0].items.length = 1;
  await p.env.toasts[0].undo();
  assert.equal(p.names(), '13');
  p.env.S.playlists = [];
  await p.env.toasts[0].undo();
  assert.equal(p.env.saves, 2);
});

test('both menus hand over the entry itself, and the words are there in both languages', () => {
  assert.match(source('trackMenu'), /removeFromPlaylist\(here, entry, idx\)/);
  assert.match(source('wantMenu'), /removeFromPlaylist\(here, it, idx\)/);
  assert.equal(STRINGS.en['t.removedFrom'], 'Removed from {n}');
  assert.equal(STRINGS.de['t.removedFrom'], 'Aus {n} entfernt');
});
