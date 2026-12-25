// How the home sends files: a folder or a broken read never takes it down, and a listener who
// leaves (a skip, a seek) leaves no file open behind him.
// Run: node --test server/test/
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import http from 'node:http';
import net from 'node:net';
import path from 'node:path';
import { startHome, pairWith } from './home-fixture.mjs';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const alive = (base) => fetch(`${base}/api/hello`).then((r) => r.ok, () => false);

test('asking for a folder gets a 404, and the home stays up', async (t) => {
  const { base } = await startHome(t);
  assert.equal((await fetch(`${base}/art`)).status, 404);
  assert.equal((await fetch(`${base}/art`, { headers: { range: 'bytes=0-10' } })).status, 404);
  assert.ok(await alive(base));
  assert.equal((await fetch(`${base}/app.js`)).status, 200, 'files still come');
});

test('a listener who leaves before the first byte does not take the home down', async (t) => {
  const { base } = await startHome(t, (music) => fs.writeFile(path.join(music, 'Band - Song.mp3'), Buffer.alloc(1024 * 1024, 7)));
  const me = await pairWith(base);
  await me.scan();
  const [song] = (await me.library()).tracks;
  // Asked for small, a picture is made first, so there is time to go before it is sent.
  await me.ask(`/api/songs/${song.id}/drawn`, { v: 1, key: `${song.id}|test`, image: Buffer.alloc(3000, 1).toString('base64') });
  const { port } = new URL(base);
  for (let i = 0; i < 10; i++) {
    await new Promise((ok) => {
      const line = net.connect(+port, '127.0.0.1', () => {
        line.write(`GET /api/songs/${song.id}/drawn?s=128&t=${me.token} HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n`, () => setTimeout(() => { line.resetAndDestroy(); ok(); }, 3));
      });
      line.on('error', ok);
    });
  }
  await sleep(500);
  assert.ok(await alive(base));
});

test('a listener who leaves in the middle of a song leaves no file open', { skip: process.platform !== 'linux' && 'counts open files in /proc' }, async (t) => {
  const name = 'Band - Long song.mp3';
  const { base, child } = await startHome(t, (music) => fs.writeFile(path.join(music, name), Buffer.alloc(8 * 1024 * 1024, 7)));
  const me = await pairWith(base);
  await me.scan();
  const [song] = (await me.library()).tracks;
  const open = async () => {
    const fds = await fs.readdir(`/proc/${child.pid}/fd`);
    const to = await Promise.all(fds.map((fd) => fs.readlink(`/proc/${child.pid}/fd/${fd}`).catch(() => '')));
    return to.filter((x) => x.endsWith(name)).length;
  };
  for (let i = 0; i < 30; i++) {
    await new Promise((ok, fail) => {
      const req = http.get(`${base}/api/songs/${song.id}`, { headers: { ...me.headers, range: `bytes=${i}-` } }, (res) => res.once('data', () => { res.destroy(); ok(); }));
      req.on('error', fail);
    });
  }
  for (let i = 0; i < 40 && await open(); i++) await sleep(50);
  assert.equal(await open(), 0);
  // The whole song still comes, and a part of it.
  assert.equal((await (await fetch(`${base}/api/songs/${song.id}`, { headers: me.headers })).arrayBuffer()).byteLength, 8 * 1024 * 1024);
  const part = await fetch(`${base}/api/songs/${song.id}`, { headers: { ...me.headers, range: 'bytes=10-19' } });
  assert.equal(part.status, 206);
  assert.equal((await part.arrayBuffer()).byteLength, 10);
});
