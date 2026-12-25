// Usage: node tools/connect-rig/other-paths.mjs
// The other paths: This computer picked on the desktop, older peers both ways, a revision alone.
import { startHome, upload, desktop, cleanup, log, scratch, sleep } from './rig.mjs';
import { peer } from './peer.mjs';
import { analyse as measure, wavLeft } from './analyse.mjs';
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import { fileURLToPath } from 'node:url';
const TAP = fs.readFileSync(new URL('./tap.js', import.meta.url), 'utf8');
const SONG = 'rigsong01', DUR = 60;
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
  const playing = () => d.pg.ev(`window.__decks.some((a) => !a.paused)`);
  const pick = (re) => d.pg.ev(`(async () => {
      document.querySelector('#devBtn').click();
      await new Promise((r) => setTimeout(r, 300));
      const it = [...document.querySelectorAll('.menu > *')].find((e) => ${re}.test(e.textContent));
      if (!it) return [...document.querySelectorAll('.menu > *')].map((e) => e.textContent).join(' | ');
      it.click(); return 'clicked';
    })()`);
  // 1. The phone plays (timed); This computer is picked on the desktop.
  await ph.report({ claim: true, track: SONG, queue: [SONG], qi: 0, pos: 4, posAt: Date.now(), rate: 1, playing: true, handoffV: 1, dur: DUR, volume: 1 });
  await sleep(2500);
  const t1 = Date.now();
  log('pick This computer', await pick('/This computer/'));
  const adv = await ph.next((e) => e.event === 'command' && e.d.action === 'handoff', 4000).catch(() => null);
  log('advice to the phone', adv ? JSON.stringify(adv.d.handoff) + ' after ' + (adv.at - t1) + ' ms' : 'none');
  const ev = await ph.next((e) => e.event === 'session' && e.d.handoff && e.d.session.device.id === deskId, 6000);
  log('accepted after', ev.at - t1, 'ms; same move as advised:', adv?.d.handoff.id === ev.d.handoff.id);
  await sleep(ev.d.handoff.at - Date.now() + 2800);
  log('self pick overlap', JSON.stringify(measure(await d.pg.ev('window.__tap.dump(6)'), SRC, ev.d.handoff, true)));
  // 2. A revision command alone, while the desktop plays: nothing changes.
  const r = await ph.command({ to: deskId, run: ev.d.session.device.run, action: 'handoff', handoff: { id: 'rig-revision-1', from: deskId, run: ev.d.session.device.run, at: Date.now() + 900, pos: 0 } });
  await sleep(2500);
  log('revision alone:', r.status, 'desktop still playing:', await playing(), 'still owner:', ph.session?.device?.id === deskId);
  // 3. An older phone takes it (a claim without a plan): the desktop fades out as before.
  await ph.report({ claim: true, track: SONG, queue: [SONG], qi: 0, pos: 20, posAt: Date.now(), playing: true, dur: DUR, volume: 1 });
  await sleep(150);
  const mid = await playing();
  await sleep(800);
  log('older phone claims: desktop playing 150 ms later', mid, ', 950 ms later', await playing());
  // 4. An older phone plays; the music moves to the desktop: today's start (play, then claim once heard).
  await sleep(1000);
  const t4 = Date.now();
  await ph.command({ to: deskId, action: 'transfer', value: 1 });
  const ev4 = await ph.next((e) => e.event === 'session' && e.d.session?.device?.id === deskId && e.at > t4, 6000);
  log('to the desktop from an older phone: claimed after', ev4.at - t4, 'ms, with a plan:', !!ev4.d.handoff, ', handoffV', ev4.d.session.handoffV);
  await sleep(1500);
  log('desktop playing', await playing());
} catch (e) { console.error(e); } finally { await cleanup(); }
