// Speed and reverb where app.js puts them on the music: what each deck is told and when, the waits of a blend
// at a speed, the music taken over at another device's speed, the settings and the menu. The pieces are taken
// out of app.js as they are written (app-source.mjs), with stand ins for the decks and the sound chain.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { source, run } from './app-source.mjs';
import { createSpeed, createGlider, label, songGlide, handGlide, glideMs, inSpeed, near } from '../../app/speed.js';
import { planAt, planGlided } from '../../app/blend.js';

const NAMES = ['FXS', 'askReverb', 'fxAt', 'soundAt', 'rateFor', 'asIs', 'GLIDER', 'sounding', 'waitFx', 'speedChanged', 'speedShows', 'speedRows', 'speedItem', 'holdRate',
  'NEAR_END', 'pace', 'toEnding', 'handAt', 'fadePlan', 'replanBlend', 'crossTo', 'moveError', 'faster', 'fullState'];

/** A player of two decks: songs a and b, a clock of its own, and everything the pieces ask of app.js around them. */
function player(speed = {}) {
  const kept = new Map([['speed', { shown: true, seed: '42', ...speed }]]);
  const store = { get: (k, d) => kept.get(k) ?? d, set: (k, v) => kept.set(k, v) };
  let now = 0, n = 0;
  const timers = new Map();
  const later = (f, ms) => { timers.set(++n, { f, at: now + ms }); return n; };
  const deck = (name, id) => ({ name, dataset: { id }, paused: name === 'two', ended: false, currentTime: 0, duration: 200, readyState: 4, playbackRate: 1, defaultPlaybackRate: 1, preservesPitch: true });
  const decks = [deck('one', 'a'), deck('two', 'b')];
  const said = [], crossed = [], painted = [], told = [];
  const chain = {
    crossing: false, pausing: false, ready: true, context: { state: 'running' }, at: 0,
    get deck() { return decks[this.at]; }, get spare() { return decks[1 - this.at]; },
    space: (d, v, ms) => said.push([d.name, v.amount, v.speed, ms]), clearSpace() {}, makeRoom() {}, outDelay: () => 0,
    dips: [], dip(fn, { rest }) { this.dips.push(rest); later(fn, 60); },
    cross(how) { crossed.push(how); this.at = 1 - this.at; this.crossing = true; decks[this.at].paused = false; return Promise.resolve(); },
  };
  const SPEED = createSpeed(store, { seed: () => '7' });
  const songs = { a: { id: 'a' }, b: { id: 'b' } };
  const S = { qi: 0, queue: ['a', 'b'], byId: new Map(Object.entries(songs)) };
  const env = {
    createGlider, songGlide, handGlide, glideMs, inSpeed, near, planAt, planGlided, speedLabel: label,
    SPEED, S, chain, store, rec: { enabled: false }, XF: { key: '0:a', id: 'b', plan: null, i: 1, timer: 0, seek: null }, audio: decks[0], np: { hidden: true }, SETTINGS: { paint: () => painted.push('settings') }, SLOTS: { soon: () => painted.push('slots') }, nowState: () => ({ playing: true }), w: (k) => k, toast: (x) => painted.push(x),
    SPD: { shown: 'Speed and reverb', shown_note: 'two sliders', hidden_note: 'hidden', pitch: 'pitch', per_song: 'per song', per_song_note: (a, b) => `${a} to ${b}`, low: 'low', high: 'high', and_reverb: 'and reverb', and_reverb_note: (a, b) => `${a} to ${b}`, smooth_fx: 'smooth', hide: 'Hide', show: 'Show', reverb: { low: 'least', high: 'most', value: (p) => `${p}%` } },
    paintSpeed() { painted.push('sliders'); }, connectReport: (o) => { painted.push(o?.force ? 'report' : 'quiet'); told.push(env.audio.playbackRate); }, remote: () => env.away, away: false, levelTarget: () => -14, LVL: { head: 1, crest: 10 }, current: () => S.byId.get(S.queue[S.qi]),
    MOVE: { cur: null }, C: { session: null }, rateOf: (v) => (v >= .25 && v <= 4 ? v : 1), homeNow: () => now, heardPos: () => env.audio.currentTime, remotePos: () => 0, sleep: async (ms) => { run_(ms); },
    performance: { now: () => now }, setTimeout: later, clearTimeout: (id) => timers.delete(id),
  };
  // Time passes: timers at their moments, and every playing deck moves on at its own speed.
  const run_ = (ms) => {
    for (const end = now + ms; ;) {
      const next = [...timers].filter(([, t]) => t.at <= end).sort((a, b) => a[1].at - b[1].at)[0], to = next ? next[1].at : end;
      for (const d of decks) if (!d.paused) d.currentTime += (to - now) / 1000 * d.playbackRate;
      now = to;
      if (!next) return;
      timers.delete(next[0]);
      next[1].f();
    }
  };
  const app = run(NAMES, env);
  SPEED.listen(app.speedChanged);
  return { ...app, SPEED, env, decks, said, crossed, painted, told, S, chain, kept, pass: run_, take: () => said.splice(0) };
}
const rates = (p) => p.decks.map((d) => d.playbackRate);

