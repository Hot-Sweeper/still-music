// Run alongside ConnectPairTest with the same empty, private STILL_CONNECT_PAIR
// directory. All audio and traffic are local. The tap runs inside the real desktop.
import assert from 'node:assert/strict';
import fs from 'node:fs';
import http from 'node:http';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { cleanup, desktop, log, scratch, sleep, startHome, upload } from './rig.mjs';
import { wavLeft } from './analyse.mjs';
import { compare } from './compare.mjs';

const dir = process.env.STILL_CONNECT_PAIR;
const shift = Number(process.env.STILL_PAIR_SHIFT || 7340);
const claims = [], servers = [];
let legacy = false;
const file = name => path.join(dir, name);
function publish(name, data) {
  fs.writeFileSync(file(name + '.tmp'), data, { mode: 0o600 });
  fs.renameSync(file(name + '.tmp'), file(name));
}
async function wait(name, read, ms = 7500) {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    const value = read();
    if (value) return value;
    await sleep(20);
  }
  throw new Error('Timed out waiting for ' + name);
}

// One loopback link per player. Delay actual requests and responses, including
// the clock probes. Vary live event delays separately, preserving TCP order.
async function link(base, side) {
  const trips = [[100, 100], [15, 15], [40, 70], [90, 90], [50, 20], [35, 40]];
  let probes = 0, requests = side === 'phone' ? 2 : 3, events = 0;
  const server = http.createServer(async (req, res) => {
    const route = req.url.split('?')[0];
    const clock = route === '/api/clock';
    const [up, down] = trips[(clock ? probes++ % 3 : requests++) % trips.length];
    const then = Date.now();
    const parts = [];
    for await (const chunk of req) parts.push(chunk);
    let bytes = Buffer.concat(parts);
    const headers = { ...req.headers, host: new URL(base).host };
    const report = route === '/api/session' && req.method === 'PUT';
    const body = report && JSON.parse(bytes);
    if (report && legacy && side === 'desk') {
      // As in snapshot() without a sound chain. Omitting the field on a
      // patch would retain an existing owner's previously advertised 1.
      body.handoffV = 0;
      bytes = Buffer.from(JSON.stringify(body));
      headers['content-length'] = String(bytes.length);
      delete headers['transfer-encoding'];
    }
    await sleep(up);
    const upstream = http.request(base + req.url, { method: req.method, headers }, async r => {
      const accepted = Date.now();
      if (report) {
        log(side, 'PUT', r.statusCode, body.pos, body.posAt, then - body.posAt, body.playing, body.handoffV, body.claim, body.handoff?.at);
        if (body.claim && r.statusCode === 200) claims.push({ side, accepted, body });
      }
      if (route !== '/api/live') {
        await sleep(down);
        if (clock) log(side, 'clock RTT', Date.now() - then);
        res.writeHead(r.statusCode, r.headers);
        r.pipe(res);
        return;
      }
      res.writeHead(r.statusCode, r.headers);
      res.flushHeaders();
      let last = 0;
      r.on('data', chunk => {
        const now = Date.now();
        last = Math.max(last, now + [60, 100, 15, 40, 80][events++ % 5]);
        setTimeout(() => { if (!res.destroyed) res.write(chunk); }, last - now);
      });
      r.on('end', () => setTimeout(() => res.end(), Math.max(0, last - Date.now())));
    });
    upstream.on('error', () => res.destroy());
    res.on('close', () => upstream.destroy());
    upstream.end(bytes);
  });
  servers.push(server);
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  return 'http://127.0.0.1:' + server.address().port;
}

let n = 0, pg, paired = false;
async function phone(action) {
  const ack = file('ack' + n);
  publish('cmd' + n++, action);
  if (action === 'stop') return;
  const line = await wait(action, () => fs.existsSync(ack) && fs.readFileSync(ack, 'utf8'), 20000);
  return { tap: Number(line.split(' ')[0]), name: line.slice(line.indexOf(' ') + 1) };
}
async function click(here, name) {
  return pg.ev(`(async () => {
    document.querySelector('#devBtn').click();
    await new Promise(r => setTimeout(r, 300));
    const items = [...document.querySelectorAll('.menu button')];
    const item = items.find(b => b.textContent === ${JSON.stringify(name)});
    if (!item) throw new Error('Phone absent: ' + items.map(b => b.textContent));
    const at = Date.now();
    (${here} ? items[0] : item).click();
    return at;
  })()`);
}

