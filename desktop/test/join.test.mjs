// Phone and computer together: this computer becomes the home, the sheet shows a code for the phone's camera and
// notices the phone, the songs take no room twice, and switched off (or closed) nothing keeps running. Tailscale
// is a stand-in here, so the real one is never asked for anything.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import net from 'node:net';
import path from 'node:path';
import { electron, start, hold, place, sleep, until } from './window.mjs';
import { encodeQR, qrText } from '../../app/qr.js';

const STAND_IN = (dir, port) => `#!/bin/sh
case "$1 $2" in
"status --json") [ -f ${dir}/none ] && exit 1; echo '{"BackendState":"Running","Self":{"DNSName":"studio.tail1234.ts.net.","UserID":1},"User":{"1":{"LoginName":"someone@example.com"}}}';;
"serve status") if [ -f ${dir}/served ]; then echo '{"Web":{"studio.tail1234.ts.net:${port}":{"Handlers":{"/":{"Proxy":"http://127.0.0.1:${port}"}}}}}'; else echo '{}'; fi;;
"serve --bg") if [ -f ${dir}/refuse ]; then echo "error: Access denied: serve config denied" >&2; exit 1; fi; touch ${dir}/served;;
"serve --https=${port}") rm -f ${dir}/served;;
esac
`;
/** A second of silence as a WAV: a song without needing ffmpeg. */
function silence() {
  const n = 8000, b = Buffer.alloc(44 + n);
  b.write('RIFF', 0); b.writeUInt32LE(36 + n, 4); b.write('WAVEfmt ', 8); b.writeUInt32LE(16, 16); b.writeUInt16LE(1, 20); b.writeUInt16LE(1, 22);
  b.writeUInt32LE(8000, 24); b.writeUInt32LE(8000, 28); b.writeUInt16LE(1, 32); b.writeUInt16LE(8, 34); b.write('data', 36); b.writeUInt32LE(n, 40); b.fill(128, 44);
  return b;
}
const freePort = () => new Promise((r) => { const s = net.createServer().listen(0, '127.0.0.1', () => { const { port } = s.address(); s.close(() => r(port)); }); });

test('the code: the right size, its three corners, the same in a terminal', () => {
  const { size, modules } = encodeQR('https://studio.tail1234.ts.net:4747/app');
  assert.equal(size, 29);
  for (const [x, y] of [[0, 0], [size - 7, 0], [0, size - 7]]) assert.ok(modules[y][x] && modules[y + 6][x + 6] && !modules[y + 1][x + 1] && modules[y + 3][x + 3]);
  assert.equal(qrText('x').split('\n').length, (21 + 4 + 1) / 2);
  assert.throws(() => encodeQR('x'.repeat(500)));
});

test('this computer as the home, and a phone that joins it', { skip: (!electron && 'no Electron here') || (process.platform === 'win32' && 'the stand-in is a shell script'), timeout: 180000 }, async (t) => {
  const dir = await place(t), port = await freePort();
  const ts = path.join(dir, 'tailscale'), song = path.join(dir, 'Früh am Morgen.wav');
  fs.writeFileSync(ts, STAND_IN(dir, port), { mode: 0o755 });
  fs.writeFileSync(song, silence());
  const env = { STILL_MUSIC_TAILSCALE: ts, STILL_MUSIC_PORT: String(port) };
  const base = `http://127.0.0.1:${port}`;
  const answers = () => fetch(`${base}/api/hello`).then((r) => r.ok, () => false);
  let app = start(dir, { args: [song], env });
  t.after(() => app.stop());
  await hold(app);
  const press = (text) => app.until(text, (text) => { const b = [...document.querySelectorAll('.st-settings-row, .st-review-foot button')].filter((x) => x.offsetParent && x.innerText.includes(text)).pop(); b?.click(); return !!b; }, text);

  await app.run(() => { location.hash = '#/settings/devices'; });
  await press('Use this computer as your home');
  await app.until('the code', () => !!document.querySelector('.join-pic.is-code svg'));
  assert.match(await app.run(() => document.querySelector('.is-code > span').title), new RegExp(`^https://studio\\.tail1234\\.ts\\.net:${port}/app$`));
  assert.ok(fs.existsSync(path.join(dir, 'served')), 'Tailscale carries it');

  // The page the phone opens names this home to the app.
  const page = await (await fetch(`${base}/app`)).text();
  assert.match(page, /href="stillmusic:\/\/join\?home=https%3A%2F%2F/);
  const { token } = await (await fetch(`${base}/api/pair`, { method: 'POST', body: JSON.stringify({ device: 'Test phone' }) })).json();
  await app.until('the phone', () => document.querySelector('.st-review.st-open h2')?.innerText === 'Test phone is connected');
  const auth = { headers: { authorization: `Bearer ${token}` } };
  await until('the song', async () => (await (await fetch(`${base}/api/library?since=0`, auth)).json()).tracks.length === 1);
  assert.equal(fs.statSync(song).nlink, 2, 'the home has the same file, not a copy');
  assert.equal((await fetch(`${base}/api/devices`)).status, 401, 'names only for connected devices');
  await app.run(() => document.querySelector('.join-close').click());

  // Said plainly when Linux wants a permission first.
  fs.rmSync(path.join(dir, 'served'));
  fs.writeFileSync(path.join(dir, 'refuse'), '');
  await press('Connect your phone');
  await app.until('the command', () => /tailscale set --operator/.test(document.querySelector('.join-run')?.innerText || ''));
  fs.rmSync(path.join(dir, 'refuse'));
  await app.until('the code, by itself', () => !!document.querySelector('.join-pic.is-code svg'));
  await app.run(() => document.querySelector('.join-close').click());

  // Closed, the home goes too; opened again, it is back and knows the phone.
  await app.stop();
  await until('the home to end with the app', async () => !(await answers()), 10000);
  app = start(dir, { env });
  await hold(app);
  await until('the home again', answers);
  assert.equal((await (await fetch(`${base}/api/library?since=0`, auth)).json()).tracks.length, 1);

  await app.run(() => { location.hash = '#/settings/devices'; });
  await press('This computer is your home');
  await until('the home to end', async () => !(await answers()), 30000);
  await sleep(300);
  assert.ok(!fs.existsSync(path.join(dir, 'served')), 'and Tailscale carries nothing any more');
  assert.ok(fs.existsSync(song), 'your own file stays');
  assert.deepEqual(app.errors.filter((e) => !/ERR_CONNECTION_REFUSED|ERR_FAILED/.test(e)), []);
});
