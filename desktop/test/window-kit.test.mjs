// What the shared Still kit does in Music's window, in a window nobody sees (window.mjs): its keys, the menu in
// text fields, the search field's x, scrollbars, menus, toasts and the way back from pages opened on the Packs page.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { electron, hold, place, sleep, start, until } from './window.mjs';

const skip = !electron ? 'no Electron near' : spawnSync('ffmpeg', ['-version']).status !== 0 ? 'no ffmpeg here' : false;

test('the window and its page do what every Still app does', { skip, timeout: 240000 }, async (t) => {
  const dir = await place(t);
  for (const name of ['Eins', 'Zwei']) {
    const r = spawnSync('ffmpeg', ['-v', 'error', '-f', 'lavfi', '-i', 'sine=f=440:d=30', '-b:a', '64k', '-metadata', `title=${name}`, '-metadata', 'artist=Ann', path.join(dir, `${name}.mp3`)], { encoding: 'utf8' });
    assert.equal(r.status, 0, r.stderr);
  }
  // A theme file as versions up to 0.9.25 wrote it.
  const profile = path.join(dir, 'profile');
  await fs.mkdir(profile, { recursive: true });
  await fs.writeFile(path.join(profile, 'window-theme'), 'light');
  const app = start(dir, { args: [path.join(dir, 'Eins.mp3'), path.join(dir, 'Zwei.mp3')] });
  t.after(app.stop);
  await hold(app);
  await app.until('the songs', () => { location.hash = '#/songs'; return document.querySelectorAll('.tr[data-id]').length === 2; });
  const key = async (name, code, modifiers = 0) => {
    for (const type of ['rawKeyDown', 'keyUp']) await app.send('Input.dispatchKeyEvent', { type, key: name, code: name, windowsVirtualKeyCode: code, modifiers });
    await sleep(150);
  };
  const mouse = async (x, y, button) => {
    await app.send('Input.dispatchMouseEvent', { type: 'mouseMoved', x, y });
    for (const type of ['mousePressed', 'mouseReleased']) await app.send('Input.dispatchMouseEvent', { type, x, y, button, clickCount: 1 });
    await sleep(250);
  };
  const middle = (sel) => app.run((sel) => { const r = document.querySelector(sel).getBoundingClientRect(); return [r.left + r.width / 2, r.top + r.height / 2]; }, sel);

  await t.test('a menu opened with the pointer lights no row, one opened with the keys its first', async () => {
    await mouse(...await middle('.tr[data-id]'), 'right');
    const by = () => app.run(() => ({ open: !document.querySelector('.menu').hidden, row: document.activeElement.matches('.menu button'), lit: !!document.querySelector('.menu .lit') }));
    const r = await by();
    assert.deepEqual([r.open, r.row], [true, false]);
    await key('ArrowDown', 40);
    assert.deepEqual(await by(), { open: true, row: true, lit: true });
    await key('Escape', 27);
    await app.run(() => { document.querySelector('.tr[data-id]').focus(); });
    await key('Shift', 16);
    await app.run(() => { const el = document.querySelector('.tr[data-id]'), r = el.getBoundingClientRect(); el.dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true, clientX: r.left + 40, clientY: r.top + 10 })); });
    assert.deepEqual(await by(), { open: true, row: true, lit: true });
    await key('Escape', 27);
  });

  await t.test('the search field has an x that empties it, and Escape empties it first', async () => {
    await app.run(() => { location.hash = '#/search/Eins'; });
    await app.until('the field', () => document.querySelector('#searchPage')?.value === 'Eins');
    assert.equal(await app.run(() => getComputedStyle(document.querySelector('#searchPage ~ .st-search-clear')).display !== 'none'), true);
    // Typed on: the page is drawn anew around the field, and the x is still there, once.
    await app.run(() => { const f = document.querySelector('#searchPage'); f.focus(); f.value = 'Ein'; f.dispatchEvent(new Event('input', { bubbles: true })); });
    assert.equal(await app.run(() => document.querySelectorAll('.st-search:has(#searchPage) .st-search-clear').length), 1);
    await key('Escape', 27);
    assert.ok(await app.until('emptied', () => !document.querySelector('#searchPage')?.value));
  });

  await t.test('a right click in a text field: the kit\'s menu, done by the window', async () => {
    await app.run(() => { location.hash = '#/search/Zwei'; });
    await app.until('the field', () => document.querySelector('#searchPage')?.value === 'Zwei');
    await sleep(700); // it glides to its place
    await mouse(...await middle('#searchPage'), 'right');
    const items = () => app.run(() => [...document.querySelectorAll('.st-menu [role^="menuitem"]')].map((b) => b.textContent.trim()));
    assert.ok((await items()).includes('Paste'), String(await items()));
    await app.run(() => { [...document.querySelectorAll('.st-menu [role^="menuitem"]')].find((b) => b.textContent.trim() === 'Select all').click(); });
    assert.ok(await app.until('all of it is chosen', () => { const f = document.querySelector('#searchPage'); return f.selectionStart === 0 && f.selectionEnd === 4; }));
  });

  await t.test('no key loads the page again', async () => {
    await app.run(() => { window.__same = true; });
    await key('r', 82, 2);
    await key('F5', 116);
    await sleep(400);
    assert.equal(await app.run(() => window.__same), true);
  });

  await t.test('from Packs to Layout or Gestures and back: Packs again, then the first page', async () => {
    const at = (hash) => app.until(hash, (hash) => location.hash === hash && document.querySelector('.set-host .st-settings-head, .set-host button'), hash);
    const back = () => app.run(() => { document.querySelector('.set-host .st-settings-close').click(); });
    await app.run(() => { location.hash = '#/settings'; });
    await at('#/settings');
    await app.run(() => { document.querySelector('[data-row="packs"]').click(); });
    await at('#/settings/packs');
    for (const [name, page] of [['Layout', 'layout'], ['Gestures and keys', 'about']]) {
      assert.ok(await app.until(name, (name) => { const b = [...document.querySelectorAll('.set-host button')].find((b) => b.querySelector('strong')?.textContent === name); b?.click(); return !!b; }, name));
      await at(`#/settings/${page}`);
      await sleep(300);
      await back();
      await at('#/settings/packs');
      await sleep(300);
    }
    await back();
    await at('#/settings');
  });

  await t.test('the looks Still brings along: a tile each, put on with their font under the app\'s own policy, and taken off', async () => {
    await app.run(() => { location.hash = '#/settings/packs'; });
    const names = await app.until('the tiles', () => { const t = [...document.querySelectorAll('.st-look[data-look]')].map((b) => b.dataset.look); return t.length > 7 && t; });
    const canvas = () => app.run(() => getComputedStyle(document.documentElement).getPropertyValue('--still-canvas').trim());
    await app.run(() => { window.StillUI.theme.set('dark'); });
    await app.until('dark', () => document.documentElement.dataset.stillTheme === 'dark' && window.stillPacks.look().colors.dark['still-canvas'].value === getComputedStyle(document.documentElement).getPropertyValue('--still-canvas').trim());
    const plain = await canvas();
    for (const id of names.slice(1)) {
      await app.run((id) => { document.querySelector(`.st-look[data-look="${id}"]`).click(); }, id);
      await app.until(`${id} is on`, (id) => window.stillPacks.list().some((p) => p.id === id && p.on), id);
      assert.equal(await app.run(() => window.stillPacks.list().filter((p) => p.on && p.id.startsWith('still.theme')).length), 1, 'one at a time');
    }
    assert.notEqual(await canvas(), plain);
    await app.run(() => document.fonts.ready.then(() => {}));
    assert.deepEqual(app.blocked, [], 'the policy stops nothing of it');
    await app.run(() => { document.querySelector('.st-look[data-look=""]').click(); });
    await app.until('Still again', () => !window.stillPacks.list().some((p) => p.on && p.id.startsWith('still.theme')));
    assert.equal(await canvas(), plain);
    await app.run(() => { window.StillUI.theme.set('oled'); });
  });

  await t.test('Base: the field on top has one x, Ctrl+L and Ctrl+K go to it, and Still\'s own layout comes back', async () => {
    await app.run(() => { window.stillPacks.setOn('app.still.base', true); location.hash = '#/'; });
    await app.until('Base', () => document.querySelector('#app').dataset.layout === 'base');
    for (const [name, code] of [['l', 76], ['k', 75]]) {
      await app.run(() => { document.activeElement?.blur(); location.hash = '#/songs'; });
      await sleep(300);
      await key(name, code, 2);
      assert.equal(await app.run(() => document.activeElement.id), 'search', `Ctrl+${name}`);
    }
    await app.run(() => { const f = document.querySelector('#search'); f.value = 'Eins'; f.dispatchEvent(new Event('input', { bubbles: true })); });
    const xs = () => app.run(() => [...document.querySelectorAll('.st-search:has(#search) button')].filter((b) => getComputedStyle(b).display !== 'none').length);
    assert.equal(await xs(), 1);
    await app.run(() => { document.querySelector('.st-search:has(#search) .st-search-clear').click(); });
    await app.until('empty, and still there', () => !document.querySelector('#search').value && document.activeElement.id === 'search' && location.hash.startsWith('#/search'));
    assert.equal(await xs(), 0);
    await app.run(() => { window.stillPacks.setOn('app.still.base', false); location.hash = '#/songs'; });
    await app.until('Still', () => document.querySelector('#app').dataset.layout !== 'base');
  });

  await t.test('scrollbars are the kit\'s and show only while something scrolls', async () => {
    const r = await app.run(() => ({ bars: document.documentElement.classList.contains('st-scroll-bar'), quiet: document.documentElement.dataset.stillBars }));
    assert.deepEqual(r, { bars: true, quiet: 'quiet' });
  });

  // A screen nobody sees is 1 by 1, so its size cannot be told here: window-shows.test.mjs and the kit's own tests have that.
  await t.test('the choice of the theme is there for the next start\'s first colour', async () => {
    const saved = async () => (await fs.readFile(path.join(profile, 'window-theme'), 'utf8')).trim();
    assert.equal(await saved(), 'oled', 'the page\'s own choice, once it is there');
    await app.run(() => { window.StillUI.theme.set('system'); });
    await until('the choice, not what it is just now', async () => (await saved()) === 'system');
  });
});
