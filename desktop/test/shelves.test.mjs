// Home's rows show as many tiles as fit and clip the rest (app.css .shelf.one): what is out of sight takes no focus.
import test from 'node:test';
import assert from 'node:assert/strict';
import { run } from './app-source.mjs';

const tile = (offsetTop) => ({ offsetTop, inert: false });
function row(tops, all = null) {
  const children = tops.map(tile);
  return { children, previousElementSibling: { querySelector: () => all } };
}
const fit = (shelves, { base = false, narrow = false } = {}) => run(['fitShelves'], { isBase: () => base, phone: () => narrow, $$: () => shelves }).fitShelves();

test('tiles under the edge of their row are left out by Tab, and back once there is room', () => {
  const shelf = row([0, 0, 0, 220, 220]);
  fit([shelf]);
  assert.deepEqual(shelf.children.map((t) => t.inert), [false, false, false, true, true], 'also in Still\'s own layout');
  for (const t of shelf.children) t.offsetTop = 0;
  fit([shelf]);
  assert.ok(shelf.children.every((t) => !t.inert));
});

test('the phone layout scrolls its rows, nothing is out of reach', () => {
  const shelf = row([0, 220]);
  fit([shelf], { narrow: true });
  assert.ok(shelf.children.every((t) => !t.inert));
});

test('Show all is there only where a row has more', () => {
  const all = {}, few = {};
  fit([row([0, 220], all), row([0, 0], few)], { base: true });
  assert.deepEqual([all.hidden, few.hidden], [false, true]);
});

test('a cover fading out stays outside keyboard focus while shelves are fitted again', () => {
  const shelf = row([0, 0, 220]);
  const leaving = { offsetTop: 0, inert: true, classList: { contains: c => c === 'swap-ghost' } };
  shelf.children.splice(1, 0, leaving);
  fit([shelf]);
  assert.equal(leaving.inert, true);
  assert.deepEqual(shelf.children.filter(t => t !== leaving).map(t => t.inert), [false, false, true]);
});
