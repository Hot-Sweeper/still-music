// Home pins the first drawing, including across simultaneous uploads.
import test from 'node:test';
import assert from 'node:assert/strict';
import fsp from 'node:fs/promises';
import path from 'node:path';
import { startHome } from './home-fixture.mjs';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** A short silent WAV, a song without artwork. */
function wav() {
  const n = 8000, b = Buffer.alloc(44 + n * 2);
  b.write('RIFF', 0); b.writeUInt32LE(36 + n * 2, 4); b.write('WAVE', 8); b.write('fmt ', 12);
  b.writeUInt32LE(16, 16); b.writeUInt16LE(1, 20); b.writeUInt16LE(1, 22); b.writeUInt32LE(8000, 24);
  b.writeUInt32LE(16000, 28); b.writeUInt16LE(2, 32); b.writeUInt16LE(16, 34); b.write('data', 36); b.writeUInt32LE(n * 2, 40);
  return b;
}

test('home keeps the first drawing and every device gets that one', { timeout: 60000 }, async (t) => {
  const { base, log } = await startHome(t, music => fsp.writeFile(path.join(music, 'Band 1 freq.wav'), wav()));
  const { token } = await (await fetch(`${base}/api/pair`, { method: 'POST', body: JSON.stringify({ device: 'Spacestation' }) })).json();
  const auth = { authorization: `Bearer ${token}`, 'content-type': 'application/json' };
  let lib;
  for (let i = 0; i < 50 && !lib?.tracks?.length; i++) { lib = await (await fetch(`${base}/api/library`, { headers: auth })).json(); if (!lib.tracks.length) await sleep(200); }
  assert.ok(lib.tracks.length, log());
  assert.ok(lib.drawn >= 1, 'a home that keeps drawings says so');
  const id = lib.tracks[0].id;
  const send = async (v, key, bytes) => (await fetch(`${base}/api/songs/${id}/drawn`, { method: 'POST', headers: auth, body: JSON.stringify({ v, key: `${id}|${key}`, image: Buffer.from(bytes).toString('base64') }) })).json();
  const picture = async () => Buffer.from(await (await fetch(`${base}/api/songs/${id}/drawn?t=${token}`)).arrayBuffer());

  assert.equal((await fetch(`${base}/api/songs/${id}/drawn?t=${token}`)).status, 404);
  const race = await Promise.all([send(3, 'vl', [1, 1, 1]), send(4, 'vli', [2, 2, 2])]);
  assert.equal(race.filter(r => r.kept).length, 1);
  const first = race.find(r => r.kept);
  const original = first.drawn.v === 3 ? [1, 1, 1] : [2, 2, 2];
  assert.deepEqual(race[0].drawn, race[1].drawn);
  assert.deepEqual([...await picture()], original);
  for (const [v, key] of [[3, 'sl'], [4, 'vlpbi'], [99, 'vlpbi']]) {
    const next = await send(v, key, [3, 3, 3]);
    assert.equal(next.kept, false);
    assert.deepEqual(next.drawn, first.drawn);
  }
  assert.deepEqual([...await picture()], original);
  const again = await (await fetch(`${base}/api/library`, { headers: auth })).json();
  assert.deepEqual(again.tracks.find((x) => x.id === id).drawn, first.drawn);
});
