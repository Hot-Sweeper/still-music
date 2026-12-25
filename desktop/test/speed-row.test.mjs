// The two sliders in the player (app/speed-row.js) under a hand, the wheel and the keys, on a stand in for the page.
import test from 'node:test';
import assert from 'node:assert/strict';

// The knob's spring comes from gestures.js, which asks the window about motion.
globalThis.matchMedia = () => ({ matches: false, addEventListener() {} });
globalThis.KeyboardEvent = class { constructor(type, o) { Object.assign(this, o, { type }); } };
globalThis.addEventListener = globalThis.removeEventListener = () => {};
const { createSpeedRow } = await import('../../app/speed-row.js');

const list = () => { const s = new Set(); return { add: (c) => s.add(c), remove: (c) => s.delete(c), toggle: (c, on) => (on ? s.add(c) : s.delete(c)), has: (c) => s.has(c) }; };
/** The row's box: its sliders, their values, and the events a person makes. */
function row() {
  const heard = {}, moved = [], els = {};
  for (const k of ['speed', 'reverb']) {
    const attrs = {}, css = {};
    const range = { value: 0, attrs, css, style: { setProperty: (p, v) => { css[p] = v; } }, setAttribute: (a, v) => { attrs[a] = v; }, closest: () => el };
    const out = { textContent: '' };
    const el = { dataset: { fx: k }, hidden: false, classList: list(), querySelector: (s) => (s === 'input' ? range : out) };
    els[k] = { el, range, out };
  }
  const passed = [];
  const box = { offsetParent: null, dispatchEvent: (e) => passed.push(e.key), innerHTML: '', querySelector: (s) => els[/"(\w+)"/.exec(s)[1]].el, addEventListener: (t, f) => { heard[t] = f; } };
  const r = createSpeedRow(box, { words: { speed: 'Speed', reverb: 'Reverb', hint: (k) => `${k} back`, percent: (n) => `${n}%` }, move: (k, v) => moved.push([k, v]) });
  let at = 0;
  const say = (type, k, e = {}) => { let stopped = false; heard[type]({ target: els[k].range, timeStamp: at += 10, deltaX: 0, deltaMode: 0, button: 0, preventDefault() { stopped = true; }, stopPropagation() {}, ...e }); return stopped; };
  return { ...r, els, box, passed, say, take: () => moved.splice(0), key: (k, key, e) => say('keydown', k, { key, ...e }), wheel: (k, deltaY, e) => say('wheel', k, { deltaY, ...e }), drag(k, v) { els[k].range.value = v; say('input', k); }, wait: (ms) => { at += ms; } };
}

test('the value is written while a slider is away from its default, with a tick at 1.00x', () => {
  const r = row();
  assert.match(r.box.innerHTML, /data-fx="speed"[\s\S]*--f:0\.5[\s\S]*data-fx="reverb"/);
  assert.equal(r.box.innerHTML.match(/--f:/g).length, 1, 'the reverb starts at its end and needs none');
  r.paint({ speed: 1, reverb: 0 });
  assert.equal(r.els.speed.el.classList.has('on') || r.els.reverb.el.classList.has('on'), false);
  r.paint({ speed: .85, reverb: .4 });
  assert.deepEqual([r.els.speed.out.textContent, r.els.reverb.out.textContent], ['0.85x', '40%']);
  assert.ok(r.els.speed.el.classList.has('on') && r.els.reverb.el.classList.has('on'));
  assert.equal(r.els.speed.range.attrs['aria-valuetext'], '0.85x');
  assert.equal(r.els.speed.range.attrs['aria-description'], 'speed back');
  // The fill runs from 1.00x to the knob, the reverb's from the very start.
  assert.match(r.els.speed.range.css['--from'], /0\.35/); assert.match(r.els.speed.range.css['--to'], /0\.5/);
  assert.equal(r.els.reverb.range.css['--from'], '0%');
  r.paint({ speed: 1, reverb: .4 }, { reverbs: false });
  assert.equal(r.els.reverb.el.hidden, true);
  assert.deepEqual(r.take(), [], 'showing is not moving');
});

test('a hand: steps of 0.05, whole percents that catch at the ends, double click goes back', () => {
  const r = row();
  r.paint({ speed: 1, reverb: 0 });
  r.drag('speed', .8312); r.drag('speed', .8401);
  assert.deepEqual(r.take(), [['speed', .85]], 'the same step is said once');
  assert.equal(r.els.speed.range.value, .85, 'the knob sits on its step');
  r.drag('reverb', .413); r.drag('reverb', .013); r.drag('reverb', .99);
  assert.deepEqual(r.take(), [['reverb', .41], ['reverb', 0], ['reverb', 1]]);
  r.say('dblclick', 'reverb'); r.say('dblclick', 'speed');
  assert.deepEqual(r.take(), [['reverb', 0], ['speed', 1]]);
});

test('the wheel and the arrow keys go in steps of 0.05 and 5 %, and stop at the ends', () => {
  const r = row();
  r.paint({ speed: 1, reverb: 0 });
  assert.equal(r.wheel('speed', -120), true, 'the page behind does not scroll');
  r.wheel('speed', 120); r.wheel('speed', 120); r.wheel('reverb', -120); r.wheel('reverb', 120);
  assert.deepEqual(r.take(), [['speed', 1.05], ['speed', 1], ['speed', .95], ['reverb', .05], ['reverb', 0]]);
  assert.ok(r.els.speed.el.classList.has('held'), 'and the value shows meanwhile');
  // A touchpad's small moves add up to one step; a pause or a turn begins anew.
  for (let i = 0; i < 9; i++) r.wheel('speed', 5);
  assert.deepEqual(r.take(), [['speed', .9]]);
  r.wheel('speed', 30); r.wait(400); r.wheel('speed', 30);
  assert.deepEqual(r.take(), []);
  // Zoom and sideways are not for the slider.
  assert.equal(r.wheel('speed', -120, { ctrlKey: true }) || r.wheel('speed', 5, { deltaX: 40 }), false);
  for (const [k, key] of [['speed', 'ArrowRight'], ['speed', 'ArrowDown'], ['speed', 'Home'], ['speed', 'ArrowLeft'], ['speed', 'End'], ['speed', 'Backspace'], ['reverb', 'ArrowUp'], ['reverb', 'End'], ['reverb', 'Delete']]) r.key(k, key);
  assert.deepEqual(r.take(), [['speed', .95], ['speed', .9], ['speed', .5], ['speed', 1.5], ['speed', 1], ['reverb', .05], ['reverb', 1], ['reverb', 0]]);
  // The click that moved it left the focus here: Space still pauses.
  r.key('speed', ' ');
  assert.deepEqual([r.passed, r.take()], [[' '], []]);
  assert.equal(r.key('speed', 'ArrowRight', { ctrlKey: true }), false, 'Ctrl and an arrow is the player\'s own');
});