test('a deck plays at 1.00x as it always did, and at any other speed both of its rates follow', () => {
  const p = player();
  const [a] = p.decks, wrote = [];
  for (const k of ['playbackRate', 'defaultPlaybackRate', 'preservesPitch']) { let v = a[k]; Object.defineProperty(a, k, { get: () => v, set: (x) => { wrote.push([k, x]); v = x; } }); }
  p.soundAt(a, p.SPEED.fxOf('a'), 0);
  assert.deepEqual(wrote, [], 'at 1.00x the element is left alone');
  assert.deepEqual(p.take(), [['one', 0, 1, 0]]);
  p.soundAt(a, { speed: .85, reverb: .4 }, 0);
  // The default rate too, or pointing the deck at its next song would put it back to 1.
  assert.deepEqual(wrote, [['preservesPitch', false], ['defaultPlaybackRate', .85], ['playbackRate', .85]]);
  assert.deepEqual(p.take(), [['one', .4, .85, 0]]);
  // Where the reverb cannot run nobody pretends.
  p.FXS.reverbs = false;
  p.soundAt(a, { speed: 1, reverb: .4 }, 0);
  assert.deepEqual(p.take(), [['one', 0, 1, 0]]);
});

test('a song is pointed at with its speed set before its file is', () => {
  // Chromium reads the default rate when the file is set: the other way round the first sound is at the last song's speed.
  const cue = source('cue');
  assert.ok(cue.indexOf('soundAt(deck, fx, 0)') > 0 && cue.indexOf('soundAt(deck, fx, 0)') < cue.search(/deck\.src\s*=/), cue);
});

test('a hand on the slider glides 160 ms, and turning the setting off always brings 1.00x and no reverb back', () => {
  const p = player({ speed: .85, reverb: .4 });
  p.soundAt(p.decks[0], p.SPEED.fxOf('a'), 0);
  p.SPEED.set('a', .7);
  p.pass(80);
  assert.ok(p.decks[0].playbackRate < .85 && p.decks[0].playbackRate > .7, `on its way: ${p.decks[0].playbackRate}`);
  p.pass(120);
  assert.equal(p.decks[0].playbackRate, .7);
  assert.ok(p.painted.includes('report'), 'the home hears of the new speed once it is there');
  assert.equal(p.decks[1].playbackRate, .7, 'the song waiting has it too');
  p.take();
  p.SPEED.use('shown', false);
  p.pass(250);
  assert.deepEqual(rates(p), [1, 1]);
  assert.deepEqual(p.take().filter(([d]) => d === 'one').at(-1).slice(0, 3), ['one', 0, 1]);
  assert.equal(p.kept.get('speed').speed, 1);
  assert.equal(p.kept.get('speed').reverb, 0);
  // Paused there is nothing to glide: it is simply there.
  p.decks[0].paused = true;
  p.SPEED.use('shown', true); p.SPEED.set('a', 1.2);
  assert.equal(p.decks[0].playbackRate, 1.2);
});

