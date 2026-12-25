// Leaving a home: at once, with Undo instead of a question, and nothing that cannot be made again goes before the
// Undo has. And the home's card says how many songs could not be sent. In a window nobody sees (window.mjs).
import './words-setup.mjs';
import test from 'node:test';
import assert from 'node:assert/strict';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { startHome, pairWith } from '../../server/test/home-fixture.mjs';
import { electron, hold, place, sleep, start } from './window.mjs';
import { run } from './app-source.mjs';

const skip = !electron ? 'no Electron near' : spawnSync('ffmpeg', ['-version']).status !== 0 ? 'no ffmpeg here' : false;
const song = (file, title) => assert.equal(spawnSync('ffmpeg', ['-v', 'error', '-f', 'lavfi', '-i', 'sine=f=440:d=20', '-b:a', '64k', '-metadata', `title=${title}`, '-metadata', 'artist=Ann', file]).status, 0);

test('the home\'s card counts songs that could not be sent, only while they are still not there', () => {
  const S = { every: [{ id: 'a' }, { id: 'b' }, { id: 'c', home: true }] };
  const env = { S, HS: { unsent: new Set(['a', 'b', 'c']) }, isHere: () => true, home: { conf: { at: 0 } }, ago: () => '', store: { get: (_k, d) => d },
    SET: { homeState: (there, here) => `${there} songs at home, ${here} of them stored here`, homeUnsent: (n) => `${n} not sent.` } };
  const { homeNote } = run(['homeNote'], env);
  assert.equal(homeNote(), '1 songs at home, 3 of them stored here. 2 not sent.');
  S.every[0].home = S.every[1].home = true;
  assert.equal(homeNote(), '3 songs at home, 3 of them stored here');
});

test('disconnecting asks nothing: Undo brings the same home back, without it what belonged to it goes', { skip, timeout: 180000 }, async (t) => {
  const dir = await place(t);
  song(path.join(dir, 'Mine.mp3'), 'Mine');
  const home = await startHome(t, async (music) => song(path.join(music, 'Theirs.mp3'), 'Theirs'));
  await (await pairWith(home.base)).scan();
  const app = start(dir, { args: [path.join(dir, 'Mine.mp3')], homes: home.base });
  t.after(app.stop);
  await hold(app);
  const titles = (n) => app.until(`${n} songs`, (n) => { if (location.hash !== '#/songs') location.hash = '#/songs'; const t = [...document.querySelectorAll('.tr[data-id] .t')].map((x) => x.textContent); return t.length === n && t.sort(); }, n);
  await titles(2);
  const kept = (key) => app.run((key) => JSON.parse(localStorage.getItem(`still-music-${key}`)), key);
  await app.until('all of it is at home', () => !document.querySelector('.busy') && JSON.parse(localStorage.getItem('still-music-home')).at > 0);
  await sleep(1500);
  const { token } = await kept('home');
  const leave = async () => {
    await app.run(() => { location.hash = '#/settings/devices'; });
    await app.until('Disconnect', () => { const b = document.querySelector('[data-row="home-leave"], [data-key="home-leave"]') || [...document.querySelectorAll('.set-host button')].find((b) => b.querySelector('strong')?.textContent === 'Disconnect'); b?.click(); return !!b; });
    await app.until('it says so', () => /Disconnected from/.test(document.querySelector('#toast.on')?.textContent));
  };
  // What was learned, with the wider suggestions on: it belongs to the home as long as nobody takes it back.
  const chosen = { enabled: true, remote: true, explore: true };
  await app.run((chosen) => {
    localStorage.setItem('still-music-recommendations', JSON.stringify(chosen));
    localStorage.setItem('still-music-listening-profile-v1', JSON.stringify([{ id: 'a song heard before', at: Date.now() - 6e4, type: 'play', seconds: 100, duration: 120, artist: 'Ann', genre: '' }]));
    location.reload();
  }, chosen);
  await sleep(1000);
  await titles(2);
  const learned = () => app.run(() => (localStorage.getItem('still-music-listening-profile-v1') || '').includes('a song heard before'));
  assert.equal(await learned(), true);
  assert.deepEqual(app.errors.filter((e) => /diary/.test(e)), [], 'what earlier days taught is read back at the start');

  await leave();
  assert.equal(await learned(), false);
  assert.equal(await kept('home'), null);
  assert.ok(await kept('left'), 'what is left to do is kept, also over a closed window');
  await app.run(() => { document.activeElement?.blur(); document.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'z', ctrlKey: true, bubbles: true, cancelable: true })); });
  await app.until('home again', () => !!JSON.parse(localStorage.getItem('still-music-home')));
  assert.equal((await kept('home')).token, token, 'the same pairing');
  assert.equal(await kept('left'), null);
  assert.deepEqual(await titles(2), ['Mine', 'Theirs']);
  const { enabled, remote, explore } = await kept('recommendations');
  assert.deepEqual({ enabled, remote, explore }, chosen, 'the choices about learning too');
  assert.equal(await learned(), true, 'and what was learned');

  await leave();
  assert.deepEqual(await titles(1), ['Mine'], 'your own file stays');
  await app.until('the Undo has gone', () => !document.querySelector('#toast.on') && JSON.parse(localStorage.getItem('still-music-left')) === null);
  assert.equal(await kept('home'), null);
  assert.equal((await kept('recommendations')).enabled, false);
  assert.equal(await learned(), false);
});
