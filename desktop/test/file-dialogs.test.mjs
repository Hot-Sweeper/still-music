// The system's file windows in the app's language (desktop/file-dialogs.js): the page sends the
// words with the call, main.js builds every open dialog from them, English when a page sends none.
import './words-setup.mjs';
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { createRequire } from 'node:module';
import { words } from '../../app/words.js';

const require = createRequire(import.meta.url);
const { musicDialog, exportsDialog, folderDialog, MUSIC } = require('../file-dialogs.js');
const read = (p) => fs.readFileSync(new URL(p, import.meta.url), 'utf8');

test('German words make German file windows: titles and filter names', () => {
  const F = words('pick', {}, 'de');
  const m = musicDialog({ title: F.music, files: F.musicFiles });
  assert.equal(m.title, 'Musik hinzufügen');
  assert.equal(m.filters[0].name, 'Musik');
  assert.deepEqual(m.filters[0].extensions, MUSIC);
  assert.deepEqual(m.properties, ['openFile', 'openDirectory', 'multiSelections']);
  const x = exportsDialog({ title: F.lists, files: F.listsFiles });
  assert.equal(x.title, 'Playlists importieren');
  assert.equal(x.filters[0].name, 'Export von Spotify oder Apple Music');
  const d = folderDialog({ title: F.mirror }, { current: '/music', fallback: 'Keep every song in this folder' });
  assert.equal(d.title, 'Jeden Song in diesem Ordner behalten');
  assert.equal(d.defaultPath, '/music');
});

test('English words, and English when an older page sends none', () => {
  const F = words('pick', {}, 'en');
  assert.equal(musicDialog({ title: F.music, files: F.musicFiles }).title, 'Add music');
  assert.equal(musicDialog().title, 'Add music');
  assert.equal(musicDialog().filters[0].name, 'Music');
  assert.equal(exportsDialog(undefined).filters[0].name, 'Spotify or Apple Music export');
  assert.equal(folderDialog(undefined, { fallback: 'Keep every song in this folder' }).title, 'Keep every song in this folder');
  assert.equal(folderDialog(undefined, {}).defaultPath, undefined);
});

test('the listening folder keeps taking its title as text', () => {
  assert.equal(folderDialog('Ordner für die Hördateien wählen').title, 'Ordner für die Hördateien wählen');
  assert.equal(folderDialog('').title, '');
});

test('words from the page are text on one line, never anything else', () => {
  assert.equal(musicDialog({ title: 'A\nB\tC  ' }).title, 'A B C');
  assert.equal(musicDialog({ title: 42, files: { x: 1 } }).title, 'Add music');
  assert.equal(musicDialog({ title: 42, files: { x: 1 } }).filters[0].name, 'Music');
  assert.equal(musicDialog({ title: 'x'.repeat(500) }).title.length, 160);
  assert.equal(musicDialog('Add').title, 'Add music');
});

test('every word is in English and German', () => {
  const en = JSON.parse(read('../../strings/en.json'));
  const de = JSON.parse(read('../../strings/de.json'));
  for (const k of ['pick.music', 'pick.musicFiles', 'pick.lists', 'pick.listsFiles', 'pick.mirror']) {
    assert.ok(en[k], `${k} in en.json`);
    assert.ok(de[k], `${k} in de.json`);
  }
});

test('main.js has no English of its own in a file window, and the page sends its words', () => {
  const main = read('../main.js');
  const calls = [...main.matchAll(/dialog\.show(?:Open|Save)Dialog\(fromEvent\(e\), ([^\n]*)\);/g)].map((m) => m[1]);
  assert.equal(calls.length, (main.match(/show(?:Open|Save)Dialog\(/g) || []).length, 'every file window is built in one line');
  assert.ok(calls.length >= 4);
  for (const c of calls) assert.match(c, /^(musicDialog|exportsDialog|folderDialog)\(/, c);
  const pre = read('../preload.js');
  assert.match(pre, /pickMusic: \(words\) => ipcRenderer\.invoke\('pick:music', words\)/);
  assert.match(pre, /pickExports: \(words\) => ipcRenderer\.invoke\('pick:exports', words\)/);
  assert.match(pre, /mirrorPick: \(current, words\) => ipcRenderer\.invoke\('mirror:pick', current, words\)/);
  const js = read('../../app/app.js');
  assert.match(js, /DESK\.pickMusic\(\{ title: FILES\.music, files: FILES\.musicFiles \}\)/);
  assert.match(js, /DESK\.pickExports\(\{ title: FILES\.lists, files: FILES\.listsFiles \}\)/);
  assert.match(js, /DESK\.mirrorPick\(was \|\| undefined, \{ title: FILES\.mirror \}\)/);
});