try {
  assert(dir && Number.isSafeInteger(shift));
  assert(!fs.existsSync(file('pair.json')) && !fs.existsSync(file('cmd0')), 'Use a fresh rig directory');
  const home = await startHome();
  const token = await home.pair('pair-phone');
  const wav = path.join(scratch, 'pair.wav');
  execFileSync(process.execPath, [fileURLToPath(new URL('./wav.mjs', import.meta.url)), wav, '45', '--marks']);
  const src = wavLeft(wav);
  const status = await upload(home.base, token, 'satellites', wav, { title: 'Clock', artist: 'Rig', format: 'wav', duration: 45, file: 'clock.wav' });
  assert(status >= 200 && status < 300);
  const base = await link(home.base, 'phone');
  ({ pg } = await desktop('desktop', await link(home.base, 'desk'), await home.pair('pair-computer')));
  await pg.ev(fs.readFileSync(new URL('./tap.js', import.meta.url), 'utf8'));
  const desk = await pg.ev("JSON.parse(localStorage.getItem('still-music-device-id'))");
  log('ready', shift);
  await wait('ConnectPairTest', () => fs.existsSync(file('waiting')), 150000);
  publish('pair.json', JSON.stringify({ token, base, wav, desk, shift }));
  paired = true;
  const { name } = await phone('start');
  // STILL_PAIR_PLAY: how long the phone plays before the first move. The desktop warms its output
  // meanwhile; it has settled after about 15 s (docs/connect-handoff.md, the cold desktop).
  await sleep(Number(process.env.STILL_PAIR_PLAY || 3000));
  // Compare that first return with a fresh source report under the same
  // startup conditions. The desktop menu sends one before transfer.
  const moves = process.env.STILL_PAIR_CONTROL ? [['desk', 'phone'], ['phone', 'desk']] : [
    ['desk', 'phone'], ['phone', 'phone'], // cold start and an immediate return
    ['desk', 'desk'], ['phone', 'desk'],   // both entries in the desktop menu
    ['desk', 'phone'], ['phone', 'phone'], // repeat with warm outputs
    ['desk', 'phone'], ['phone', 'desk', true], // no timed capability
  ];
  for (const [to, by, old] of moves) {
    legacy = !!old;
    const tap = by === 'phone' ? (await phone(to)).tap : await click(to === 'desk', name);
    log('tap', to, by, tap);
    const { accepted, body } = await wait('claim by ' + to, () => claims.find(c => c.side === to && c.accepted >= tap));
    assert.equal(!body.handoff, legacy);
    const at = body.handoff?.at ?? accepted;
    await sleep(at + 1950 - Date.now());
    const dump = await pg.ev('window.__tap.dump(6)');
    if (to === 'desk') log('desktop move', JSON.stringify(await pg.ev('window.__moves?.at(-1)')));
    const frames = fs.readFileSync(file('frames'), 'utf8').trim().split('\n').map(line => line.split(' ').map(Number));
    const run = { shift, to, by, tap, sent: body.posAt, accepted, at, legacy, position: body.handoff?.pos ?? body.pos + (accepted - body.posAt) / 1000 };
    if (process.env.STILL_PAIR_TRACE) fs.writeFileSync(file(n + '-' + tap + '.json'), JSON.stringify({ run, dump, frames }));
    const result = compare(run, dump, frames, src);
    log('result', JSON.stringify(result));
    if (!legacy && !result.pass) process.exitCode = 1;
  }
} finally {
  if (paired) {
    await phone('stop');
    fs.rmSync(file('pair.json'), { force: true });
  }
  pg?.close();
  for (const s of servers) { s.close(); s.closeAllConnections(); }
  await cleanup();
}
