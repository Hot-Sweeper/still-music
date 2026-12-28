// A computer without ffmpeg (Windows brings none): the home says so once and sends covers in full size.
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

test('a home without ffmpeg warns once and sends covers in full size', { timeout: 60000 }, async (t) => {
  const { base, log } = await startHome(t, async (music) => {
    await fsp.writeFile(path.join(music, 'Song.wav'), wav());
  }, { env: { PATH: '' } });
  const { token } = await (await fetch(`${base}/api/pair`, { method: 'POST', body: JSON.stringify({ device: 'Studio' }) })).json();
  const auth = { authorization: `Bearer ${token}`, 'content-type': 'application/json' };
  let lib;
  for (let i = 0; i < 50 && !lib?.tracks?.length; i++) { lib = await (await fetch(`${base}/api/library`, { headers: auth })).json(); if (!lib.tracks.length) await sleep(200); }
  assert.ok(lib.tracks.length, log());
  const id = lib.tracks[0].id;
  const picture = [7, 7, 7, 7];
  const sent = await (await fetch(`${base}/api/songs/${id}/drawn`, { method: 'POST', headers: auth, body: JSON.stringify({ v: 1, key: `${id}|vl`, image: Buffer.from(picture).toString('base64') }) })).json();
  assert.equal(sent.kept, true);
  for (const s of [128, 480, 128, 480, 64]) {
    const got = Buffer.from(await (await fetch(`${base}/api/songs/${id}/drawn?s=${s}&t=${token}`)).arrayBuffer());
    assert.deepEqual([...got], picture, `full picture at ${s}`);
  }
  const said = log().split('\n').filter((l) => /ffmpeg/i.test(l));
  assert.equal(said.length, 1, log());
  assert.match(said[0], /No ffmpeg on this computer/);
  assert.doesNotMatch(log(), /ENOENT/);
});