test('with the pitch kept, going into and out of 1.00x happens in a dip of the sound, and nowhere else', () => {
  const p = player({ keepPitch: true }), [a, b] = p.decks;
  p.soundAt(a, p.SPEED.fxOf('a'), 0);
  assert.equal(a.preservesPitch, true);
  p.SPEED.set('a', .9);
  p.pass(50);
  assert.deepEqual([a.playbackRate, p.chain.dips], [1, [20]], 'still quietening down');
  p.pass(200);
  assert.equal(a.playbackRate, .9);
  p.SPEED.set('a', .8); p.pass(200);
  assert.equal(p.chain.dips.length, 1, 'between other speeds there is no hole');
  const heard = []; let now = a.playbackRate; Object.defineProperty(a, 'playbackRate', { get: () => now, set: (v) => { now = v; heard.push(v); } });
  p.SPEED.set('a', 1); p.pass(300);
  assert.deepEqual([a.playbackRate, p.chain.dips.length], [1, 2]);
  // 0.999 is 1.00x to Chromium already: the glide's last steps wait for the dip too.
  assert.ok(!heard.includes(.999), heard.join(' '));
  // Another song begins: at once, whatever a dip was still to bring.
  p.SPEED.set('a', .7); p.pass(20);
  p.soundAt(a, { speed: 1.3, reverb: 0 }, 0);
  assert.equal(a.playbackRate, 1.3);
  p.pass(300); p.SPEED.set('a', 1.3); p.pass(300);
  // Keep pitch itself switched in the middle of a song.
  p.chain.dips.length = 0;
  p.SPEED.use('keepPitch', false); p.pass(200);
  assert.deepEqual([a.preservesPitch, b.preservesPitch, p.chain.dips.length], [false, false, 1]);
  // Songs gliding into each other never dip: 1.00x is a hair less there.
  const g = player({ keepPitch: true, perSong: true, smooth: true, own: { a: { s: 1 }, b: { s: 1.2 } } });
  g.soundAt(g.decks[0], g.SPEED.fxOf('a'), 0);
  assert.equal(g.decks[0].playbackRate, .998);
  g.crossTo({ id: 'b' }, { inDur: 3, outDur: 3 }, 3); g.S.qi = 1; g.pass(3100);
  assert.deepEqual([g.decks[1].playbackRate, g.chain.dips], [1.2, []]);
});

test('with the pitch following, a song untouched at 1.00x is copied as it is, and leaving that dips once a song', () => {
  const p = player(), [a, b] = p.decks;
  p.soundAt(a, p.SPEED.fxOf('a'), 0); p.soundAt(b, p.SPEED.fxOf('b'), 0);
  assert.deepEqual([a.preservesPitch, b.preservesPitch], [true, true]);
  p.SPEED.set('a', .9); p.pass(300);
  assert.deepEqual([a.playbackRate, a.preservesPitch, p.chain.dips.length], [.9, false, 1]);
  p.SPEED.set('a', 1); p.pass(300); p.SPEED.set('a', 1.1); p.pass(300); p.SPEED.set('a', 1); p.pass(300);
  assert.deepEqual([a.playbackRate, a.preservesPitch, p.chain.dips.length], [1, false, 1], 'across 1.00x and back as often as the hand likes');
  // Switched off, the song is a copy again, and nothing of the setting is left.
  p.SPEED.use('shown', false); p.pass(300);
  assert.deepEqual([a.playbackRate, a.preservesPitch, p.chain.dips.length], [1, true, 2]);
  p.SPEED.use('shown', true); p.SPEED.set('a', .9); p.pass(300); p.chain.dips.length = 1;
  // The next song at 1.00x is one too; paused, nothing needs a dip.
  p.soundAt(a, { speed: 1, reverb: 0 }, 0);
  assert.equal(a.preservesPitch, true);
  a.paused = true; p.SPEED.set('a', .8); p.pass(300);
  assert.deepEqual([a.playbackRate, p.chain.dips.length], [.8, 1]);
  // Songs that glide into each other are ready for it from their start.
  const g = player({ perSong: true, smooth: true, own: { a: { s: 1 }, b: { s: 1.2 } } });
  g.soundAt(g.decks[0], g.SPEED.fxOf('a'), 0);
  assert.deepEqual([g.decks[0].playbackRate, g.decks[0].preservesPitch], [1, false]);
  g.crossTo({ id: 'b' }, { inDur: 3, outDur: 3 }, 3); g.S.qi = 1; g.pass(3100);
  assert.deepEqual([g.decks[1].playbackRate, g.chain.dips], [1.2, []]);
});

