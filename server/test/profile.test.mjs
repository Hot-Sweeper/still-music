import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import path from 'node:path';
import { startHome } from './home-fixture.mjs';
import { openProfile } from '../profile.mjs';
import { hear } from '../listen.mjs';
import { unpackVec } from '../../app/home.js';

test('paired devices replace their own contribution, never receive their own counts', async t => {
  let dir;
  const lib = { tracks: { a: { id: 'a', file: 'a.mp3', explicit: false } } };
  const { base } = await startHome(t, async (music, data) => {
    dir = data;
    await fs.mkdir(data);
    await fs.writeFile(path.join(music, 'a.mp3'), '');
    await fs.writeFile(path.join(data, 'library.json'), JSON.stringify(lib));
  });
  const pair = async () => (await (await fetch(base + '/api/pair', { method: 'POST' })).json()).token;
  const post = (key, body) => fetch(base + '/api/profile', {
    method: 'POST', headers: { authorization: 'Bearer ' + key }, body: JSON.stringify(body),
  });
  const a = await pair(), b = await pair();
  const row = ['a', 2, 1, 3, 0.6, true];
  const phone = { device: 'a', name: 'Phone', rows: [row], seq: 2, learn: true };
  const pc = { ...phone, device: 'b', name: 'Desk' };
  assert.equal((await post('constructor', phone)).status, 401);
  assert.equal((await post(a, { ...phone, rows: [row, row] })).status, 400);
  assert.equal((await post(a, { ...phone, rows: [['a', -1, 0, 0, 0, false]] })).status, 400);
  assert.deepEqual((await (await post(a, phone)).json()).others, []);
  await Promise.all([post(a, { ...phone, seq: 1, rows: [] }), post(b, pc)]);
  const result = await (await post(a, phone)).json();
  assert.deepEqual(result.others, [row]);
  assert.equal(result.devices.length, 2);
  assert.equal(result.listening, 'unavailable');
  assert.deepEqual((await (await post(b, pc)).json()).others, [row]);
  await post(a, { ...phone, seq: 3, rows: [], learn: false });
  await post(a, phone);
  const reopened = await openProfile(dir, lib, fs.writeFile);
  assert.deepEqual((await reopened(pc)).others, []);
  assert.deepEqual((await reopened({ ...phone, seq: 4, rows: [['unknown', ...row.slice(1)]] })).others, [row]);
});

test('missing audio and names use desktop worker messages and never redo a known vector', async () => {
  const calls = [];
  const result = await hear({ title: 'After', artist: 'Haze', clap: 'kept' }, '/music/a', async msg => {
    assert.equal(msg.src.path, '/music/a');
    return { eg: [1] };
  }, async msg => {
    calls.push(msg.type);
    return msg.type === 'gemma' ? [[2]] : [1];
  });
  assert.deepEqual(calls, ['gemmaAudio', 'gemma']);
  assert.deepEqual([...unpackVec(result.name)], [2]);
  assert.deepEqual([...unpackVec(result.eg)], [1]);
  assert.equal(result.clap, undefined);
});

test('one profile code per home, the same for every device and after a restart; artist looks are shared', async t => {
  const dir = await fs.mkdtemp(path.join(process.env.TMPDIR || '/tmp', 'still-profile-'));
  t.after(() => fs.rm(dir, { recursive: true, force: true }));
  const lib = { tracks: { a: { id: 'a' } } };
  const exchange = await openProfile(dir, lib, fs.writeFile);
  const phone = { device: 'phone-1', name: 'Phone', seq: 1, rows: [['a', 1, 0, 0, 0, true]], artists: [['khaos', 1.5, 0], ['moby', 0, 1700000000000]] };
  const desk = { device: 'desk-1', name: 'Desk', seq: 1, rows: [], artists: [['khaos', .5, 0]] };
  const p1 = await exchange(phone), d1 = await exchange(desk);
  assert.match(p1.profile, /^[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}$/);
  assert.equal(d1.profile, p1.profile);
  assert.equal(p1.changed, true);
  // Only the other devices' looks come back, summed; "less" keeps its latest time.
  assert.deepEqual(d1.artists, [['khaos', 1.5, 0], ['moby', 0, 1700000000000]]);
  assert.deepEqual((await exchange({ ...phone, seq: 2 })).artists, [['khaos', .5, 0]]);
  assert.equal((await exchange({ ...phone, seq: 3 })).changed, false);
  assert.equal((await exchange({ ...phone, seq: 4, artists: [] })).changed, true);
  const names = (await exchange({ ...desk, seq: 2 })).devices.map(d => [d.name, d.here, d.learns]);
  assert.deepEqual(names.sort(), [['Desk', true, true], ['Phone', false, true]]);
  assert.equal((await exchange({ ...desk, seq: 3, artists: [['x', 'bad', 0]] })), null);
  const again = await openProfile(dir, lib, fs.writeFile);
  assert.equal((await again({ ...desk, seq: 4 })).profile, p1.profile);
});

test('fading extras and looks with no new activity wake no other device; a real change does', async t => {
  const dir = await fs.mkdtemp(path.join(process.env.TMPDIR || '/tmp', 'still-profile-'));
  t.after(() => fs.rm(dir, { recursive: true, force: true }));
  const lib = { tracks: { a: { id: 'a' }, b: { id: 'b' } } };
  const exchange = await openProfile(dir, lib, fs.writeFile);
  const up = (device, seq, extra, look) => exchange({ device, name: device, seq, rows: [['a', 3, 0, 1, extra, true]], artists: [['khaos', look, 0]] });
  await up('phone-1', 1, .8, 1.2);
  await up('desk-1', 1, .5, .4);
  // Each wakes the other over and over in a loop unless drift is ignored: here many rounds, each a little faded.
  let events = 0;
  for (let i = 2; i < 40; i++) {
    if ((await up('phone-1', i, .8 - i * .001, 1.2 - i * .0009)).changed) events++;
    if ((await up('desk-1', i, .5 - i * .001, .4 - i * .0003)).changed) events++;
  }
  assert.equal(events, 0);
  assert.equal((await exchange({ device: 'phone-1', name: 'p', seq: 50, rows: [['a', 4, 0, 1, .76, true]], artists: [['khaos', 1.16, 0]] })).changed, true, 'a new play');
  assert.equal((await exchange({ device: 'phone-1', name: 'p', seq: 51, rows: [['a', 4, 0, 1, .76, true]], artists: [['khaos', 1.7, 0]] })).changed, true, 'a new look');
  assert.equal((await exchange({ device: 'phone-1', name: 'p', seq: 52, rows: [['a', 4, 0, 1, .76, true], ['b', 0, 1, 0, 0, true]], artists: [['khaos', 1.7, 0]] })).changed, true, 'a new song');
});
