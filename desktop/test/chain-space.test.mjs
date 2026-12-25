// The listener's own reverb in the sound chain (app/chain.js), with stand ins for Web Audio and for space.js:
// when each deck's place is told what, that at 0 the wiring is exactly the one without it, and the clip guard.
import test from 'node:test';
import assert from 'node:assert/strict';
import { createChain } from '../../app/chain.js';

const param = (value) => { const p = { value, curves: [] }; for (const k of ['setValueAtTime', 'linearRampToValueAtTime', 'setTargetAtTime', 'cancelScheduledValues']) p[k] = (v) => { if (k === 'setValueAtTime') p.value = v; return p; }; p.setValueCurveAtTime = (c) => { p.curves.push(c); return p; }; return p; };
/** Nodes that only remember what they feed. */
function context() {
  let n = 0;
  const node = (kind) => {
    const links = new Set();
    return { kind: `${kind}${n++}`, links, gain: param(1), frequency: param(0), Q: param(0), delayTime: param(0),
      connect(to) { links.add(to); return to; }, disconnect(to) { if (to) links.delete(to); else links.clear(); } };
  };
  const ctx = { currentTime: 0, sampleRate: 100, state: 'running', destination: node('out'), createBuffer: (c, len) => ({ getChannelData: () => new Float32Array(len) }) };
  for (const k of ['Gain', 'BiquadFilter', 'WaveShaper', 'Analyser', 'ChannelSplitter', 'ChannelMerger', 'IIRFilter', 'Delay', 'Convolver']) ctx[`create${k}`] = () => node(k);
  return { ctx, node };
}
function setup({ spaces = true, opts = {}, prepare = null, soon = false } = {}) {
  const { ctx, node } = context(), said = [], timers = [];
  const deck = (name) => ({ name, paused: true, play() { this.paused = false; return Promise.resolve(); }, pause() { this.paused = true; } });
  const decks = [deck('a'), deck('b')];
  let nodes, n = 0;
  const chain = createChain(decks, { level: false, guard: false, soft: false, ...opts }, {
    context: ctx, source: () => node('src'), built: (x) => { nodes = x; },
    later: (f, ms) => { timers.push({ f, ms }); return timers.length; }, cancel: (id) => { if (timers[id - 1]) timers[id - 1].f = null; },
    ...(spaces && { spaces: () => ({ make(from, to) { from.connect(to); const d = 'ab'[n++]; return { set: (v, ms) => said.push([d, v.amount, ms]), clear: () => said.push([d, 'clear']) }; }, ...(prepare && { prepare }) }), spaceSoon: () => soon }),
  });
  const run = () => { for (const t of timers.splice(0)) t.f?.(); };
  return { chain, decks, said, take: () => said.splice(0), run, timers, guard: () => nodes.bus.links.has(nodes.guardIn), get nodes() { return nodes; } };
}
const fx = (amount, speed = 1) => ({ amount, speed, keepPitch: false });

test('at no reverb the wiring is the one without the feature, guard and all', () => {
  const shape = (s) => {
    s.chain.space(s.decks[0], fx(0), 0);
    s.chain.start();
    s.chain.space(s.decks[0], fx(0, .8));
    s.run();
    return s.nodes.decks.map((d) => [...d.mix.links].map((x) => x === s.nodes.bus)).concat([[...s.nodes.bus.links].map((x) => x === s.nodes.fade)]);
  };
  assert.deepEqual(shape(setup()), shape(setup({ spaces: false })));
  const s = setup();
  s.chain.start();
  assert.equal(s.guard(), false);
});

test('the clip guard is in while a song has reverb, and out only after it has glided away', () => {
  const s = setup();
  s.chain.start();
  s.chain.space(s.decks[0], fx(.4));
  assert.equal(s.guard(), true);
  s.chain.space(s.decks[0], fx(0));
  assert.equal(s.guard(), true, 'not while the reverb still sinks');
  s.run();
  assert.equal(s.guard(), false);
  // Up again before it went: it never leaves.
  s.chain.space(s.decks[0], fx(.4)); s.chain.space(s.decks[0], fx(0)); s.chain.space(s.decks[0], fx(.2));
  s.run();
  assert.equal(s.guard(), true);
  // With loudness evened out it is always in, so nothing is rewired while the sound plays.
  const l = setup({ opts: { level: true } });
  l.chain.start();
  let cuts = 0; const off = l.nodes.bus.disconnect; l.nodes.bus.disconnect = (...a) => { cuts++; return off.apply(l.nodes.bus, a); };
  l.chain.space(l.decks[0], fx(.4)); l.chain.space(l.decks[0], fx(0)); l.run();
  assert.equal(cuts, 0);
  assert.equal(l.guard(), true);
});

test('the next song\'s reverb comes in with it, and the old one\'s rings out', () => {
  const s = setup();
  s.chain.space(s.decks[0], fx(.4), 0);
  s.chain.start();
  assert.deepEqual(s.take(), [['a', 'clear'], ['a', .4, 0]]);
  s.chain.space(s.decks[1], fx(.7), 0);
  assert.deepEqual(s.take(), [], 'waiting, it says nothing yet');
  s.chain.cross({ inDur: 3, outDur: 3 });
  assert.deepEqual(s.take(), [['b', 'clear'], ['b', .7, 0]], 'the old deck is left to ring');
  // Both glide while the blend lasts.
  s.chain.space(s.decks[1], fx(.6), 16); s.chain.space(s.decks[0], fx(.6), 16);
  assert.deepEqual(s.take(), [['b', .6, 16], ['a', .6, 16]]);
  s.run();
  s.chain.space(s.decks[0], fx(0), 0);
  assert.deepEqual(s.take(), [], 'the song after waits again');
});

