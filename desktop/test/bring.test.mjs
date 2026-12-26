// Bring your music over (app/bring.js): what counts as something to bring, what is picked at first, and the
// page itself in the real window, with no home and no way out: it says what is wrong and keeps going.
// Run: node --test desktop/test/
import test from 'node:test';
import assert from 'node:assert/strict';
import { electron, hold, place, start } from './window.mjs';
globalThis.window ||= {}; globalThis.localStorage ||= { getItem: () => null, setItem() {} };

const skip = !electron && 'no Electron here';

test('a first start asks for the Spotify profile, and a wrong paste is answered', { skip }, async (t) => {
  const dir = await place(t);
  const app = start(dir);
  t.after(() => app.stop());
  await hold(app);
  await app.until('the field on the first start', () => !!document.querySelector('.empty-state #bringField'));
  const paste = (text) => app.run((x) => {
    const f = document.getElementById('bringField'), d = new DataTransfer();
    f.value = '';
    d.setData('text', x);
    if (f.dispatchEvent(new ClipboardEvent('paste', { clipboardData: d, bubbles: true, cancelable: true }))) f.value = x;
  }, text);
  await paste('just some words');
  await app.run(() => document.querySelector('.empty-state [data-bring="look"]').click());
  await app.until('it says that is no link', () => location.hash === '#/bring' && document.getElementById('bringSays').textContent.length > 0);
  // The three ways in are explained as long as nothing is there to pick.
  assert.equal(await app.run(() => document.querySelectorAll('.bring-how').length), 3);
  assert.equal(await app.run(() => document.querySelectorAll('.bring-bar').length), 0);
  await paste('https://spotify.link/abc');
  assert.deepEqual(app.errors, []);
});
