// Cold receive (docs/connect-handoff.md): ROUNDS times (default 4), a freshly reloaded desktop sits idle
// for IDLE ms (default 4000, counted to the transfer), the ideal phone plays and after PLAY ms (default
// 2000) sends the music to it. The desktop warms its output while the phone plays; NOWARM=1 stops that. Prints the overlap of each move (desktop place minus phone, ms; equal-power level, dB), the
// error the desktop measured when it claimed, and how far its output's mapping moved from that claim to
// the end of the fade. PRE=<ms> starts the desktop's sound chain that long before the transfer, by hand
// (to compare with the app's own warm up); SUSPEND=<ms> suspends it again that long before the transfer.
// DELAY=<ms> puts the desktop's line behind a proxy with that delay each way (live events 40 ms late).
// Usage: ROUNDS=4 node tools/connect-rig/cold.mjs
import { startHome, upload, desktop, cleanup, log, scratch, sleep } from './rig.mjs';
import { peer } from './peer.mjs';
import { analyse as measure, wavLeft } from './analyse.mjs';
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import http from 'node:http';
import { fileURLToPath } from 'node:url';
const TAP = fs.readFileSync(new URL('./tap.js', import.meta.url), 'utf8');
const SONG = 'rigsong01', DUR = 150;
const ROUNDS = +(process.env.ROUNDS || 4), IDLE = +(process.env.IDLE ?? 4000), PLAY = +(process.env.PLAY ?? 2000);
const PRE = process.env.PRE ? +process.env.PRE : null, SUSPEND = process.env.SUSPEND ? +process.env.SUSPEND : null;
const DELAY = +(process.env.DELAY || 0);
function proxy(base) {
  const server = http.createServer(async (req, res) => {
    const parts = [];
    for await (const c of req) parts.push(c);
    const bytes = Buffer.concat(parts), live = req.url.startsWith('/api/live');
    if (!live) await sleep(DELAY);
    const up = http.request(base + req.url, { method: req.method, headers: { ...req.headers, host: new URL(base).host } }, async (r) => {
      if (!live) await sleep(DELAY);
      res.writeHead(r.statusCode, r.headers);
      if (live) res.flushHeaders();
      const late = live ? 40 : 0;
      r.on('data', (c) => setTimeout(() => res.destroyed || res.write(c), late));
      r.on('end', () => setTimeout(() => res.end(), late + 1));
    });
    up.on('error', () => res.destroy());
    res.on('close', () => up.destroy());
    up.end(bytes);
  });
  return new Promise((ok) => server.listen(0, '127.0.0.1', () => ok({ server, base: 'http://127.0.0.1:' + server.address().port })));
}
const median = (xs) => { const s = xs.slice().sort((a, b) => a - b); return s[s.length >> 1]; };
// The output mapping (home ms of context time 0) and outputLatency near home time `ms`.
const mapAt = (maps, ms) => {
  const near = maps.filter((m) => Math.abs(m[0] * 1000 + m[1] - ms) < 60);
  return near.length ? [median(near.map((m) => m[1])), median(near.map((m) => m[2])) * 1000] : [null, null];
};
const out = [];
let px;
try {
  const h = await startHome();
  const tPeer = await h.pair('rig-phone'), tDesk = await h.pair('rig-desk');
  execFileSync('node', [fileURLToPath(new URL('./wav.mjs', import.meta.url)), scratch + '/code.wav', String(DUR)]);
  const SRC = wavLeft(scratch + '/code.wav');
  await upload(h.base, tPeer, SONG, scratch + '/code.wav', { title: 'Clock', artist: 'Rig', format: 'wav', duration: DUR, file: 'clock.wav' });
  const ph = peer(h.base, tPeer);
  if (DELAY) px = await proxy(h.base);
  const d = await desktop('a', px ? px.base : h.base, tDesk);
  const deskId = await d.pg.ev(`JSON.parse(localStorage.getItem('still-music-device-id'))`);
  for (let round = 0; round < ROUNDS; round++) {
    if (round) { await d.pg.send('Page.reload', { ignoreCache: true }); await sleep(4000); }
    const loaded = Date.now();
    await d.pg.ev(TAP);
    // NOWARM: as before the app warmed its output while another device plays.
    if (process.env.NOWARM) await d.pg.ev('window.__chain.warm = () => {}, 1');
    const p0 = 4 + round * 9;
    const tPlay = Math.max(Date.now(), loaded + IDLE - PLAY);
    await sleep(tPlay - Date.now());
    await ph.report({ claim: true, track: SONG, queue: [SONG], qi: 0, pos: p0, posAt: Date.now(), rate: 1, playing: true, handoffV: 1, dur: DUR, volume: 1 });
    const tA = tPlay + PLAY;
    if (PRE != null) setTimeout(() => d.pg.ev('window.__chain.start(), 1'), Math.max(0, tA - PRE - Date.now()));
    if (SUSPEND != null) setTimeout(() => d.pg.ev('window.__chain.context?.suspend(), 1'), Math.max(0, tA - SUSPEND - Date.now()));
    await sleep(tA - Date.now());
    const ctx0 = await d.pg.ev('window.__chain?.context ? window.__chain.context.state + (window.__chain.warming ? " warming" : "") : "none"');
    await ph.command({ to: deskId, action: 'transfer', value: 1 });
    const ev = await ph.next((e) => e.event === 'session' && e.d.handoff && e.d.session.device.id === deskId, 6000);
    const hA = ev.d.handoff;
    await sleep(hA.at - Date.now() + 2800);
    const dump = await d.pg.ev('window.__tap.dump(7)');
    const A = measure(dump, SRC, hA, true);
    const mv = await d.pg.ev('window.__moves?.at(-1) || null');
    // How far the output's mapping (and its reported latency) moved from the claim to the end of the fade.
    const [m0, l0] = mapAt(dump.maps, ev.at - 150), [m1, l1] = mapAt(dump.maps, hA.at + 1200);
    // The overlap's place every ~100 ms (ms from T, desktop minus phone), and the output's mapping and
    // reported latency over the whole recording (ms from T).
    const trace = dump.maps.filter((_, k) => k % 12 === 0).map((m) => [Math.round(m[0] * 1000 + m[1] - hA.at), +(m[1] - dump.maps.at(-1)[1]).toFixed(1), +(m[2] * 1000).toFixed(0)]);
    const row = { round, before: ctx0, tapToClaim: ev.at - tA, lead: hA.at - ev.at, err: [A.errMin, A.errMax], dB: [A.lowDb, A.highDb], silentBefore: A.silentBefore, miss: A.miss,
      claimErr: mv ? +(mv.err * 1000).toFixed(1) : null, tries: mv?.tries, series: A.series.filter((_, k) => k % 25 === 0), trace, slip: m0 != null && m1 != null ? +(m1 - m0).toFixed(1) : null, lat: [l0 && +l0.toFixed(1), l1 && +l1.toFixed(1)] };
    log('cold P to D', JSON.stringify(row));
    out.push(row);
    await sleep(500);
  }
  log('summary errMin', JSON.stringify(out.map((o) => o.err[0])), 'worst', Math.min(...out.map((o) => o.err[0])));
  fs.writeFileSync(scratch + '/cold.json', JSON.stringify(out));
  if (process.env.COLD_KEEP) fs.copyFileSync(scratch + '/cold.json', process.env.COLD_KEEP);
} catch (e) { console.error(e); process.exitCode = 1; } finally { px?.server.close(); px?.server.closeAllConnections?.(); await cleanup(); }
