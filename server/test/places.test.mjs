// Which device keeps which song (server/places.mjs, docs/song-places.md): reports ride along
// with /api/changes, the home keeps them per device and forgets them on Disconnect.
import test from 'node:test';
import assert from 'node:assert/strict';
import fsp from 'node:fs/promises';
import path from 'node:path';
import { startHome } from './home-fixture.mjs';
import { takeKeeps, placesOf, seenNow } from '../places.mjs';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
function wav(n = 8000) {
  const b = Buffer.alloc(44 + n * 2);
  b.write('RIFF', 0); b.writeUInt32LE(36 + n * 2, 4); b.write('WAVE', 8); b.write('fmt ', 12);
  b.writeUInt32LE(16, 16); b.writeUInt16LE(1, 20); b.writeUInt16LE(1, 22); b.writeUInt32LE(8000, 24);
  b.writeUInt32LE(16000, 28); b.writeUInt16LE(2, 32); b.writeUInt16LE(16, 34); b.write('data', 36); b.writeUInt32LE(n * 2, 40);
  return b;
}

test('a whole list, then only what came and went', () => {
  const dev = { device: 'Laptop' };
  assert.deepEqual(takeKeeps(dev, { all: ['song-aaaa', 'song-bbbb', 'song-aaaa', 'x'], kind: 'computer' }, 5).answer, { n: 2 });
  assert.deepEqual(dev.keeps, ['song-aaaa', 'song-bbbb']);
  assert.equal(dev.kind, 'computer');
  assert.equal(dev.keepsAt, 5);
  assert.deepEqual(takeKeeps(dev, { n: 2, add: ['song-cccc'], drop: ['song-aaaa'] }).answer, { n: 2 });
  assert.deepEqual(dev.keeps.sort(), ['song-bbbb', 'song-cccc']);
});

test('a change set the home cannot apply asks for the whole list', () => {
  const fresh = { device: 'Phone' };
  assert.deepEqual(takeKeeps(fresh, { n: 3, add: ['song-aaaa'] }), { answer: { again: true }, changed: false });
  assert.equal(fresh.keeps, undefined);
  const dev = { keeps: ['song-aaaa'] };
  assert.deepEqual(takeKeeps(dev, { n: 7, add: ['song-bbbb'] }).answer, { again: true });
  assert.deepEqual(dev.keeps, ['song-aaaa']);
  assert.equal(takeKeeps(dev, 'nonsense'), null);
  assert.equal(takeKeeps(dev, ['song-aaaa']), null);
});

test('places name every device that reported, the asker marked, the latest first', () => {
  const devices = {
    a: { device: 'Laptop', kind: 'computer', keeps: ['song-aaaa'], keepsAt: 10, seen: 20 },
    b: { device: 'Pixel', kind: 'phone', keeps: ['song-aaaa', 'song-bbbb'], keepsAt: 30, seen: 40 },
    c: { device: 'Old phone', at: 1 }, // an app without places: not listed
  };
  const got = placesOf(devices, 'a', ['song-bbbb', 'song-aaaa', '../x']);
  assert.deepEqual(got.map((d) => [d.name, d.me, d.keeps]), [['Pixel', false, ['song-bbbb', 'song-aaaa']], ['Laptop', true, ['song-aaaa']]]);
  assert.equal(got[0].seen, 40);
  assert.equal(got[0].kind, 'phone');
});

test('last seen is kept in memory and written at most once an hour', () => {
  const dev = {};
  assert.equal(seenNow(dev, 1e9), true);
  assert.equal(seenNow(dev, 1e9 + 60e3), false);
  assert.equal(dev.seen, 1e9 + 60e3);
  assert.equal(seenNow(dev, 1e9 + 3700e3), true);
});

test('a real home: reports per device, an old client, and Disconnect forgets', { timeout: 60000 }, async (t) => {
  const { base, log } = await startHome(t, async (music) => {
    await fsp.writeFile(path.join(music, 'Band 1 one.wav'), wav());
    await fsp.writeFile(path.join(music, 'Band 2 two.wav'), wav(9000));
  });
  const pair = async (device) => (await (await fetch(`${base}/api/pair`, { method: 'POST', body: JSON.stringify({ device }) })).json()).token;
  const laptop = await pair('Laptop'), phone = await pair('Pixel'), old = await pair('Old app');
  const auth = (tok) => ({ authorization: `Bearer ${tok}`, 'content-type': 'application/json' });
  const call = async (tok, route, body) => {
    const r = await fetch(`${base}${route}`, { method: body ? 'POST' : 'GET', headers: auth(tok), body: body ? JSON.stringify(body) : undefined });
    assert.equal(r.status, 200, `${route}: ${await r.clone().text()}`);
    return r.json();
  };
  let lib;
  for (let i = 0; i < 50 && lib?.tracks?.length !== 2; i++) { lib = await call(laptop, '/api/library'); if (lib.tracks.length !== 2) await sleep(200); }
  assert.equal(lib.tracks.length, 2, log());
  assert.equal(lib.places, 1, 'a home that keeps places says so');
  const [one, two] = lib.tracks.map((x) => x.id).sort();
  const rev = lib.rev;

  // A report alone is not a library change.
  const r1 = await call(laptop, '/api/changes', { keeps: { all: [one], kind: 'computer' } });
  assert.deepEqual(r1.keeps, { n: 1 });
  assert.equal(r1.rev, rev);
  assert.deepEqual((await call(phone, '/api/changes', { keeps: { all: [one, two], kind: 'phone' } })).keeps, { n: 2 });
  // An old app sends what it always sent: nothing about places, and gets nothing.
  const r3 = await call(old, '/api/changes', { likes: {} });
  assert.equal(r3.keeps, undefined);

  let places = await call(laptop, `/api/places?ids=${two},${one}`);
  assert.equal(places.name, 'Test home');
  assert.deepEqual(places.devices.map((d) => [d.name, d.me, d.kind, d.keeps.sort()]).sort(), [['Laptop', true, 'computer', [one]], ['Pixel', false, 'phone', [one, two].sort()]]);
  assert.ok(places.devices.every((d) => d.seen > 0));

  // Change sets.
  assert.deepEqual((await call(phone, '/api/changes', { keeps: { n: 2, drop: [one] } })).keeps, { n: 1 });
  assert.deepEqual((await call(phone, '/api/changes', { keeps: { n: 5, add: [one] } })).keeps, { again: true });
  places = await call(laptop, `/api/places?ids=${one}`);
  assert.deepEqual(places.devices.find((d) => d.name === 'Pixel').keeps, []);

  // Disconnect: the device and what it kept are gone.
  assert.equal((await fetch(`${base}/api/pair`, { method: 'DELETE', headers: auth(phone) })).status, 200);
  places = await call(laptop, `/api/places?ids=${one},${two}`);
  assert.deepEqual(places.devices.map((d) => d.name), ['Laptop']);
  // Songs the home does not have are never asked about.
  assert.deepEqual((await call(laptop, '/api/places?ids=nosuchsong1')).devices[0].keeps, []);
});
