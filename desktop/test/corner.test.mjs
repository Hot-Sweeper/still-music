// The window's controls in the top right corner stay while the pointer is there, up to the very edge
// (December 2026: they came and went, because the strip that moves the window lay over them and the
// system keeps the pointer to itself over it).
import test from 'node:test';
import assert from 'node:assert/strict';
import { electron, start, hold, place, sleep, until } from './window.mjs';

test('the controls stay in the very corner and go when the pointer does', { skip: !electron && 'no Electron here', timeout: 120000 }, async (t) => {
  const app = start(await place(t));
  t.after(() => app.stop());
  await hold(app);
  await until('the page', () => app.run(() => !!document.querySelector('.top .close-control')));
  const at = await app.run(() => {
    const c = document.querySelector('.top .top-controls').getBoundingClientRect();
    const g = document.querySelector('.win-grab').getBoundingClientRect();
    return { left: c.left, w: innerWidth, grab: g.right, high: g.height };
  });
  assert.ok(at.grab > 300 && at.high > 0, 'a strip still moves the window');
  assert.ok(at.grab <= at.left, `the strip ends (${at.grab}) before the controls begin (${at.left})`);
  const out = () => app.run(() => document.querySelector('#app').classList.contains('bar-open'));
  const move = (x, y) => app.send('Input.dispatchMouseEvent', { type: 'mouseMoved', x, y });
  const leave = (x, y) => app.run((x, y) => { document.documentElement.dispatchEvent(new MouseEvent('mouseleave', { clientX: x, clientY: y })); }, x, y);

  await move(400, 400);
  await move(at.w - 1, 0);
  await until('the controls', out);
  await sleep(700);
  assert.ok(await out(), 'still there at the very edge');
  await leave(at.w - 1, 0); // onto the window's resize edge, or the system's bar above
  await sleep(1500);
  assert.ok(await out(), 'still there past the edge');
  await leave(at.grab - 20, 5); // away along the strip that moves the window
  await until('the controls to go', async () => !(await out()), 5000);
  await move(at.w - 1, 0);
  await until('the controls again', out);
  await move(400, 400);
  await until('the controls to go again', async () => !(await out()), 5000);
});