test('the home hears the speed that is really reached, also where the last step waits for a dip', () => {
  for (const from of [.5, .85, .95, 1.05, 1.5]) {
    const kept = player({ keepPitch: true, speed: from });
    kept.soundAt(kept.decks[0], kept.SPEED.fxOf('a'), 0);
    kept.SPEED.set('a', 1); kept.pass(400);
    assert.deepEqual(kept.told, [1], `Keep pitch, from ${from}`);
    const off = player({ speed: from });
    off.soundAt(off.decks[0], off.SPEED.fxOf('a'), 0);
    off.SPEED.use('shown', false); off.pass(400);
    assert.deepEqual(off.told, [1], `switched off at ${from}`);
  }
  // A dip in the middle of a glide is no news: the glide's end is.
  const p = player();
  p.soundAt(p.decks[0], p.SPEED.fxOf('a'), 0);
  p.SPEED.set('a', .8); p.pass(400);
  assert.deepEqual([p.told, p.chain.dips.length], [[.8], 1]);
});

test('Smooth FX switched on under a song at 1.00x dips there and then, not in the next blend', () => {
  const p = player({ perSong: true, own: { a: { s: 1 }, b: { s: .8 } } });
  p.soundAt(p.decks[0], p.SPEED.fxOf('a'), 0);
  assert.equal(p.decks[0].preservesPitch, true);
  p.SPEED.use('smooth', true); p.pass(300);
  assert.deepEqual([p.decks[0].playbackRate, p.decks[0].preservesPitch, p.chain.dips.length], [1, false, 1]);
  p.crossTo({ id: 'b' }, { inDur: 6, outDur: 6 }, 6); p.S.qi = 1; p.pass(6200);
  assert.deepEqual([p.decks[1].playbackRate, p.chain.dips.length], [.8, 1]);
});

test('a reverb that broke off is not shown as if it played', async () => {
  const p = player({ reverb: .4 });
  p.soundAt(p.decks[0], p.SPEED.fxOf('a'), 0);
  assert.equal(p.said.at(-1)[1], .4);
  p.FXS.places = { ready: Promise.resolve(false) };
  p.take();
  p.askReverb();
  await new Promise(setImmediate);
  assert.deepEqual([p.FXS.reverbs, p.fullState().reverb], [false, null]);
  assert.equal(p.take().find(([d]) => d === 'one')[1], 0, 'the chain lets its guard go too');
  assert.match(fs.readFileSync(new URL('../../app/app.js', import.meta.url), 'utf8'), /createSpaces\(ctx, askReverb\)/);
});

test('a blend is timed in real seconds: at 0.5x every wait is twice as long', () => {
  const p = player({ speed: .5 });
  p.soundAt(p.decks[0], p.SPEED.fxOf('a'), 0);
  assert.equal(p.pace(), .5);
  const plan = { key: '0:a', at: 100, end: 110 };
  p.env.XF.seek = { key: '0:a', t: 97 };
  // Four real seconds before the blend are two song seconds here.
  assert.equal(p.toEnding(plan), false);
  p.env.XF.seek.t = 98.5;
  assert.equal(p.toEnding(plan), true);
  assert.equal(p.handAt(plan), 110 - .025);
  for (const [name, wait] of [['crossTick', '(nextAt(p) - audio.currentTime) / pace()'], ['fireCross', '(at - audio.currentTime) / pace() - .02'], ['fireCross', '(p.end - audio.currentTime) / pace()']]) assert.ok(source(name).includes(wait), wait);
});

test('without Smooth FX the next song comes in at its own speed, with it both decks ride one glide', () => {
  const own = { a: { s: .8, r: .6 }, b: { s: 1.2, r: 0 } };
  const jump = player({ perSong: true, perSongReverb: true, own });
  jump.soundAt(jump.decks[0], jump.SPEED.fxOf('a'), 0);
  jump.take();
  jump.crossTo({ id: 'b' }, { inDur: 3, outDur: 3 }, 3);
  jump.pass(500);
  assert.deepEqual(rates(jump), [.8, 1.2], 'the old song keeps its own');
  assert.equal(jump.env.audio, jump.decks[1]);

  const p = player({ perSong: true, perSongReverb: true, smooth: true, own });
  p.soundAt(p.decks[0], p.SPEED.fxOf('a'), 0);
  p.crossTo({ id: 'b' }, { inDur: 5, outDur: 5 }, 5);
  assert.deepEqual(rates(p), [.8, .8], 'it begins at what is heard');
  for (let t = 0; t < 4900; t += 100) { p.pass(100); assert.equal(rates(p)[0], rates(p)[1], `together at ${t}`); }
  assert.ok(Math.abs(rates(p)[1] - 1.2) < .005);
  p.S.qi = 1; p.chain.crossing = false;
  p.pass(200);
  assert.equal(p.decks[1].playbackRate, 1.2, 'and it lands on its own');
});

