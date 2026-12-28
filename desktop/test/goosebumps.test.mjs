// The goosebumps star: there without being switched on, in every width of the bar that has room, and also while
// another device plays, whose pair it keeps. In a window nobody sees (window.mjs), with a phone that is only pretended.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { startHome, pairWith } from '../../server/test/home-fixture.mjs';
import { electron, hold, place, sleep, start } from './window.mjs';

const skip = !electron ? 'no Electron near' : spawnSync('ffmpeg', ['-version']).status !== 0 ? 'no ffmpeg here' : false;
const song = (dir, title) => assert.equal(spawnSync('ffmpeg', ['-v', 'error', '-f', 'lavfi', '-i', 'sine=f=440:d=60', '-b:a', '64k', '-metadata', `title=${title}`, '-metadata', 'artist=Ann', path.join(dir, `${title}.mp3`)]).status, 0);

test('the star is there on its own, and keeps the pair of the device that plays', { skip, timeout: 180000 }, async (t) => {
  const dir = await place(t);
  const home = await startHome(t, async (music) => { for (const s of ['First', 'Second', 'Third']) song(music, s); });
  const phone = await pairWith(home.base, 'Phone');
  await phone.scan();
  const tracks = (await phone.library()).tracks;
  const id = (title) => tracks.find((x) => x.title === title).id;
  const app = start(dir, { homes: home.base });
  t.after(app.stop);
  await hold(app);
  await app.until('the songs', () => { if (location.hash !== '#/songs') location.hash = '#/songs'; return document.querySelectorAll('.tr[data-id]').length === 3; });

  // The phone opens its line and says it plays Second, after First.
  const line = new AbortController();
  t.after(() => line.abort());
  const live = await fetch(`${home.base}/api/live?id=phone-1234&name=Phone&kind=phone&run=r1`, { headers: phone.headers, signal: line.signal });
  (async () => { try { for await (const _ of live.body); } catch { /* closed at the end */ } })();
  const queue = [id('First'), id('Second'), id('Third')];
  const says = (qi) => fetch(`${home.base}/api/session`, { method: 'PUT', headers: phone.headers, body: JSON.stringify({
    id: 'phone-1234', run: 'r1', name: 'Phone', kind: 'phone', claim: true, track: queue[qi], qi, pos: 5, dur: 60, playing: true, shuffle: false, repeat: false, volume: 1, queue, ctx: null, order: null }) }).then((r) => assert.ok(r.ok, String(r.status)));
  await says(1);
  await app.until('Second, on the phone', () => /Second/.test(document.querySelector('#pTitle').textContent) && !document.querySelector('#devBtn').hidden);

  for (const width of [920, 1108, 1280, 1920]) {
    await app.send('Emulation.setDeviceMetricsOverride', { width, height: 800, deviceScaleFactor: 1, mobile: false });
    await sleep(200);
    const at = await app.run(() => { const r = document.querySelector('#pHit').getBoundingClientRect(); return { w: r.width, hit: document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2)?.closest('button')?.id }; });
    assert.ok(at.w >= 24 && at.hit === 'pHit', `${width}: ${JSON.stringify(at)}`);
    if (process.env.STAR_SHOTS) fs.writeFileSync(path.join(process.env.STAR_SHOTS, `bar-${width}.png`), Buffer.from((await app.send('Page.captureScreenshot', { format: 'png' })).data, 'base64'));
  }
  await app.run(() => document.querySelector('#pHit').click());
  await app.until('it is filled and says so', () => document.querySelector('#pHit').getAttribute('aria-pressed') === 'true' && /Second.*First/.test(document.querySelector('#toast.on')?.textContent));
  if (process.env.STAR_SHOTS) fs.writeFileSync(path.join(process.env.STAR_SHOTS, 'kept.png'), Buffer.from((await app.send('Page.captureScreenshot', { format: 'png' })).data, 'base64'));
  let hits;
  for (let i = 0; i < 100 && !hits; i++) { await sleep(100); hits = Object.entries((await phone.library()).hits || {}).filter(([, h]) => h.on).map(([k]) => k); if (!hits.length) hits = null; }
  assert.deepEqual(hits, [`${id('First')}>${id('Second')}`], 'the moment is at home');
  // The next song starts a moment of its own.
  await says(2);
  await app.until('Third, not kept yet', () => /Third/.test(document.querySelector('#pTitle').textContent) && document.querySelector('#pHit').getAttribute('aria-pressed') === 'false');
  // Settings, first page: the switch takes it away and brings it back.
  await app.run(() => { location.hash = '#/settings'; });
  const flip = () => app.until('the switch', () => { const b = document.querySelector('[data-row="hits-button"], [data-key="hits-button"]') || [...document.querySelectorAll('[role="switch"]')].find((x) => /Goosebumps button/.test(x.textContent)); b?.click(); return !!b; });
  await flip();
  await app.until('it is gone', () => document.querySelector('#pHit').hidden);
  if (process.env.STAR_SHOTS) fs.writeFileSync(path.join(process.env.STAR_SHOTS, 'settings.png'), Buffer.from((await app.send('Page.captureScreenshot', { format: 'png' })).data, 'base64'));
  await flip();
  await app.until('it is back', () => !document.querySelector('#pHit').hidden);
});
