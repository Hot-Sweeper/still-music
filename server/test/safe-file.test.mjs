// The files the home cannot do without (server/safe-file.cjs): one that cannot be read is never taken
// for an empty one, a damaged one gives its copy, and writes never meet. The second half does it to a
// real home with made up songs: likes, song ids and devices are all there afterwards.
// Run: node --test server/test/
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { createRequire } from 'node:module';
import { startHome, pairWith } from './home-fixture.mjs';
import { readSafe, writeSafe, allWritten } from '../safe-file.cjs';
import { createImports } from '../imports.mjs';
import { createPlugins } from '../plugins.mjs';

const { createKeepFiles } = createRequire(import.meta.url)('../../desktop/keep-files.js');

const busy = (code) => Object.assign(new Error(code), { code });
async function space(t) {
  const dir = await fs.mkdtemp(path.join(os.tmpdir(), 'safe-file-'));
  t.after(() => fs.rm(dir, { recursive: true, force: true }));
  return { dir, file: path.join(dir, 'library.json') };
}

test('only a missing file is an empty one: one held for a moment is read a little later', async (t) => {
  const { file } = await space(t);
  assert.equal(await readSafe(file), null);
  await writeSafe(file, '{"likes":8}');
  const real = fs.readFile;
  let held = 2;
  t.mock.method(fs, 'readFile', (...a) => (held-- > 0 ? Promise.reject(busy('EBUSY')) : real(...a)));
  assert.deepEqual(await readSafe(file), { likes: 8 });
});

test('a damaged file gives its copy, and without a good one says so and changes nothing', async (t) => {
  const { dir, file } = await space(t);
  await writeSafe(file, '{"n":1}');
  assert.deepEqual(await readSafe(file, { renew: true }), { n: 1 });
  assert.equal(await fs.readFile(`${file}.bak`, 'utf8'), '{"n":1}');
  await fs.writeFile(file, '{"n":2,"li');
  assert.deepEqual(await readSafe(file, { renew: true }), { n: 1 });
  assert.equal(await fs.readFile(`${file}.bak`, 'utf8'), '{"n":1}', 'the copy is not made from a damaged file');
  assert.equal(await fs.readFile(`${file}.damaged`, 'utf8'), '{"n":2,"li');
  await fs.writeFile(`${file}.bak`, '\0\0\0');
  await assert.rejects(readSafe(file), { code: 'DAMAGED' });
  assert.equal(await fs.readFile(file, 'utf8'), '{"n":2,"li');
  // Taken away: the copy counts, except where that means a fresh start.
  await fs.rm(file);
  await fs.writeFile(`${file}.bak`, '{"n":1}');
  assert.deepEqual(await readSafe(file), { n: 1 });
  assert.equal(await readSafe(file, { gone: 'new' }), null);
  assert.deepEqual((await fs.readdir(dir)).filter((f) => f.endsWith('.tmp')), []);
});

test('writes that meet come one after the other, and the newest words stay', async (t) => {
  const { dir, file } = await space(t);
  const words = (n) => JSON.stringify({ n, pad: 'x'.repeat(200000) });
  await Promise.all([1, 2, 3, 4, 5].map((n) => writeSafe(file, words(n), { copy: true })));
  await allWritten();
  assert.equal((await readSafe(file)).n, 5);
  assert.equal(JSON.parse(await fs.readFile(`${file}.bak`, 'utf8')).n, 5);
  assert.deepEqual((await fs.readdir(dir)).sort(), ['library.json', 'library.json.bak']);
});

test('a file somebody holds open is replaced once he lets go (Windows)', async (t) => {
  const { file } = await space(t);
  await writeSafe(file, '{"n":1}');
  const real = fs.rename;
  let held = 2;
  t.mock.method(fs, 'rename', (...a) => (held-- > 0 ? Promise.reject(busy('EPERM')) : real(...a)));
  await writeSafe(file, '{"n":2}');
  assert.deepEqual(await readSafe(file), { n: 2 });
});

