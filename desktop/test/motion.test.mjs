// Motion (DESIGN.md, What a press brings, What a hover brings): the glyphs that live, long lists that
// glide, rows on their way out that morph() steps over, and the seek line's run.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { run } from './app-source.mjs';

// change.js and glyphs.js read the page's tokens and motion setting when they load.
globalThis.matchMedia ??= () => ({ matches: false, addEventListener() {} });
globalThis.document ??= { documentElement: {} };
globalThis.getComputedStyle ??= () => ({ getPropertyValue: () => '' });
const { waves, turnTo } = await import('../../app/glyphs.js');
const { glidePlan, rowsNear, rowKey, shelfPlan, shelfSpring, shelfTravel, shelfTravelMs, shelfPassDelay, tileDelays } = await import('../../app/change.js');
const css = fs.readFileSync(new URL('../../app/app.css', import.meta.url), 'utf8');
const glyphs = fs.readFileSync(new URL('../../app/glyphs.js', import.meta.url), 'utf8');

test('the speaker opens each wave over its own part of the level', () => {
  assert.deepEqual(waves(0).map((w) => +w.toFixed(2)), [0, 0]);
  assert.ok(waves(.05)[0] >= .12, 'a little sound shows a little wave');
  assert.equal(waves(.2)[0], 1);
  assert.equal(waves(.3)[1], 0);
  assert.equal(waves(.5)[1], .5);
  assert.deepEqual(waves(1), [1, 1]);
});

test('repeat turns another half turn on every change, and not on a paint that changes nothing', () => {
  assert.equal(turnTo(0, undefined, 'off'), 0, 'the first paint moves nothing');
  assert.equal(turnTo(180, 'all', 'all'), 180);
  let deg = 0, was;
  for (const s of ['off', 'all', 'one', 'off', 'all']) { deg = turnTo(deg, was, s); was = s; }
  assert.equal(deg % 180, 0);
  assert.equal(deg, 720);
});

test('a pack that draws one of these icons shows its own, and our parts hide', () => {
  assert.match(glyphs, /__siBy/);
  assert.match(css, /\.gl-host:not\(\.gl-live\) \.gl|\.gl-host\.gl-live > use/);
});

/** A row as rowsNear measures it. */
const row = (top, h = 40, ghost = false) => ({ classList: { contains: (c) => ghost && c === 'swap-ghost' }, getBoundingClientRect: () => ({ top, bottom: top + h }) });

test('a long list is measured only near what shows, found by halving', () => {
  const kids = Array.from({ length: 3000 }, (_, i) => row(i * 40 - 20000));
  let looked = 0;
  for (const k of kids) { const g = k.getBoundingClientRect; k.getBoundingClientRect = () => { looked++; return g(); }; }
  const near = rowsNear({ children: kids }, 0, 800);
  assert.equal(near.length, 20);
  assert.equal(near[0][1].top, 0);
  assert.ok(looked < 60, `looked at ${looked} rows of 3000`);
});

test('rows on their way out are no rows of the list', () => {
  const kids = [row(0, 40, true), row(0), row(40, 40, true), row(40)];
  assert.equal(rowsNear({ children: kids }, 0, 100).length, 2);
});

test('the glide plan: rows that stayed glide, new ones come, gone ones go, and come along with the rest', () => {
  const first = [{ k: 'a', x: 0, y: 0, vis: true }, { k: 'b', x: 0, y: 40, vis: true }, { k: 'c', x: 0, y: 80, vis: true }, { k: 'd', x: 0, y: 120, vis: false }];
  const now = [{ k: 'a', x: 0, y: 0, vis: true }, { k: 'c', x: 0, y: 40, vis: true }, { k: 'd', x: 0, y: 80, vis: true }, { k: 'e', x: 0, y: 120, vis: true }];
  const p = glidePlan(first, now);
  assert.deepEqual(p.move.map((m) => [m.k, m.dy]), [['c', 40], ['d', 40]]);
  assert.deepEqual(p.come.map((n) => n.k), ['e']);
  assert.deepEqual(p.go.map((f) => f.k), ['b']);
  assert.equal(p.shift, -40, 'rows moved up 40 px, a new row at the bottom comes up with them');
  assert.deepEqual(glidePlan(first, first), { move: [], come: [], go: [], shift: 0 }, 'nothing changed, nothing moves');
});

test('a row goes by its own key, else by its song', () => {
  const el = (a) => ({ getAttribute: (k) => a[k] ?? null });
  assert.equal(rowKey(el({ 'data-key': 'p1', 'data-id': 's1' })), 'p1');
  assert.equal(rowKey(el({ 'data-id': 's1' })), 's1');
});

// morph() as the page uses it, on a small stand-in for the DOM.
class N {
  constructor(key, ghost = false) { this.nodeType = 1; this.key = key; this.ghost = ghost; this.kids = []; this.parent = null; this.classList = { contains: (c) => c === 'swap-ghost' && this.ghost }; this.attributes = []; }
  getAttribute(k) { return k === 'data-key' ? this.key : null; }
  get children() { return this.kids; }
  get firstChild() { return this.kids[0] ?? null; }
  get childNodes() { return this.kids; }
  get nextSibling() { const s = this.parent?.kids; return s ? s[s.indexOf(this) + 1] ?? null : null; }
  insertBefore(n, ref) { n.remove(); n.parent = this; ref ? this.kids.splice(this.kids.indexOf(ref), 0, n) : this.kids.push(n); return n; }
  appendChild(n) { return this.insertBefore(n, null); }
  remove() { if (this.parent) { this.parent.kids.splice(this.parent.kids.indexOf(this), 1); this.parent = null; } }
  isEqualNode(o) { return o.key === this.key; }
}
test('morph steps over rows on their way out: they are never kept as a row, nor removed early', () => {
  const src = fs.readFileSync(new URL('../../app/app.js', import.meta.url), 'utf8');
  assert.match(src, /const k = isGhost\(c\) \? null : keyOf\(c\)/);
  const { isGhost, pastGhosts } = run(['isGhost', 'pastGhosts'], {});
  const box = new N(null);
  for (const n of [new N('a', true), new N('b'), new N('c', true), new N('d')]) box.appendChild(n);
  assert.equal(pastGhosts(box.firstChild).key, 'b');
  assert.equal(pastGhosts(box.kids[1].nextSibling).key, 'd');
  assert.equal(box.kids.filter(isGhost).length, 2);
  assert.equal(isGhost({ nodeType: 3 }), false);
});

