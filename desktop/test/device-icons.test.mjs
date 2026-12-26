// An icon of your own for a device (app/device-icons.js): picked in Settings, Your devices, shown wherever the
// device is, kept by the home, and one picked elsewhere arrives. In a window nobody sees (window.mjs).
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { startHome, pairWith } from '../../server/test/home-fixture.mjs';
import { electron, hold, place, sleep, start } from './window.mjs';

const shots = process.env.STILL_SHOTS; // a folder: what the window shows on the way

test('picked here it is at home and on every mark, picked on the phone it comes here', { skip: !electron && 'no Electron near', timeout: 120000 }, async (t) => {
  const dir = await place(t);
  const home = await startHome(t);
  const phone = await pairWith(home.base, 'Pixel 9');
  const app = start(dir, { homes: home.base });
  t.after(app.stop);
  await hold(app);
  const shot = async (n) => shots && fs.writeFileSync(path.join(shots, `${n}.png`), Buffer.from((await app.send('Page.captureScreenshot', { format: 'png' })).data, 'base64'));
  await app.until('connected', () => JSON.parse(localStorage.getItem('still-music-home') || '{}').at > 0);
  await app.run(() => { location.hash = '#/settings/devices'; });
  const rows = () => app.run(() => [...document.querySelectorAll('.set-host [data-row^="icon:"]')].map((r) => [r.dataset.row, r.querySelector('strong').textContent, r.querySelector('small').textContent, r.querySelector('use').getAttribute('href')]));
  await app.until('the phone', () => !!document.querySelector('[data-row="icon:pixel 9"]'));
  const first = await rows();
  assert.equal(first.length, 3);
  assert.deepEqual(first[0], ['icon:*home', 'Test home', 'Your home', '#i-home']);
  assert.equal(first[1][2], 'This computer');
  await shot('rows');

  await app.run(() => document.querySelector('[data-row="icon:*home"]').click());
  await sleep(400);
  const grid = await app.run(() => { const m = document.querySelector('.menu .icon-pick'), r = m.parentElement.getBoundingClientRect(); return { n: m.querySelectorAll('.icon-grid button').length, on: [...m.querySelectorAll('[aria-checked="true"]')].map((b) => b.textContent), inside: r.left >= 0 && r.right <= innerWidth && r.bottom <= innerHeight }; });
  assert.deepEqual(grid, { n: 24, on: ['Automatic'], inside: true });
  await shot('pick');
  // With the keys: from Automatic up to the last row, along it, and Enter.
  const key = (k) => app.run((k) => document.activeElement.dispatchEvent(new KeyboardEvent('keydown', { key: k, bubbles: true, cancelable: true })), k);
  await app.run(() => document.querySelector('.icon-auto').focus());
  await key('ArrowUp'); await key('ArrowRight');
  assert.equal(await app.run(() => document.activeElement.dataset.icon), 'cafe', 'one row up, one along');
  await app.run(() => document.querySelector('.icon-grid [data-icon="castle"]').click());
  await app.until('the row shows it', () => document.querySelector('[data-row="icon:*home"] use').getAttribute('href') === '#i-castle');
  for (let i = 0; i < 50 && !(await phone.library()).icons['*home']; i++) await sleep(100);
  assert.equal((await phone.library()).icons['*home'].icon, 'castle');
  await app.until('nothing left to send', () => localStorage.getItem('still-music-device-icons-out') === '{}');

  await phone.ask('/api/changes', { icons: { 'pixel 9': { icon: 'star', at: Date.now() }, '*home': { icon: 'village', at: Date.now() + 5 } } });
  await app.until('the phone\'s pick', () => document.querySelector('[data-row="icon:pixel 9"] use').getAttribute('href') === '#i-star');
  assert.equal((await rows())[0][3], '#i-village');
  await app.run(() => document.querySelector('[data-row="icon:pixel 9"]').click());
  await sleep(400);
  await shot('picked');
  await app.run(() => document.querySelector('.icon-auto').click());
  await app.until('automatic again', () => document.querySelector('[data-row="icon:pixel 9"] use').getAttribute('href') !== '#i-star');
  assert.deepEqual(app.errors, []);
});
