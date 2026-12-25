// What a music source may say about a song (server/sources.mjs mark): known fields, each as what it is.
import test from 'node:test';
import assert from 'node:assert/strict';
import { createSources } from '../sources.mjs';

const manifest = { name: 'Probe', idPrefix: 'pr', capabilities: ['search', 'album', 'artist', 'save', 'match'] };
const withAnswers = (answers) => createSources({ plugins: { active: () => [{ id: 'org.probe', manifest, running: true }], on() {}, call: async (_id, method) => answers[method] } });
const MARKUP = '1</span><img src=x onerror=alert(1)>';

test('a track number is a number, a flag a flag, and fields nobody knows stay behind', async () => {
  const song = { id: 'abc', title: 'One', artist: 'Ann', albumId: 'al1', artistIds: ['UC1', { bad: 1 }], n: MARKUP, duration: '61', explicit: MARKUP, cover: 'javascript:alert(1)', html: MARKUP, prefix: 'xx', source: 'other' };
  const { tracks } = await withAnswers({ album: { title: 'Album', tracks: [song, { id: '../../etc' }, null] } }).album({ id: 'al1' });
  assert.deepEqual(tracks, [{ title: 'One', artist: 'Ann', albumId: 'al1', duration: 61, artistIds: ['UC1'], id: 'abc', prefix: 'pr', source: 'org.probe' }]);
});

test('what the app and the source\'s own save() use goes through as it was', async () => {
  const song = { id: 'v1', title: 'Up', artist: 'Chan', channel: 'Chan', upload: 'Ann - Up (Official Video)', video: true, album: '', n: 7, duration: 200.5, cover: 'https://i.example/c.jpg', explicit: true, artistIds: ['UC1'] };
  const { songs } = await withAnswers({ search: [song] }).search('up');
  assert.deepEqual(songs, [{ ...song, prefix: 'pr', source: 'org.probe' }]);
  const { song: match } = await withAnswers({ match: { song, fit: .9 } }).match({ title: 'Up' });
  assert.equal(match.upload, song.upload);
});

test('an answer that is no list gives no songs', async () => {
  const s = withAnswers({ search: { length: 3 }, artist: { name: 'Ann', top: 'x' } });
  assert.deepEqual((await s.search('x')).songs, []);
  assert.deepEqual((await s.artist({ name: 'Ann' })).top, []);
});