test('a skip, a new song, a seek and a hard pause leave no reverb behind', () => {
  const s = setup();
  s.chain.space(s.decks[0], fx(.4), 0);
  s.chain.start(); s.take();
  s.chain.space(s.decks[1], fx(.7), 0);
  s.chain.cross({ inDur: .02, outDur: .05, cut: true });
  assert.deepEqual(s.take(), [['a', 0, 80], ['b', 'clear'], ['b', .7, 0]]);
  s.chain.clearSpace();
  assert.deepEqual(s.take(), [['b', 'clear']]);
  s.run();
  s.chain.reset();
  assert.deepEqual(s.take(), [['a', 'clear'], ['b', 'clear'], ['b', .7, 0]]);
  s.chain.pause();
  assert.deepEqual(s.take(), [['a', 'clear'], ['b', 'clear']]);
  // A blend broken off by the pause: the old song's reverb sinks with it.
  s.chain.space(s.decks[0], fx(.5), 0);
  s.chain.cross({ inDur: 3, outDur: 3 }); s.take();
  s.chain.pause({ fade: .5 });
  assert.deepEqual(s.take(), [['b', 0, 500]]);
});

test('a blend\'s own reverb is thinner for a song that has reverb already', () => {
  const peak = (s, amount) => {
    if (amount != null) s.chain.space(s.decks[0], fx(amount), 0);
    s.chain.start();
    s.chain.cross({ inDur: 4, outDur: 4, style: 'reverb' });
    return Math.max(...s.nodes.decks[0].fx.send.gain.curves.at(-1));
  };
  const plain = peak(setup({ spaces: false }));
  assert.equal(peak(setup(), 0), plain);
  assert.ok(Math.abs(peak(setup(), .4) - plain * .6) < 1e-6);
  const echo = (amount) => { const s = setup(); s.chain.space(s.decks[0], fx(amount), 0); s.chain.start(); s.decks[0].paused = false; s.chain.echo({ peak: 1, stop: 2 }); return Math.max(...s.nodes.decks[0].fx.send.gain.curves.at(-1)); };
  assert.ok(Math.abs(echo(.75) - echo(0) * .25) < 1e-6);
});

test('the first reverb gets ready while nothing plays, or in a dip of the sound, once', async () => {
  // With the setting on: before the first song begins, with no dip and no waiting later.
  let asked = 0, ready;
  const prepare = () => { asked++; return new Promise((ok) => { ready = () => ok(true); }); };
  const s = setup({ soon: true, prepare });
  s.chain.space(s.decks[0], fx(.4), 0);
  s.chain.play();
  assert.equal(asked, 1);
  assert.deepEqual(s.take(), [['a', 'clear']], 'not told before the worklet is there');
  ready(); await new Promise(setImmediate);
  assert.deepEqual(s.take(), [['a', .4, 0]]);
  s.chain.space(s.decks[0], fx(.6));
  assert.deepEqual(s.take(), [['a', .6, 80]], 'then at once');

  // First asked for under playing music: the sound is down before the output stops, and comes back after.
  const l = setup({ prepare });
  l.chain.play();
  const steps = [], g = l.nodes.hand.gain, ramp = g.linearRampToValueAtTime;
  g.linearRampToValueAtTime = (v, t) => { steps.push([v, asked]); return ramp(v, t); };
  l.chain.makeRoom();
  assert.equal(asked, 1, 'the setting alone never dips the music');
  l.chain.space(l.decks[0], fx(.05)); l.chain.space(l.decks[0], fx(.4));
  assert.deepEqual([steps, asked], [[[0, 1]], 1], 'down first');
  l.run(); await new Promise(setImmediate);
  assert.equal(asked, 2);
  ready(); await new Promise(setImmediate);
  assert.deepEqual(steps, [[0, 1], [1, 2]]);
  assert.deepEqual(l.take().at(-1), ['a', .4, 80]);
  // A handover that begins inside the dip has the gain to itself.
  const h = setup({ prepare });
  h.chain.play();
  h.chain.space(h.decks[0], fx(.4));
  h.chain.hand('out', 1);
  const later = []; h.nodes.hand.gain.linearRampToValueAtTime = (v) => later.push(v);
  h.run(); await new Promise(setImmediate); ready(); await new Promise(setImmediate);
  assert.deepEqual(later, []);
  // Never asked for, never made.
  const plain = setup({ prepare }), n = asked;
  plain.chain.play(); plain.chain.space(plain.decks[0], fx(0)); plain.run();
  assert.equal(asked, n);
});

test('what would click runs in a dip: two at once share it, and the sound comes back whatever happens', async () => {
  const s = setup();
  s.chain.play();
  const steps = [], g = s.nodes.hand.gain;
  g.linearRampToValueAtTime = (v) => { steps.push(v); return g; };
  const a = s.chain.dip(() => 'a', { rest: 20 }), b = s.chain.dip(() => { throw new Error('no'); });
  assert.deepEqual(steps, [0]);
  s.run();
  assert.equal(await a, 'a');
  await assert.rejects(b);
  assert.deepEqual(steps, [0], 'quiet until the last of them has rested');
  s.run();
  assert.deepEqual(steps, [0, 1]);
  // Nothing sounds: nothing to hide.
  s.chain.pause();
  let ran = false; s.chain.dip(() => { ran = true; }, { rest: 20 });
  assert.deepEqual([ran, steps], [true, [0, 1]]);
});
