// "This phone, early" without Android (docs/connect-handoff.md): the ideal phone (peer.mjs) plays and
// sends the music to the desktop, then soon after the fade it takes it back the way the phone does: the
// handoff advice first, a moment to line up, then a timed claim projected from the session as the home
// then holds it. Prints the desktop's overlap against the plan and how far each desktop report was from
// the sound it really made at its posAt. ROUNDS (default 3) moves, each on a freshly reloaded desktop
// (a new output), unless WARM=1. GAP is the ms from the accepted T to the tap (default 2500), PREP the
// ms the phone takes to line up after the advice (default 350). JUMP makes the desktop's output delay
// that many ms longer for good, JUMP_AT ms after the tap (default 150). EARLY_KEEP=<dir> keeps each
// round's probe of the element and the output timestamp there. PLAY is how long the phone plays before
// it sends the music (default 2000 ms); the desktop warms its output meanwhile (NOWARM=1 stops that).
// Usage: ROUNDS=4 node tools/connect-rig/early.mjs
import { startHome, upload, desktop, cleanup, log, scratch, sleep } from './rig.mjs';
import { peer } from './peer.mjs';
import { analyse as measure, readTap, wavLeft } from './analyse.mjs';
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import http from 'node:http';
import { fileURLToPath } from 'node:url';
const TAP = fs.readFileSync(new URL('./tap.js', import.meta.url), 'utf8');
const SONG = 'rigsong01', DUR = 60;
const PLAY = +(process.env.PLAY ?? 2000), GAP = +(process.env.GAP ?? 2500), PREP = +(process.env.PREP ?? 350), ROUNDS = +(process.env.ROUNDS || 3);
const JUMP = +(process.env.JUMP || 0), JUMP_AT = +(process.env.JUMP_AT ?? 150);
const reports = [];
// The desktop's own line to the home, with a little delay each way, logging every report it sends.
function proxy(base) {
  const server = http.createServer(async (req, res) => {
    const parts = [];
    for await (const c of req) parts.push(c);
    const bytes = Buffer.concat(parts), then = Date.now();
    const route = req.url.split('?')[0];
    if (route === '/api/session' && req.method === 'PUT') reports.push({ then, body: JSON.parse(bytes) });
    const live = route === '/api/live';
    if (!live) await sleep(30);
    const up = http.request(base + req.url, { method: req.method, headers: { ...req.headers, host: new URL(base).host } }, async (r) => {
      if (reports.at(-1)?.then === then) reports.at(-1).status = r.statusCode;
      if (!live) await sleep(30);
      res.writeHead(r.statusCode, r.headers);
      if (live) res.flushHeaders();
      // Live events arrive 40 ms late, in order; replies at once (the trip stays symmetric).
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
// The sound the desktop really made at home time `ms`, in song seconds (null when not found).
function heardThen(dump, src, ms, guess) {
  const { L, W, homeOf, correlate } = readTap(dump, src);
  let lo = 0, hi = L.length - W - 1;
  if (!(homeOf(lo) <= ms && homeOf(hi) >= ms)) return null;
  while (hi - lo > 1) { const m = (lo + hi) >> 1; if (homeOf(m) < ms) lo = m; else hi = m; }
  const i = Math.max(0, lo - W / 2);
  const { best, bestLag } = correlate(i, Math.round(guess * 48000) - W / 2, 0, 14400);
  return best < .5 ? null : (Math.round(guess * 48000) + bestLag) / 48000 + (ms - homeOf(i + W / 2)) / 1000;
}
// For probe rows every 50 ms: the element's currentTime less the song place of the frame the graph had
// reached at that context time (exact frame, no output mapping), in ms.
function leadOf(dump, src, rows) {
  const { L, W, correlate } = readTap(dump, src);
  const res = [];
  let last = -Infinity;
  for (const x of rows) {
    if (x[0] - last < 50) continue;
    const i = Math.round(x[4] * 48000) - dump.from - W / 2;
    if (i < 0 || i + W > L.length) continue;
    const want = Math.round(x[2] * 48000) - W / 2;
    const { best, bestLag } = correlate(i, want, 0, 4800);
    if (best < .5) continue;
    last = x[0];
    res.push([x[0], +(-bestLag / 48).toFixed(2), +best.toFixed(2)]);
  }
  return res;
}
// What the desktop does around the tap: its element, the output's mapping, every few ms.
const PROBE = `(() => {
  if (window.__probe) return 'again';
  const P = window.__probe = { rows: [], evs: [] };
  for (const a of window.__decks) for (const e of ['waiting', 'stalled', 'playing', 'seeking', 'seeked', 'pause', 'play', 'canplay', 'suspend', 'progress'])
    a.addEventListener(e, () => P.evs.push([Date.now(), e, window.__decks.indexOf(a), a.currentTime, a.readyState]));
  // JUMP: the output's delay grows for good (a sink that renegotiates its latency or buffer, as G2 in
  // docs/connect-handoff.md showed): the frame heard now is that much older. The app and the rig's
  // record both read this timestamp. (A busy audio thread alone never left a lasting shift here.)
  P.jump = (ms) => {
    const ctx = window.__chain.context, get = ctx.getOutputTimestamp.bind(ctx);
    ctx.getOutputTimestamp = () => { const t = get(); return t.contextTime > 0 ? { contextTime: t.contextTime - ms / 1000, performanceTime: t.performanceTime } : t; };
  };
  setInterval(() => {
    const ch = window.__chain, ctx = ch?.context, a = window.__decks.find((x) => !x.paused);
    if (!ctx || !a) return;
    const ts = ctx.getOutputTimestamp();
    P.rows.push([Date.now(), performance.now(), a.currentTime, a.readyState, ctx.currentTime, ts.contextTime, ts.performanceTime, ctx.outputLatency, ctx.baseLatency, ch.outDelay(), a.currentTime - ch.outDelay() * a.playbackRate]);
    if (P.rows.length > 8000) P.rows.splice(0, 2000);
  }, 4);
  return 'ok';
})()`;
// The session as the phone holds it: the last whole one, then every patch since.
const held = (ph) => {
  let s = null;
  for (const e of ph.events) {
    if (e.event === 'session') s = { ...e.d.session };
    else if (e.event === 'patch' && s && !(s.seq > e.d.patch.seq)) Object.assign(s, e.d.patch);
  }
  return s;
};
const proj = (s, at) => s.pos + (s.playing ? (at - s.at) / 1000 * (s.rate || 1) : 0);
const out = [];
let px;
try {
  const h = await startHome();
  const tPeer = await h.pair('rig-phone'), tDesk = await h.pair('rig-desk');
  execFileSync('node', [fileURLToPath(new URL('./wav.mjs', import.meta.url)), scratch + '/code.wav', String(DUR)]);
  const SRC = wavLeft(scratch + '/code.wav');
  await upload(h.base, tPeer, SONG, scratch + '/code.wav', { title: 'Clock', artist: 'Rig', format: 'wav', duration: DUR, file: 'clock.wav' });
  const ph = peer(h.base, tPeer);
  px = await proxy(h.base);
  const d = await desktop('a', px.base, tDesk);
  const deskId = await d.pg.ev(`JSON.parse(localStorage.getItem('still-music-device-id'))`);
  for (let round = 0; round < ROUNDS; round++) {
    if (round && !process.env.WARM) { await d.pg.send('Page.reload', { ignoreCache: true }); await sleep(4000); }
    await d.pg.ev(TAP);
    await d.pg.ev(PROBE);
    // NOWARM: as before the app warmed its output while another device plays.
    if (process.env.NOWARM) await d.pg.ev('window.__chain.warm = () => {}, 1');
    // 1. The phone plays, then sends the music to the (cold) desktop.
    const p0 = 4 + round * 14;
    await ph.report({ claim: true, track: SONG, queue: [SONG], qi: 0, pos: p0, posAt: Date.now(), rate: 1, playing: true, handoffV: 1, dur: DUR, volume: 1 });
    await sleep(PLAY);
    await ph.command({ to: deskId, action: 'transfer', value: 1 });
    const evA = await ph.next((e) => e.event === 'session' && e.d.handoff && e.d.session.device.id === deskId, 6000);
    const hA = evA.d.handoff, deskRun = evA.d.session.device.run;
    // 2. Soon after, This phone: advice at once, the claim once lined up with the session as it is then.
    await sleep(hA.at + GAP - Date.now());
    const tap = Date.now(), id = 'rig-early-' + round;
    const before = held(ph);
    if (JUMP) setTimeout(() => d.pg.ev(`window.__probe.jump(${JUMP})`), JUMP_AT);
    await ph.command({ to: deskId, run: deskRun, action: 'handoff', handoff: { id, from: deskId, run: deskRun, at: tap + 800, pos: +proj(before, tap + 800).toFixed(3) } });
    await sleep(PREP);
    let hB = null, status = 0, tries = 0;
    while (!hB && tries++ < 6) {
      const now = Date.now(), at = now + 400, s = held(ph), pos = Math.round(proj(s, at) * 1000) / 1000;
      const r = await ph.report({ claim: true, track: SONG, queue: [SONG], qi: 0, pos: +(pos - .4).toFixed(3), posAt: now, rate: 1, playing: true, handoffV: 1, dur: DUR, volume: 1,
        handoff: { id, from: deskId, run: deskRun, at, pos } });
      status = r.status + ' ' + JSON.stringify(r.body);
      if (r.status === 200) hB = { id, at, pos, claimed: now, moved: +((proj(s, at) - proj(before, at)) * 1000).toFixed(1) };
      else await sleep(150);
    }
    if (!hB) { log('round', round, 'no claim', status); continue; }
    await sleep(hB.at - Date.now() + 2600);
    const dump = await d.pg.ev('window.__tap.dump(10)');
    const B = measure(dump, SRC, hB, false);
    // Each report since the move to the desktop: what it said against the sound made then.
    const reps = reports.filter((r) => r.then >= evA.at - 500 && r.body.playing).map((r) => {
      const real = heardThen(dump, SRC, r.body.posAt, r.body.pos);
      return { dt: r.body.posAt - tap, pos: r.body.pos, status: r.status, trip: r.then - r.body.posAt, err: real == null ? null : +((r.body.pos - real) * 1000).toFixed(1) };
    });
    const probe = await d.pg.ev(`(() => { const P = window.__probe; const r = P.rows; P.rows = []; const e = P.evs.splice(0); return { r, e }; })()`);
    // The element's clock against the song in the frames it fed the graph at the same context time.
    const lead = leadOf(dump, SRC, probe.r).map(([t, l, c]) => [t - tap, l, c]);
    // heardPos as the app computes it, against the sound made at that same Date.now() (no home clock).
    const heard = probe.r.filter((x, k) => k % 25 === 0 && x[0] > tap - 2500).map((x) => { const real = heardThen(dump, SRC, x[0], x[10]); return [x[0] - tap, real == null ? null : +((x[10] - real) * 1000).toFixed(1)]; });
    fs.writeFileSync(`${scratch}/early-${round}.json`, JSON.stringify({ tap, hA, hB, reps, probe, lead, maps: dump.maps }));
    if (process.env.EARLY_KEEP) fs.copyFileSync(`${scratch}/early-${round}.json`, `${process.env.EARLY_KEEP}/early-${round}.json`);
    log('round', round, 'tap after T', tap - hA.at, 'ms; claim', hB.claimed - tap, 'ms after the tap; projection moved', hB.moved, 'ms');
    log('  overlap', JSON.stringify({ err: [B.errMin, B.errMax], dB: [B.lowDb, B.highDb], miss: B.miss, offSpread: B.offSpread }));
    log('  reports (ms from tap, report minus real)', JSON.stringify(reps));
    log('  element lead (ms from tap, element minus graph ms)', JSON.stringify(lead.filter((_, k) => k % 4 === 0).map(([t, l]) => [t, l])));
    log('  heardPos minus real (ms from tap, ms)', JSON.stringify(heard));
    log('  element events', JSON.stringify(probe.e.filter((e) => e[0] >= tap - 3000).map((e) => [e[0] - tap, e[1], e[2], +e[3].toFixed(3), e[4]])));
    out.push({ round, err: [B.errMin, B.errMax], moved: hB.moved, reps });
    await sleep(800);
  }
  log('summary', JSON.stringify(out.map((o) => [o.round, o.err, o.moved])));
} catch (e) { console.error(e); process.exitCode = 1; } finally { px?.server.close(); px?.server.closeAllConnections(); await cleanup(); }
