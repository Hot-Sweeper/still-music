import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import { createImports } from '../imports.mjs';
import { songKey } from '../links.mjs';

test('a resumed import cannot link a full song to a clip or deduplicate it against one', async t => {
  const song = { title: 'MONTAGEM POLYCHROME', artist: 'NTLXSQ?', seconds: 135.2 };
  const playlist = { items: [{ ...song, trackId: 'clip' }, { ...song, seconds: 11 }] };
  const job = { state: 'getting', playlistId: 'p', items: [
    { ...song, seconds: 11, key: songKey(song.title, song.artist), trackId: 'clip', state: 'have' },
  ] };
  t.mock.method(fs, 'readFile', async () => JSON.stringify({ jobs: [job] }));
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const lib = { playlists: { p: playlist }, tracks: { clip: { duration: 11 } } };
  await createImports({ lib, data: '.', sources: new Set(), bump: () => 1, save() {} });
  assert.deepEqual(playlist.items, [song, { ...song, seconds: 11, trackId: 'clip' }]);
});
