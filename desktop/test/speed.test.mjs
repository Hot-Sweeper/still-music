// Speed and reverb (app/speed.js): the phone's numbers (SpeedTest.kt, FxGlideTest.kt, ReverbRangeTest.kt),
// what is kept, and that switching it off leaves nothing behind.
import test from 'node:test';
import assert from 'node:assert/strict';
import { snap, snapReverb, reverbAt, label, drawn, slowedReverb, createSpeed, glide, songGlide, handGlide, inSpeed, createGlider, near, PLAIN_MS, STEP_MS, HAND_MS } from '../../app/speed.js';

const memory = (o = {}) => ({ o, get: (k, d) => (k in o ? JSON.parse(o[k]) : d), set: (k, v) => { o[k] = JSON.stringify(v); } });
const close = (a, b, e = 1e-9) => assert.ok(Math.abs(a - b) <= e, `${a} is not ${b}`);

test('speed is on the 0.05 grid between 0.50x and 1.50x', () => {
  assert.deepEqual([.4, 1.7, .86, 1.024, 1.026].map(snap), [.5, 1.5, .85, 1, 1.05]);
  for (let i = 0; i <= 1000; i++) assert.equal(Math.round(snap(.5 + i / 1000) * 100) % 5, 0);
  assert.equal(label(.85), '0.85x');
  assert.equal(label(1), '1.00x');
});

test('reverb: 1 % steps with an easy grip on both ends, its range on the 5 % grid', () => {
  assert.deepEqual([.012, .99, .371].map(reverbAt), [0, 1, .37]);
  assert.deepEqual([.36, 1.4, -.2].map(snapReverb), [.35, 1, 0]);
});

test('every song gets its own speed, the same each time, and the phone draws the same one', () => {
  const seen = new Set();
  for (let k = 0; k < 200; k++) {
    const a = drawn(42n, `song-${k}`, .8, 1.2);
    assert.equal(a, drawn(42n, `song-${k}`, .8, 1.2));
    assert.ok(a >= .8 && a <= 1.2);
    seen.add(a);
  }
  assert.equal(seen.size, 9); // every step from 0.80x to 1.20x comes up
  assert.ok(Array.from({ length: 50 }, (_, k) => `song-${k}`).some((id) => drawn(42n, id, .8, 1.2) !== drawn(43n, id, .8, 1.2)));
  assert.equal(drawn(7n, 'x', 1, 1), 1);
  // Worked out apart from this file with the phone's arithmetic (64 bit wrapping, 32 bit floats): also seeds
  // below zero, as the phone writes them, and a letter outside ASCII.
  for (const [seed, id, lo, hi, want] of [
    [42n, 'night-drive', .8, 1.2, .95], [42n, 'song-0', .8, 1.2, 1], [42n, 'song-7', .8, 1.2, 1.05], [42n, 'paper-moons', .5, 1.5, 1.35],
    [-7301922044419538123n, 'low-tide', .5, 1.5, .6], [-1n, 'satellites', .7, .95, .9], [9223372036854775807n, 'M\u00fcde', .5, 1.5, .9],
  ]) assert.equal(drawn(seed, id, lo, hi), want, id);
});

test('a slowed song gets reverb by its speed, mapped into the range', () => {
  assert.equal(slowedReverb(1), 0);
  assert.equal(slowedReverb(1.2), 0);
  close(slowedReverb(.8), .5);
  assert.equal(slowedReverb(.5), .75);
  for (const [s, r] of [[1, .2], [1.3, .2], [.7, .7], [.5, .7], [.85, .45]]) close(slowedReverb(s, .2, .7), r);
  assert.ok(slowedReverb(.8, .3, 1) > slowedReverb(.9, .3, 1));
  assert.equal(slowedReverb(.6, .4, .4), .4);
});

test('as it comes: off, everything as recorded', () => {
  const s = createSpeed(memory());
  const { seed, ...now } = s.now;
  assert.deepEqual(now, { shown: false, hidden: false, keepPitch: false, perSong: false, perSongReverb: false, smooth: false, low: .8, high: 1.2, reverbLow: 0, reverbHigh: .75, speed: 1, reverb: 0, own: {} });
  assert.match(seed, /^[1-9]\d*$/);
  assert.deepEqual(s.fxOf('a'), { speed: 1, reverb: 0 });
  assert.equal(s.visible, false);
});

