// Both ways, ROUNDS times (default 1): the ideal phone plays and sends the music to the desktop,
// then the desktop sends it back from its own device menu. Prints the overlap of each: the
// equal-power level against the ideal phone (dB) and the desktop's place against it (ms).
// Usage: ROUNDS=4 node tools/connect-rig/both-ways.mjs
import { startHome, upload, desktop, cleanup, log, scratch, sleep } from './rig.mjs';
import { peer } from './peer.mjs';
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { analyse as measure, wavLeft } from './analyse.mjs';
const TAP = fs.readFileSync(new URL('./tap.js', import.meta.url), 'utf8');
process.chdir(path.dirname(fileURLToPath(import.meta.url)));
const SONG = 'rigsong01', DUR = 70;
const out = { runs: [] };
try {
  const h = await startHome();
  const tPeer = await h.pair('rig-phone'), tDesk = await h.pair('rig-desk');
  execFileSync('node', [fileURLToPath(new URL('./wav.mjs', import.meta.url)), scratch + '/code.wav', String(DUR)]);
  const SRC = wavLeft(scratch + '/code.wav');
  await upload(h.base, tPeer, SONG, scratch + '/code.wav', { title: 'Clock', artist: 'Rig', format: 'wav', duration: DUR, file: 'clock.wav' });
  const ph = peer(h.base, tPeer);
  const d = await desktop('a', h.base, tDesk);
  await d.pg.ev(TAP);
  const deskId = await d.pg.ev(`JSON.parse(localStorage.getItem('still-music-device-id'))`);
  for (let round = 0; round < (+process.env.ROUNDS || 1); round++) {
    // A: the phone plays, then sends the music to the desktop.
    const t0 = Date.now(), p0 = 4 + round * 12;
    log('peer claims', (await ph.report({ claim: true, track: SONG, queue: [SONG], qi: 0, pos: p0, posAt: t0, rate: 1, playing: true, handoffV: 1, dur: DUR, volume: 1 })).status);
    await sleep(2000);
    const tA = Date.now();
    log('transfer to desktop', (await ph.command({ to: deskId, action: 'transfer', value: 1 })).status);
    const ev = await ph.next((e) => e.event === 'session' && e.d.handoff && e.d.session.device.id === deskId, 6000);
    const hA = ev.d.handoff;
    log('accepted', JSON.stringify(hA), 'lead', hA.at - ev.at, 'ms; tap to claim', ev.at - tA, 'ms');
    await sleep(hA.at - Date.now() + 2800);
    let rows = await d.pg.ev('window.__tap.dump(6)');
    const A = measure(rows, SRC, hA, true);
    log('A phone->desktop', JSON.stringify(A));
    // B: the desktop sends it back, from its own menu.
    await sleep(500);
    ph.onCommand = async (c) => {
      if (c.action !== 'transfer' || !c.handoff) return;
      const now = Date.now(), p = c.handoff;
      const at = Math.max(p.at, now + 250), pos = p.pos + (at - p.at) / 1000;
      const r = await ph.report({ claim: true, track: SONG, queue: [SONG], qi: 0, pos: +(pos - (at - now) / 1000).toFixed(3), posAt: now, rate: 1, playing: true, handoffV: 1, dur: DUR, volume: 1,
        handoff: { id: p.id, from: p.from, run: p.run, at, pos: Math.round(pos * 1000) / 1000 } });
      log('peer timed claim', r.status, JSON.stringify(r.body));
    };
    const tB = Date.now();
    const clicked = await d.pg.ev(`(async () => {
      document.querySelector('#devBtn').click();
      await new Promise((r) => setTimeout(r, 300));
      const it = [...document.querySelectorAll('.menu [role=menuitem], .menu button, .menu .mi, .menu > *')].find((e) => /Rig phone/.test(e.textContent));
      if (!it) return document.querySelector('.menu')?.innerHTML.slice(0, 400) || 'no menu';
      it.click(); return 'clicked';
    })()`);
    log('menu', clicked);
    const evB = await ph.next((e) => e.event === 'session' && e.d.handoff && e.d.session.device.id === ph.id, 6000);
    const hB = evB.d.handoff;
    log('B accepted', JSON.stringify(hB), 'click to accept', evB.at - tB, 'ms');
    await sleep(hB.at - Date.now() + 2500);
    rows = await d.pg.ev('window.__tap.dump(6)');
    const B = measure(rows, SRC, hB, false);
    log('B desktop->phone', JSON.stringify(B));
    const st = await d.pg.ev(`({ paused: window.__decks.every((a) => a.paused) })`);
    log('desktop after B', JSON.stringify(st));
    const mv = await d.pg.ev('JSON.stringify(window.__moves?.at(-1))');
    log('receiver trace', mv);
    out.runs.push({ A, B, paused: st.paused, mv });
    ph.onCommand = null;
    await sleep(1000);
  }
} catch (e) { console.error(e); } finally { await cleanup(); }
