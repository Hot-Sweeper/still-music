// When the home writes its library (server/home.mjs, save): a like at once, played times and rounds
// within a minute and together, and whatever still waits before the home goes.
// Run: node --test server/test/
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import path from 'node:path';
import { startHome, pairWith } from './home-fixture.mjs';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

test('a played song does not write the library again, a like does, and nothing waiting is lost', { skip: process.platform === 'win32' && 'the home is stopped by a signal' }, async (t) => {
  const { base, data, stop } = await startHome(t, async (music, at) => {
    await fs.mkdir(at);
    await fs.writeFile(path.join(at, 'library.json'), JSON.stringify({ rev: 1, tracks: {}, playlists: {} }));
  });
  const file = path.join(data, 'library.json');
  const lib = async () => JSON.parse(await fs.readFile(file, 'utf8'));
  const me = await pairWith(base);
  await me.scan();
  const at = Date.now();
  const first = (await fs.stat(file)).ino;
  assert.equal((await me.ask('/api/changes', { played: { 'song-a': at }, rounds: { all: at } })).changed, 1);
  await sleep(900);
  assert.equal((await fs.stat(file)).ino, first, 'not written for a played song');
  assert.equal((await me.library()).played['song-a'], at, 'but every device hears of it');
  // A like is written at once, and takes along what waits. A played song after it does not hold it up.
  await me.ask('/api/changes', { likes: { 'song-a': { on: true, at } } });
  await me.ask('/api/changes', { played: { 'song-b': at } });
  for (let i = 0; i < 40 && !(await lib()).likes?.['song-a']; i++) await sleep(50);
  const now = await lib();
  assert.deepEqual([now.likes['song-a'].on, now.played['song-a'], now.played['song-b'], now.rounds.all], [true, at, at, at]);
  // A moment (goosebumps) is news too.
  await me.ask('/api/changes', { hits: { 'song-a>song-b': { on: true, at } } });
  for (let i = 0; i < 40 && !Object.keys((await lib()).hits || {}).length; i++) await sleep(50);
  assert.equal(Object.keys((await lib()).hits).length, 1);
  // The home goes with a played time still waiting.
  await me.ask('/api/changes', { played: { 'song-c': at } });
  await sleep(600);
  assert.equal((await lib()).played['song-c'], undefined);
  await stop();
  assert.equal((await lib()).played['song-c'], at);
  assert.deepEqual((await fs.readdir(data)).filter((f) => f.endsWith('.tmp')), []);
});
