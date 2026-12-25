// This computer's module approvals (packs/approvals.json, still-ecosystem plans/PACK-FORMAT.md
// Safety): one file every Still app here shares, never synced, written with only what an app
// changed, under the folder's lock, atomically, and word when it changed. Temp folders only.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { createRequire } from 'node:module';

import { approvalRecord } from '../../app/vendor/still/still-packs.js';

const require = createRequire(import.meta.url);
const { createFolder } = require('../packs-folder.js');
const temp = () => path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'still-approvals-')), 'packs');
const rec = (fp, more = {}) => ({ fingerprint: fp, at: 1, slots: ['still-music.tabs'], hosts: [], ...more });
const A = 'a'.repeat(64), B = 'b'.repeat(64);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

test('two apps only write what they changed', async () => {
  const dir = temp();
  const music = createFolder({ dir, app: 'still-music' });
  const player = createFolder({ dir, app: 'still-player' });
  assert.deepEqual(await music.readApprovals(), { v: 1, packs: {} });
  await music.writeApprovals({ 'org.test.one': rec(A) });
  let after = await player.writeApprovals({ 'org.test.two': rec(B) });
  assert.deepEqual(Object.keys(after.packs).sort(), ['org.test.one', 'org.test.two']);
  after = await music.writeApprovals({ 'org.test.one': null });
  assert.deepEqual(Object.keys(after.packs), ['org.test.two']);
  assert.deepEqual(await player.readApprovals(), after);
});

test('keyed by pack id and exact fingerprint; anything else is refused', async () => {
  const dir = temp();
  const f = createFolder({ dir });
  await f.writeApprovals({ 'org.test.one': rec(A, { off: true, extra: 'x' }) });
  assert.deepEqual((await f.readApprovals()).packs['org.test.one'], { fingerprint: A, at: 1, slots: ['still-music.tabs'], hosts: [], off: true });
  for (const bad of [{ ['__proto__']: rec(A) }, { 'Org.Test': rec(A) }, { 'org.test.one': rec('abc') }, { 'org.test.one': 'yes' }, ['org.test.one'], null]) {
    await assert.rejects(f.writeApprovals(bad));
  }
  assert.deepEqual(Object.keys((await f.readApprovals()).packs), ['org.test.one']);
  assert.equal(approvalRecord('constructor', { fingerprint: 'x' }), null);
});

test('the check number of a yes to the pack\'s own code is kept; anything else there is dropped', async () => {
  const f = createFolder({ dir: temp() });
  await f.writeApprovals({ 'org.test.one': rec(A, { code: B }), 'org.test.two': rec(B, { code: 'not-hex' }) });
  const { packs } = await f.readApprovals();
  assert.equal(packs['org.test.one'].code, B);
  assert.equal('code' in packs['org.test.two'], false);
  assert.deepEqual(Object.keys(packs['org.test.one']), ['fingerprint', 'at', 'code', 'slots', 'hosts']);
});

test('written atomically, for this user only, under the folder lock', async () => {
  const dir = temp();
  const f = createFolder({ dir });
  await f.writeApprovals({ 'org.test.one': rec(A) });
  const probe = path.join(dir, '.probe');
  fs.writeFileSync(probe, ''); fs.chmodSync(probe, 0o600);
  const modes = (fs.statSync(probe).mode & 0o777) === 0o600;
  fs.rmSync(probe);
  if (modes) assert.equal(fs.statSync(path.join(dir, 'approvals.json')).mode & 0o777, 0o600);
  assert.deepEqual(fs.readdirSync(dir), ['approvals.json'], 'no temp file, no lock left');
  fs.writeFileSync(path.join(dir, '.lock'), '1');
  await assert.rejects(f.writeApprovals({ 'org.test.two': rec(B) }), /busy/);
  fs.rmSync(path.join(dir, '.lock'));
  assert.deepEqual(Object.keys((await f.readApprovals()).packs), ['org.test.one']);
});

test('word of approvals.json changing, apart from the lists', async () => {
  const dir = temp();
  const f = createFolder({ dir });
  let lists = 0, approvals = 0;
  const stop = f.watch(() => { lists++; }, () => { approvals++; });
  await sleep(150);
  await createFolder({ dir, app: 'still-player' }).writeApprovals({ 'org.test.one': rec(A) });
  for (let i = 0; i < 40 && !approvals; i++) await sleep(50);
  stop();
  assert.equal(approvals, 1);
  assert.equal(lists, 0);
});

test('a no in another window always wins: a yes made from an older record does not count (was)', async () => {
  const dir = temp();
  const music = createFolder({ dir, app: 'still-music' });
  const player = createFolder({ dir, app: 'still-player' });
  const id = 'org.test.one';
  const yes = rec(A);
  // Both windows read the yes. The player takes it back; then Music, still on the old file, changes the slots.
  await music.writeApprovals({ [id]: { ...yes, was: null } });
  const read = (await music.readApprovals()).packs[id];
  await player.writeApprovals({ [id]: null });
  let after = await music.writeApprovals({ [id]: { ...rec(A, { slots: ['still-music.player'] }), was: read } });
  assert.equal(after.packs[id], undefined, 'taken back stays taken back');
  // Again with a switch off in between: Music's late change keeps off.
  await music.writeApprovals({ [id]: { ...yes, was: null } });
  const read2 = (await music.readApprovals()).packs[id];
  await player.writeApprovals({ [id]: { ...read2, off: true, was: read2 } });
  after = await music.writeApprovals({ [id]: { ...rec(A, { at: 9 }), was: read2 } });
  assert.equal(after.packs[id].off, true, 'switched off stays off');
  assert.equal(after.packs[id].at, 1, 'the late change does not count');
  // A late switch off counts on the record that is there.
  await player.writeApprovals({ [id]: { ...rec(A, { at: 5 }), was: after.packs[id] } });
  after = await music.writeApprovals({ [id]: { ...rec(A, { off: true }), was: read2 } });
  assert.deepEqual(after.packs[id], { fingerprint: A, at: 5, slots: ['still-music.tabs'], hosts: [], off: true });
});

test('was that matches the file: the record is written, without was; no was (older kit): written as before', async () => {
  const dir = temp();
  const f = createFolder({ dir });
  const id = 'org.test.one';
  let after = await f.writeApprovals({ [id]: { ...rec(A), was: null } });
  assert.deepEqual(after.packs[id], rec(A));
  after = await f.writeApprovals({ [id]: { ...rec(A, { at: 2 }), was: { ...rec(A), extra: 'tidied away' } } });
  assert.equal(after.packs[id].at, 2);
  assert.equal('was' in after.packs[id], false);
  after = await f.writeApprovals({ [id]: rec(B) });
  assert.equal(after.packs[id].fingerprint, B);
  const file = JSON.parse(fs.readFileSync(path.join(dir, 'approvals.json'), 'utf8'));
  assert.equal('was' in file.packs[id], false);
});
