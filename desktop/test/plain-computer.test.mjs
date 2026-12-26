// A computer as Windows is after a fresh install: no ffmpeg, folders dropped on the window, songs with very long
// paths, iTunes files, and a home that has some of its songs already. In a window nobody sees (window.mjs).
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { startHome, pairWith } from '../../server/test/home-fixture.mjs';
import { electron, hold, place, sleep, start } from './window.mjs';
import { createRequire } from 'node:module';
const { answer, part } = createRequire(import.meta.url)('../long-files.js');

const skip = !electron ? 'no Electron near' : spawnSync('ffmpeg', ['-version']).status !== 0 ? 'no ffmpeg here' : false;
const song = (file, title, tone = 440, more = []) => {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  assert.equal(spawnSync('ffmpeg', ['-v', 'error', '-f', 'lavfi', '-i', `sine=f=${tone}:d=12`, ...more, '-b:a', '64k', '-metadata', `title=${title}`, '-metadata', 'artist=Änn', '-metadata', 'album=Best of', file]).status, 0);
};

test('a part of a long named file: what the player asks for, and nothing but songs', async (t) => {
  assert.deepEqual(part('bytes=0-', 10), [0, 9]);
  assert.deepEqual(part('bytes=4-5', 10), [4, 5]);
  assert.deepEqual(part('bytes=-3', 10), [7, 9]);
  assert.equal(part('bytes=10-', 10), false);
  assert.equal(part(null, 10), null);
  const dir = await place(t), file = path.join(dir, 'a #1 %20.mp3');
  fs.writeFileSync(file, '0123456789');
  const ask = (p, range) => answer(new Request(`https://song/${encodeURIComponent(p)}`, range ? { headers: { range } } : {}), (x) => x.endsWith('.mp3'));
  const r = await ask(file, 'bytes=2-4');
  assert.equal(r.status, 206);
  assert.equal(r.headers.get('content-range'), 'bytes 2-4/10');
  assert.equal(await r.text(), '234');
  assert.equal(await (await ask(file)).text(), '0123456789');
  assert.equal((await ask('/etc/passwd')).status, 403);
  assert.equal((await ask(`${file}x.mp3`)).status, 404);
});

test('without ffmpeg songs are measured, folders can be dropped, long paths play, and a home that has the same files gets no doubles', { skip, timeout: 180000 }, async (t) => {
  const dir = await place(t), files = path.join(dir, 'Ümlaut Ördner');
  const both = path.join(files, 'Both.mp3'), deep = path.join(files, ...Array(5).fill('a very long folder name to get over the limit of Windows'), 'Deep.mp3');
  assert.ok(deep.length > 260);
  song(both, 'Both');
  song(deep, 'Deep', 550);
  const picture = path.join(dir, 'c.png');
  assert.equal(spawnSync('ffmpeg', ['-v', 'error', '-f', 'lavfi', '-i', 'color=red:s=64x64', '-frames:v', '1', picture]).status, 0);
  song(path.join(files, 'Itunes.m4a'), 'Aus iTunes', 660, ['-i', picture, '-map', '0:a', '-map', '1:v', '-c:v', 'copy', '-disposition:v', 'attached_pic', '-c:a', 'aac']);
  const home = await startHome(t, async (music) => { fs.copyFileSync(both, path.join(music, 'Both, from there.mp3')); });
  const phone = await pairWith(home.base);
  await phone.scan();
  const [there] = (await phone.library()).tracks;

  // Nothing but this folder is searched for programs.
  const env = { PATH: path.join(dir, 'tmp') };
  let app = start(dir, { env });
  t.after(() => app.stop());
  await hold(app);
  const shown = () => app.run(() => new Promise((ok) => {
    const open = indexedDB.open('still-music');
    open.onsuccess = () => { const all = open.result.transaction('tracks').objectStore('tracks').getAll(); all.onsuccess = () => { open.result.close(); ok(all.result.map(({ id, title, artist, album, path, loud, loudFailed, home, remote, cover }) => ({ id, title, artist, album, path, loud, loudFailed, home, remote, cover: !!cover }))); }; };
  }));
  assert.equal(await app.run(() => 'measureSong' in stillDesktop), false);
  await app.run(() => { location.hash = '#/songs'; });
  await app.until('the page', () => /All songs/.test(document.querySelector('#view h1')?.textContent) && document.readyState === 'complete');
  await sleep(1500);
  for (const type of ['dragEnter', 'dragOver', 'drop']) await app.send('Input.dispatchDragEvent', { type, x: 600, y: 400, data: { items: [], files: [files], dragOperationsMask: 1 } });
  await app.until('the songs in the folder', () => document.querySelectorAll('.tr[data-id]').length >= 3);

  const row = (title) => app.run((title) => [...document.querySelectorAll('.tr[data-id]')].find((r) => r.querySelector('.t')?.textContent === title)?.dataset.id, title);
  await app.until('all of it is measured', () => new Promise((ok) => {
    const open = indexedDB.open('still-music');
    open.onsuccess = () => { const all = open.result.transaction('tracks').objectStore('tracks').getAll(); all.onsuccess = () => { open.result.close(); ok(all.result.length === 3 && all.result.every((x) => x.loud != null)); }; };
  }));
  const before = await row('Both');
  await app.run((id) => { localStorage.setItem('still-music-likes', JSON.stringify([id])); }, before);
  await app.stop();

  app = start(dir, { env, homes: home.base });
  await hold(app);
  await app.run(() => { location.hash = '#/songs'; });
  await app.until('all of it is at home', () => new Promise((ok) => {
    const open = indexedDB.open('still-music');
    open.onsuccess = () => { const all = open.result.transaction('tracks').objectStore('tracks').getAll(); all.onsuccess = () => { open.result.close(); const own = all.result.filter((x) => x.path); ok(own.length === 3 && own.every((x) => x.loud != null && x.home)); }; };
  }));
  const songs = await shown();
  assert.deepEqual(songs.map((s) => s.title).sort(), ['Aus iTunes', 'Both', 'Deep']);
  assert.equal(songs.find((s) => s.title === 'Both').id, there.id, 'the song the home had is one song');
  assert.notEqual(before, there.id);
  assert.deepEqual(await app.run(() => JSON.parse(localStorage.getItem('still-music-likes'))), [there.id], 'its heart went along');
  assert.equal(songs.some((s) => s.loudFailed || s.remote), false);
  const apple = songs.find((s) => s.title === 'Aus iTunes');
  assert.deepEqual([apple.artist, apple.album, apple.cover], ['Änn', 'Best of', true]);
  await sleep(500);
  assert.deepEqual((await phone.library()).tracks.map((x) => x.title).sort(), ['Aus iTunes', 'Both', 'Deep']);

  const id = await row('Deep');
  await app.run((id) => document.querySelector(`.tr[data-id="${id}"]`).click(), id);
  await app.until('the song with the long path plays', () => /^Deep/.test(document.title));
  await app.until('and moves on', () => /0:0[2-9]/.test(document.querySelector('#player').innerText));
  assert.deepEqual(app.errors.filter((e) => /still-file|ffmpeg|measuring/.test(e)), []);
});