test('a new speed plans the waiting blend again, 600 ms after the slider rests', () => {
  const p = player();
  p.soundAt(p.decks[0], p.SPEED.fxOf('a'), 0);
  p.env.XF.plan = { ...p.fadePlan({ id: 'a' }, { id: 'b' }), key: '0:a' };
  const was = p.env.XF.plan;
  p.SPEED.set('a', .5);
  p.pass(500);
  assert.equal(p.env.XF.plan, was);
  p.pass(200);
  assert.ok(p.env.XF.plan.at > was.at, 'the same real seconds are fewer song seconds, so it begins later in the song');
  assert.ok(Math.abs((200 - p.env.XF.plan.at) / .5 - (200 - was.at)) < .6, `${p.env.XF.plan.at} ${was.at}`);
  assert.equal(p.env.XF.plan.key, '0:a');
  // An album's next song starts where this one ends, whatever the speed.
  p.env.XF.plan = { gapless: true };
  p.replanBlend();
  assert.deepEqual(p.env.XF.plan, { gapless: true });
});

test('music taken over goes on at the speed it had there, until the next song or a hand on the slider', () => {
  const p = player({ shown: false });
  p.holdRate(.85);
  assert.equal(p.decks[0].playbackRate, .85, 'also with the setting off here');
  assert.deepEqual(p.said.at(-1), ['one', 0, .85, 0], 'the reverb stays this computer\'s own');
  assert.equal(p.kept.get('speed').speed ?? 1, 1, 'and it is no setting');
  assert.equal(p.SPEED.held, 'a');
  assert.equal(p.SPEED.of('b'), 1);
  assert.match(source('arrived'), /if \(SPEED\.held !== t\.id\) \{ soundedAs\(\); SPEED\.hold\(null\); \}/);
  // At 1.00x there it is exactly 1 here, also where this computer's own 1.00x is a hair less.
  const g = player({ keepPitch: true, perSong: true, smooth: true, own: { a: { s: 1 } } });
  g.soundAt(g.decks[0], g.SPEED.fxOf('a'), 0);
  g.env.MOVE.cur = {};
  g.holdRate(1);
  assert.equal(g.decks[0].playbackRate, 1);
  // The claim names the speed the session has, or the home refuses it (docs/connect-handoff.md).
  const move = source('moveHere');
  assert.ok(move.indexOf('keepRate();') < move.indexOf('chain.play({ hold: true })'));
  assert.doesNotMatch(source('takeHere'), /rateOf\(C\.session\.rate\) === 1/);
});

test('the takeover measures a song that runs slower as running right', async () => {
  const p = player();
  const move = p.env.MOVE.cur = {};
  p.env.C.session = { rate: .7 };
  p.decks[0].playbackRate = .7;
  p.env.remotePos = (at) => at / 1000 * .7 + .05;
  const err = await p.moveError(move);
  assert.ok(err != null && Math.abs(err + .05) < .002, `measured ${err}`);
  // Still at 1.00x while the other device plays at 0.70x: no measure to trust.
  p.decks[0].playbackRate = 1;
  assert.equal(await p.moveError(move), null);
});