test('one speed and one reverb for every song, kept on this computer', () => {
  const m = memory(), s = createSpeed(m);
  s.use('shown', true);
  s.set('a', .86); s.setReverb('a', .4);
  assert.deepEqual(s.fxOf('b'), { speed: .85, reverb: .4 });
  const again = createSpeed(m);
  assert.deepEqual(again.fxOf('b'), { speed: .85, reverb: .4 });
  assert.equal(again.visible, true);
  again.use('hidden', true);
  assert.equal(again.visible, false);
  assert.deepEqual(again.fxOf('b'), { speed: .85, reverb: .4 }, 'putting the sliders away changes no sound');
  // Damaged or foreign values read as the defaults.
  const odd = createSpeed(memory({ speed: JSON.stringify({ shown: 'yes', low: 9, high: null, speed: 'fast', reverb: 7, seed: 'x', own: { a: null, b: { s: 3 } } }) }));
  assert.equal(odd.now.shown, false);
  assert.deepEqual([odd.now.low, odd.now.high, odd.now.speed, odd.now.reverb], [1.5, 1.5, 1, 1]);
  assert.deepEqual(odd.now.own, { a: {}, b: { s: 1.5 } });
});

test('switching the setting off always brings 1.00x and no reverb, and nothing comes back with it', () => {
  for (const perSong of [false, true]) {
    const m = memory(), s = createSpeed(m);
    s.use('shown', true); s.use('perSong', perSong); s.use('perSongReverb', perSong);
    s.set('a', .7); s.setReverb('a', .9);
    let told = 0;
    s.listen(() => told++);
    s.use('shown', false);
    assert.equal(told, 1);
    assert.deepEqual(s.fxOf('a'), { speed: 1, reverb: 0 });
    assert.deepEqual(createSpeed(m).fxOf('a'), { speed: 1, reverb: 0 });
    s.use('shown', true);
    assert.equal(s.now.own.a, undefined);
    assert.deepEqual([s.now.speed, s.now.reverb], [1, 0]);
  }
  // Also with the row hidden and with Smooth FX.
  const s = createSpeed(memory());
  for (const k of ['shown', 'hidden', 'perSong', 'smooth']) s.use(k, true);
  assert.equal(s.glides, true);
  s.use('shown', false);
  assert.equal(s.glides, false);
  s.use('shown', true);
  assert.equal(s.visible, true);
});

test('New speed for every song: a hand holds for that song in this list only', () => {
  let n = 41;
  const m = memory(), s = createSpeed(m, { seed: () => String(++n) });
  s.use('shown', true); s.use('perSong', true); s.use('perSongReverb', true);
  assert.equal(s.of('song-1'), drawn(42n, 'song-1', .8, 1.2));
  assert.equal(s.reverbOf('song-1'), slowedReverb(s.of('song-1')));
  s.set('song-1', 1.4); s.setReverb('song-1', .05);
  assert.deepEqual(s.fxOf('song-1'), { speed: 1.4, reverb: .05 });
  assert.equal(s.of('song-2'), drawn(42n, 'song-2', .8, 1.2));
  assert.equal(createSpeed(m).of('song-1'), 1.4);
  // Without And reverb the reverb is one for all songs.
  s.use('perSongReverb', false);
  s.setReverb('song-1', .3);
  assert.equal(s.reverbOf('song-2'), .3);
  s.newQueue();
  assert.equal(s.of('song-1'), drawn(43n, 'song-1', .8, 1.2));
  // Ranges sort themselves and stay on their grids.
  s.useRange(1.31, .7); s.useReverbRange(.9, .21);
  assert.deepEqual([s.now.low, s.now.high, s.now.reverbLow, s.now.reverbHigh], [.7, 1.3, .2, .9]);
});

test('a song taken over from another device keeps that speed until the next song or a hand on the speed', () => {
  const m = memory(), s = createSpeed(m);
  s.hold('a', .8);
  assert.equal(s.of('a'), .8, 'also while the setting is off here');
  assert.equal(s.held, 'a');
  assert.equal(s.of('b'), 1);
  assert.equal(createSpeed(m).of('a'), 1, 'never saved');
  s.use('shown', true); s.hold('a', .8);
  s.setReverb('a', .4); s.use('hidden', true); s.use('keepPitch', true);
  assert.equal(s.of('a'), .8, 'the reverb, the row and the pitch leave the speed alone');
  s.set('a', .9);
  assert.equal(s.of('a'), .9);
  s.use('shown', false); s.hold('a', .8); s.use('shown', true);
  assert.deepEqual([s.of('a'), s.of('b')], [.8, 1], 'switched on, the sliders come to what is heard');
  s.use('shown', false);
  assert.equal(s.of('a'), 1);
  s.hold('a', 1);
  assert.equal(s.held, null, 'its own speed is nothing to hold');
});

/* ------------------------------------------------------------ glides */

const slow = { speed: .8, reverb: .5 }, fast = { speed: 1.2, reverb: 0 };

test('between songs: over the blend, never under 3 s, both ends exact', () => {
  const g = songGlide(true, slow, fast, 1000, 6);
  assert.equal(g.ms, 6000);
  assert.deepEqual(g.at(1000), slow);
  close(g.at(4000).speed, 1); close(g.at(4000).reverb, .25);
  assert.equal(g.at(7000), fast);
  assert.ok(g.done(7000) && !g.done(6999));
  assert.equal(songGlide(true, slow, fast, 0, 12).ms, 12000);
  assert.equal(songGlide(true, slow, fast, 0, .3).ms, PLAIN_MS);
  assert.equal(songGlide(true, slow, fast, 0, null).ms, PLAIN_MS);
});

