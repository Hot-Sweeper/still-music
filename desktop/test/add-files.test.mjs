// Add music (app/app.js addFiles): what a drop, Add music and a file opened with Still Music go through.
import test from 'node:test';
import assert from 'node:assert/strict';
import { matchKey } from '../../app/importers.js';
import { run } from './app-source.mjs';

/** The page around addFiles: a library in memory, files by path, and what was said. */
function page({ files = {}, every = [], full = () => false } = {}) {
  const kept = [], said = [], order = [];
  let n = 0;
  const env = {
    S: { every }, matchKey, kept, said, order,
    DESK: { readFile: async (p) => { if (!files[p]) throw new Error('EACCES'); return new Uint8Array(files[p]); }, fileUrl: (p) => `file://${p}` },
    File: globalThis.File,
    uid: () => `new${++n}`,
    readTags: async (f) => ({ title: f.name.replace(/\.\w+$/, ''), artist: 'Ann', cover: 'data:' }),
    peaksOf: async () => null, duration: async () => 100,
    putAll: async (_store, list) => { if (full(kept.length)) throw new Error('QuotaExceededError'); order.push(`put ${list.length}`); kept.push(...list); },
    load: async () => { order.push('load'); env.S.every = [...every, ...kept]; }, render: () => order.push('render'), analyze() {}, soonSync() {},
    toast: (m) => { said.push(m); return () => true; }, failed: (m) => said.push(`! ${m}`),
    $: () => ({ classList: { contains: () => false } }),
    T: { added: (k) => `added ${k}`, adding: (a, b) => `${a}/${b}`, skipped: (k) => `had ${k}`, unreadable: (f, k) => `cannot read ${f} +${k}`, addFull: 'full', notAudio: (f) => `not audio ${f}` },
    console: { warn() {} },
  };
  return Object.assign(env, run(['AUDIO', 'EXPORT', 'asFile', 'ADD_BATCH', 'addFiles'], env));
}
const songs = (n) => Array.from({ length: n }, (_, i) => ({ path: `/m/${i}.mp3`, name: `${i}.mp3`, size: i + 1 }));
const disk = (list) => Object.fromEntries(list.map((f) => [f.path, f.size]));

test('one file that cannot be read is named, and every other one is in the library', async () => {
  const list = songs(60), files = disk(list);
  delete files['/m/40.mp3'];
  delete files['/m/50.mp3'];
  const p = page({ files });
  const ids = await p.addFiles(list);
  assert.equal(p.kept.length, 58);
  assert.equal(ids.length, 58);
  assert.deepEqual(p.said, ['! added 58. cannot read 40.mp3 +1']);
  assert.deepEqual(p.order, ['put 25', 'put 25', 'put 8', 'load', 'render'], 'kept as they come, drawn once');
  const added = p.kept.map((t) => t.added);
  assert.deepEqual(added, added.toSorted((a, b) => a - b), 'in the files\' order');
  assert.equal(new Set(added).size, 58);
});

test('a full disk ends with a word, and what fitted stays', async () => {
  const list = songs(40);
  const p = page({ files: disk(list), full: (had) => had >= 25 });
  const ids = await p.addFiles(list);
  assert.equal(p.kept.length, 25);
  assert.deepEqual(ids, p.kept.map((t) => t.id));
  assert.deepEqual(p.said, ['! added 25. full']);
});

test('songs already there are not added twice, and their place in the list is kept', async () => {
  const list = songs(3);
  const p = page({ files: disk(list), every: [{ id: 'old', title: '1', artist: 'Ann', size: 2, path: '/m/1.mp3' }] });
  assert.deepEqual(await p.addFiles(list), ['new1', 'old', 'new2']);
  assert.deepEqual(p.said, ['added 2. had 1']);
});

test('the first song can start while the others still come', async () => {
  const list = songs(4); // the first cannot be read
  const p = page({ files: { ...disk(list), '/m/0.mp3': 0 } });
  const started = [];
  await p.addFiles(list, { first: (id) => { started.push(id); p.order.push('first'); assert.ok(p.S.every.some((t) => t.id === id), 'in the library'); } });
  assert.deepEqual(started, ['new1']);
  assert.deepEqual(p.order, ['put 1', 'load', 'first', 'put 2', 'load', 'render']);
});