test('the seek line runs to a jump on the spring and follows playback exactly', () => {
  const { seekRun } = run(['seekRun'], {});
  const R = { last: null, at: 0, off: 0, v: 0, t0: 0 };
  // playback: small steps are followed 1:1
  for (let t = 0, p = .1; t < 200; t += 16, p += .001) assert.equal(seekRun(R, p, t), p);
  // a jump from about .113 to .6: the line starts where it was and runs there
  const at = seekRun(R, .6, 208);
  assert.ok(Math.abs(at - .113) < .01, `starts where it showed (${at})`);
  let last = at, t = 208;
  for (; t < 208 + 450; t += 16) { const s = seekRun(R, .6, t); assert.ok(s >= last - 1e-9, 'never goes back'); assert.ok(s <= .6 + 1e-9, 'never past'); last = s; }
  assert.ok(Math.abs(last - .6) < .002, `arrived (${last})`);
  // reduced motion: right at once
  const Q = { last: .1, at: 0, off: 0, v: 0, t0: 0 };
  assert.equal(seekRun(Q, .8, 16, true), .8);
  // after a pause in drawing (a hidden window) it is simply right
  const H = { last: .1, at: 0, off: 0, v: 0, t0: 0 };
  assert.equal(seekRun(H, .8, 5000), .8);
});

test('round buttons open by their radius and leave together, quicker', () => {
  assert.ok(css.includes('--r 250ms var(--ease) var(--play-wait, 30ms)'));
  assert.ok(css.includes('scale 250ms var(--ease) var(--gem-wait, 90ms)'));
  assert.ok(css.includes('stroke-width: var(--pp-stroke); transition: d 300ms'));
  assert.doesNotMatch(css, /--ease-pop/);
});

test('shelves move only displaced tiles, nearest first; newcomers and removals retain identity', () => {
  const row = (keys) => keys.map((k, i) => ({ k, x: i * 180, y: 0, vis: true }));
  const first = row(['a', 'b', 'c', 'd', 'e', 'f']);
  const p = shelfPlan(first, row(['e', 'a', 'b', 'c', 'd', 'f']));
  assert.deepEqual(p.move.map(x => x.k), ['e', 'a', 'b', 'c', 'd']);
  assert.equal(p.come.length + p.go.length, 0);
  const n = shelfPlan(first, row(['new', 'a', 'b', 'c', 'd', 'e']));
  assert.deepEqual(n.come.map(x => x.k), ['new']);
  assert.deepEqual(n.go.map(x => x.k), ['f']);
});

test('an interrupted strip spring carries position and velocity without resetting', () => {
  const a = shelfSpring(-180, 0, .1);
  const b = shelfSpring(a.x, a.v, .05), c = shelfSpring(-180, 0, .15);
  assert.ok(Math.abs(b.x - c.x) < 1e-8);
  assert.ok(Math.abs(b.v - c.v) < 1e-8);
  assert.ok(Math.abs(shelfSpring(-180, 0, .48).x) < .1);
});

test('the entry corner leads continuously, the middle slightly favours Play', () => {
  const g = tileDelays(10, 10, 200, 200), p = tileDelays(190, 190, 200, 200), m = tileDelays(100, 100, 200, 200);
  assert.ok(g.gem < g.play); assert.ok(p.play < p.gem); assert.ok(m.play < m.gem);
  for (let x = 0; x < 200; x++) assert.ok(Math.abs(tileDelays(x, 100, 200, 200).gem - tileDelays(x+1, 100, 200, 200).gem) < 2);
});


test('a cover starts softly, takes its time over distance and lands with one small swing', () => {
  assert.equal(shelfTravelMs(1), 420); assert.equal(shelfTravelMs(4), 480); assert.equal(shelfTravelMs(9), 520);
  assert.ok(720 - shelfTravel(720, 0, .04, 480).x < 30, 'the fifth tile has not crossed a place after 40 ms');
  assert.ok(1620 - shelfTravel(1620, 0, .04, 520).x < 50, 'even a tenth tile can be followed');
  assert.ok(Math.abs(shelfTravel(720, 0, .48, 480).x) < .001);
  let min = 0;
  for (let t = 0; t <= .48; t += .004) min = Math.min(min, shelfTravel(720, 0, t, 480).x);
  assert.ok(min < -2.5 && min >= -3.001);
  const a = shelfTravel(720, -1400, 0, 480), b = shelfTravel(720, -1400, .00001, 480);
  assert.equal(a.x, 720); assert.equal(a.v, -1400);
  assert.ok(Math.abs((b.x - a.x) / .00001 - a.v) < 1);
});

test('neighbours make room from the travelling cover towards its destination', () => {
  const delays = [.25, .5, .75, 1].map(p => shelfPassDelay(p, 480));
  assert.ok(delays.every(d => d >= 60 && d <= 220));
  assert.ok(delays.every((d,i) => !i || d >= delays[i-1]));
});