test('imports, plugins and the songs kept on the computer come back from their copies too', async (t) => {
  const { dir } = await space(t);
  const job = { id: 'job-1', name: 'Peak', state: 'done', created: 1, items: [] };
  await writeSafe(path.join(dir, 'imports.json'), JSON.stringify({ jobs: [job] }), { copy: true });
  await fs.writeFile(path.join(dir, 'imports.json'), '{"jobs":[{');
  const imports = await createImports({ lib: { playlists: {}, tracks: {} }, data: dir, sources: new Set(), bump: () => 1, save() {} });
  assert.deepEqual(imports.list().map((j) => j.name), ['Peak']);
  await imports.flush();

  await fs.mkdir(path.join(dir, 'plugins'));
  const reg = path.join(dir, 'plugins', 'plugins.json');
  await writeSafe(reg, JSON.stringify({ order: ['a-source'], plugins: { 'a-source': { enabled: false } } }), { copy: true });
  await fs.writeFile(reg, '');
  const quiet = { log() {}, warn() {}, error() {} };
  const plugins = await createPlugins({ data: dir, log: quiet });
  await plugins.setOrder(['a-source']);
  await plugins.close();
  assert.deepEqual(Object.keys((await readSafe(reg)).plugins), ['a-source']);

  const conf = path.join(dir, 'keep-files.json'), song = path.join(dir, 'Band', 'Song.mp3');
  await fs.mkdir(path.dirname(song));
  await fs.writeFile(song, 'x');
  await createKeepFiles({ conf, music: dir }).own(dir, [{ id: 'song-1', path: song, size: 1 }]);
  await fs.writeFile(conf, '{"files":');
  assert.equal(await createKeepFiles({ conf, music: dir }).ours(song), true);
});

/* ------------------------------------------------------- a real home */

const songs = async (music) => { for (let i = 1; i <= 8; i++) await fs.writeFile(path.join(music, `Band - Song ${i}.mp3`), Buffer.alloc(1000 + i, i)); };
/** A home with 8 liked songs and a playlist, stopped again. */
async function lived(t) {
  const home = await startHome(t, songs);
  const me = await pairWith(home.base);
  await me.scan();
  const ids = (await me.library()).tracks.map((x) => x.id).sort();
  assert.equal(ids.length, 8);
  await me.ask('/api/changes', {
    likes: Object.fromEntries(ids.map((id) => [id, { on: true, at: Date.now() }])),
    playlists: [{ id: 'pl-kept-1', name: 'Kept', items: [], created: 1, updated: Date.now() }],
  });
  await home.stop();
  return { ...home, ids, headers: me.headers, lib: path.join(home.data, 'library.json') };
}
async function sameAsBefore(home, { ids, headers }) {
  const r = await fetch(`${home.base}/api/library`, { headers });
  assert.equal(r.status, 200, 'the device is still connected');
  const lib = await r.json();
  assert.deepEqual(lib.tracks.map((x) => x.id).sort(), ids);
  assert.equal(Object.values(lib.likes).filter((l) => l.on).length, 8);
  assert.deepEqual(lib.playlists.map((p) => p.name), ['Kept']);
}

test('a library that cannot be opened stops the home instead of emptying it', { skip: (process.platform === 'win32' || process.getuid() === 0) && 'needs file rights' }, async (t) => {
  const was = await lived(t);
  const words = await fs.readFile(was.lib, 'utf8');
  await fs.chmod(was.lib, 0o000);
  await assert.rejects(startHome(t, null, { again: was.dir }), /The home does not start: .*library\.json cannot be opened/);
  await fs.chmod(was.lib, 0o644);
  assert.equal(await fs.readFile(was.lib, 'utf8'), words);
  await sameAsBefore(await startHome(t, null, { again: was.dir }), was);
});

test('a cut off library comes back from its copy', async (t) => {
  const was = await lived(t);
  const again = await startHome(t, null, { again: was.dir }); // a start that reads it well makes the copy
  await again.stop();
  const words = await fs.readFile(was.lib, 'utf8');
  await fs.writeFile(was.lib, words.slice(0, words.length / 2));
  await fs.writeFile(path.join(was.data, 'session.json'), '{"tra');
  await sameAsBefore(await startHome(t, null, { again: was.dir }), was);
  assert.equal(await fs.readFile(`${was.lib}.damaged`, 'utf8'), words.slice(0, words.length / 2));
});

test('devices stay connected when devices.json is damaged, and one that disconnected stays out', async (t) => {
  const was = await lived(t);
  const second = await startHome(t, null, { again: was.dir });
  const phone = await pairWith(second.base, 'Phone');
  await fetch(`${second.base}/api/pair`, { method: 'DELETE', headers: phone.headers });
  await second.stop();
  await fs.writeFile(path.join(was.data, 'devices.json'), '');
  const third = await startHome(t, null, { again: was.dir });
  await sameAsBefore(third, was);
  assert.equal((await fetch(`${third.base}/api/library`, { headers: phone.headers })).status, 401);
  await third.stop();
  // Taken away by hand: nobody gets in any more, the copy does not count.
  await fs.rm(path.join(was.data, 'devices.json'));
  const fourth = await startHome(t, null, { again: was.dir });
  assert.equal((await fetch(`${fourth.base}/api/library`, { headers: was.headers })).status, 401);
});
