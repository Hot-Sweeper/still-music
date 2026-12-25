// The Android build's note: What's new is optional, three lines at most, and old notes still work.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { releaseNotes } from '../release.mjs';

test('notes from a list, three lines at most, bullets and blanks dropped', () => {
  assert.deepEqual(releaseNotes({ notes: ['- Crossfades follow the beat', '', '* One Updates group', 'Faster search', 'A fourth'] }),
    ['Crossfades follow the beat', 'One Updates group', 'Faster search']);
});

test('notes as one text with line breaks', () => {
  assert.deepEqual(releaseNotes({ notes: 'One\n\nTwo\n' }), ['One', 'Two']);
});

test('old notes without notes, and nonsense, give none', () => {
  assert.deepEqual(releaseNotes({ versionCode: 13, versionName: '0.7.0', sha256: 'ab', size: 5 }), []);
  assert.deepEqual(releaseNotes(null), []);
  assert.deepEqual(releaseNotes({ notes: 42 }), []);
  assert.deepEqual(releaseNotes({ notes: [1, null, 'Real'] }), ['Real']);
});

test('a long line is shortened', () => {
  const [line] = releaseNotes({ notes: ['x'.repeat(300)] });
  assert.equal(line.length, 120);
  assert.ok(line.endsWith('…'));
});

test('the home serves the build, its note, What\'s new and its pictures, nothing else', async () => {
  const { releaseFile } = await import('../release.mjs');
  assert.deepEqual(releaseFile('/app/still-music.apk'), { rel: 'still-music.apk', type: 'application/vnd.android.package-archive', download: true });
  assert.equal(releaseFile('/app/still-music.json').type, 'application/json');
  assert.deepEqual(releaseFile('/app/whatsnew.json'), { rel: 'whatsnew.json', type: 'application/json', download: false });
  assert.deepEqual(releaseFile('/app/whatsnew/player.jpg'), { rel: 'whatsnew/player.jpg', type: 'image/jpeg', download: false });
  assert.equal(releaseFile('/app/whatsnew/clip.webm').type, 'video/webm');
  for (const bad of ['/app/whatsnew/../home.config.json', '/app/whatsnew/x.exe', '/app/whatsnew/a/b.jpg', '/app/other.json', '/app/whatsnew/', '/app/whatsnew/..jpg', '/app/whatsnew/%2e%2e.jpg'])
    assert.equal(releaseFile(bad), null, bad);
});