test('settings: one switch until it is on, then the rest, and an end moved past the other takes it along', () => {
  const p = player({ shown: false });
  const keys = () => p.speedRows().filter(Boolean).map((r) => r.key.replace('speed-', ''));
  assert.deepEqual(keys(), ['shown']);
  p.speedRows()[0].set(true);
  assert.deepEqual(keys(), ['shown', 'keepPitch', 'perSong']);
  p.SPEED.use('perSong', true);
  assert.deepEqual(keys(), ['shown', 'keepPitch', 'perSong', 'low', 'high', 'perSongReverb', 'smooth']);
  p.SPEED.use('perSongReverb', true);
  assert.deepEqual(keys(), ['shown', 'keepPitch', 'perSong', 'low', 'high', 'perSongReverb', 'reverbLow', 'reverbHigh', 'smooth']);
  const row = (k) => p.speedRows().find((r) => r?.key === `speed-${k}`);
  row('low').set(1.3);
  assert.deepEqual([row('low').value, row('high').value, row('perSong').note], [1.3, 1.3, '1.30x to 1.30x']);
  row('high').set(.9);
  assert.deepEqual([row('low').value, row('high').value], [.9, .9]);
  p.FXS.reverbs = false;
  assert.ok(!keys().some((k) => /everb/.test(k)), 'no reverb rows where it cannot run');
});

test('the playing song\'s menu puts the sliders away and back; while another device plays neither is there', () => {
  const p = player({ speed: .85 });
  assert.equal(p.speedShows(), true);
  p.speedItem()[0].run();
  assert.equal(p.speedShows(), false);
  assert.equal(p.SPEED.of('a'), .85, 'what they are set to plays on');
  assert.equal(p.speedItem()[0].label, 'Show');
  p.speedItem()[0].run();
  p.env.away = true;
  assert.equal(p.speedShows(), false);
  assert.deepEqual(p.speedItem(), []);
  p.env.away = false;
  p.SPEED.use('shown', false);
  assert.deepEqual(p.speedItem(), []);
  assert.match(source('trackMenu'), /row\.playing \? speedItem\(\)/);
  assert.match(source('paintConnect'), /paintSpeed\(\)/);
  assert.match(source('paintConnect'), /paintRepeat\(\)/, 'and the button says "repeat this song" again once the music is back here');
});

test('the media keys\' clock runs at the speed that is heard', () => {
  assert.match(source('updateTime'), /playbackRate: pace\(\)/);
  assert.match(fs.readFileSync(new URL('../../app/app.js', import.meta.url), 'utf8'), /pos: \+pos\.toFixed\(3\), posAt, rate: rateOf\(audio\.playbackRate\)/);
});

test('a key or the wheel moves the speed a step, and a pack\'s own full player gets both values and may set them', () => {
  const p = player({ shown: false });
  p.faster(-1);
  assert.equal(p.SPEED.of('a'), .95, 'one step');
  assert.equal(p.SPEED.visible, true, 'and what changes the sound has its sliders in the player');
  assert.ok(p.painted.includes('speed 0.95x'), 'with the player closed it says so');
  p.faster(3);
  assert.equal(p.SPEED.of('a'), 1.1);
  assert.deepEqual(p.fullState(), { playing: true, speed: 1.1, reverb: 0 });
  assert.ok(p.painted.includes('slots'));
  p.env.away = true;
  p.faster(1);
  assert.equal(p.SPEED.of('a'), 1.1, 'another device\'s music is not steered from here');
  assert.deepEqual(p.fullState(), { playing: true, speed: null, reverb: null });
  // It steps from what is heard: a song taken over at another speed, or one the switch would give its own.
  const over = player({ shown: false });
  over.holdRate(.85);
  over.faster(1); over.pass(300);
  assert.deepEqual([over.SPEED.of('a'), over.decks[0].playbackRate], [.9, .9]);
  const row = player({ shown: false });
  row.holdRate(.85);
  row.speedRows()[0].set(true); row.pass(300);
  assert.deepEqual([row.SPEED.of('a'), row.decks[0].playbackRate], [.85, .85], 'the switch alone changes nothing that is heard');
  const each = player({ shown: false, perSong: true, low: .5, high: .6 });
  each.faster(1);
  assert.equal(each.SPEED.of('a'), 1.05);
  const { gestures } = JSON.parse(fs.readFileSync(new URL('../../contracts/gestures.json', import.meta.url), 'utf8'));
  for (const g of gestures) {
    assert.equal(g.actions.includes('faster') && g.actions.includes('slower'), g.actions.includes('louder'), `${g.trigger}: where louder is, faster is too`);
    if (/faster|slower|speed/.test(g.actions)) assert.deepEqual([g.forms, g.default], [['desktop'], 'none'], g.trigger);
  }
});