test('every step is small and goes one way', () => {
  const g = songGlide(true, { speed: .5, reverb: 0 }, { speed: 1.5, reverb: 1 }, 0, null);
  let last = g.at(0), most = 0;
  for (let t = STEP_MS; t < g.ms + STEP_MS; t += STEP_MS) {
    const v = g.at(t);
    assert.ok(v.speed >= last.speed && v.reverb >= last.reverb);
    most = Math.max(most, 1200 * Math.log2(v.speed / last.speed));
    last = v;
  }
  assert.deepEqual(last, { speed: 1.5, reverb: 1 });
  assert.ok(most < 30, `largest step ${most} cents`);
  assert.ok(g.at(STEP_MS).speed - .5 < .002 && 1.5 - g.at(g.ms - STEP_MS).speed < .002);
});

test('Smooth FX off keeps the jump, songs that sound alike never glide, a hand glides 160 ms', () => {
  assert.equal(songGlide(false, slow, fast, 0, 6), null);
  assert.equal(songGlide(true, slow, { speed: .8004, reverb: .5004 }, 0, null), null);
  assert.ok(songGlide(true, slow, { speed: .8, reverb: 0 }, 0, null));
  assert.deepEqual([inSpeed(false, .8, 1.2), inSpeed(true, .8, 1.2)], [1.2, .8]);
  const h = handGlide(fast, slow, 0);
  assert.equal(h.ms, HAND_MS);
  assert.ok(h.at(40).speed < 1.2 - .4 * .5, 'most of the way at once');
  assert.equal(h.at(160), slow);
  assert.equal(handGlide(slow, { ...slow }, 0), null);
});

function host() {
  const h = { clock: 0, timers: [], heard: {}, held: new Set(['new', 'old']), landedN: 0, n: 0,
    now: () => h.clock, post: (f, ms) => { h.timers.push({ id: ++h.n, at: h.clock + ms, f }); return h.n; },
    cancel: (id) => { h.timers = h.timers.filter((t) => t.id !== id); },
    apply: (d, fx) => { h.heard[d] = fx; }, holds: (d) => h.held.has(d), landed: () => h.landedN++,
    advance(ms) {
      const end = h.clock + ms;
      for (;;) {
        const next = h.timers.filter((t) => t.at <= end).sort((a, b) => a.at - b.at)[0];
        if (!next) break;
        h.timers.splice(h.timers.indexOf(next), 1); h.clock = next.at; next.f();
      }
      h.clock = end;
    } };
  return h;
}

test('both decks of a blend ride one glide, and one let go leaves the other gliding', () => {
  const h = host(), x = createGlider(h);
  x.start(songGlide(true, slow, fast, 0, 6), ['new', 'old']);
  assert.deepEqual(h.heard.new, slow);
  h.advance(2000);
  assert.deepEqual(h.heard.new, h.heard.old);
  const left = h.heard.old;
  h.held.delete('old');
  h.advance(4000);
  assert.equal(h.heard.old, left);
  assert.deepEqual(h.heard.new, fast);
  assert.equal(x.glide, null);
  assert.equal(h.landedN, 1);
  assert.equal(h.timers.length, 0);
});

test('a hand on the slider or Smooth FX off ends a glide where it is; another setting does not', () => {
  const h = host(), x = createGlider(h);
  x.start(songGlide(true, slow, fast, 0, null), ['new']);
  h.advance(1000);
  assert.equal(x.settingsChanged(fast, true), null);
  assert.ok(x.glide);
  const there = h.heard.new;
  assert.deepEqual(x.settingsChanged({ speed: .9, reverb: 0 }, true), ['new']);
  h.advance(3000);
  assert.equal(h.heard.new, there);
  assert.equal(h.landedN, 0);
  x.start(songGlide(true, slow, fast, h.clock, null), ['new']);
  assert.deepEqual(x.settingsChanged(fast, false), ['new']);
  assert.equal(x.glide, null);
  // A hand's own glide goes on when something else is set meanwhile.
  x.start(handGlide(slow, fast, h.clock), ['new']);
  assert.equal(x.settingsChanged(fast, false), null);
  assert.ok(x.glide);
});

test('a seek ends a glide at the song\'s own values', () => {
  const h = host(), x = createGlider(h);
  x.start(songGlide(true, slow, fast, 0, 6), ['new', 'old']);
  h.advance(1500);
  assert.ok(!near(h.heard.new, slow) && !near(h.heard.new, fast));
  x.seeked();
  assert.equal(h.heard.new, fast);
  assert.equal(h.timers.length, 0);
  h.heard = {};
  x.seeked();
  assert.deepEqual(h.heard, {});
});
