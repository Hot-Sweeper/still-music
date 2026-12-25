// Repeat, speed and reverb, a song's remembered speed and Still Connect at once: each has its tests, here is what
// they promise together. The pieces are app.js's own (app-source.mjs); the decks, the clock and the sound chain are
// stand ins, and what a piece asks for that is not named here does nothing.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { run, source } from './app-source.mjs';
import { createSpeed, createGlider, songGlide, handGlide, glideMs, inSpeed } from '../../app/speed.js';
import { createFits } from '../../app/fits.js';
import { planAt, planGlided } from '../../app/blend.js';

const NAMES = ['FXS', 'fxAt', 'soundAt', 'rateFor', 'asIs', 'GLIDER', 'sounding', 'waitFx', 'speedChanged', 'holdRate', 'NEAR_END', 'pace', 'toEnding', 'handAt', 'fadePlan',
  'replanBlend', 'crossTo', 'stillThere', 'setRepeat', 'replanNext', 'upcoming', 'crossTick', 'echoes', 'nextAt', 'fireCross', 'ended', 'next', 'loadAt', 'arrived', 'soundedAs',
  'noteListen', 'finishListen', 'moodListen', 'adopt', 'snapshot', 'saveHere', 'sigForget', 'entryAt', 'removeFromPlaylist'];

function player({ speed = {}, songs = ['a', 'b', 'c'], xfade = true } = {}) {
  const kept = new Map([['speed', { shown: true, seed: '42', ...speed }]]);
  const store = { get: (k, d) => kept.get(k) ?? d, set: (k, v) => kept.set(k, structuredClone(v)) };
  let now = 0, n = 0;
  const timers = new Map(), later = (f, ms) => { timers.set(++n, { f, at: now + ms }); return n; };
  const deck = (id) => ({ dataset: { id }, paused: true, ended: false, currentTime: 0, duration: 200, playbackRate: 1, defaultPlaybackRate: 1, preservesPitch: true, addEventListener() {} });
  const decks = [deck('a'), deck('')], crossed = [], fromHand = [], rec = { enabled: true, refresh() {}, profile: { record() {} } };
  decks[0].paused = false;
  const chain = {
    crossing: false, pausing: false, ready: true, at: 0,
    get deck() { return decks[this.at]; }, get spare() { return decks[1 - this.at]; },
    space() {}, clearSpace() {}, makeRoom() {}, prepare() {}, reset() {}, set() {}, calm() {}, dip: (f) => later(f, 60),
    play() { decks[this.at].paused = false; return Promise.resolve(); },
    cross(how) { crossed.push(how); decks[this.at].paused = true; this.at = 1 - this.at; Object.assign(decks[this.at], { paused: false, ended: false }); return Promise.resolve(); },
  };
  const S = { qi: 0, queue: songs.slice(), byId: new Map(songs.map((id) => [id, { id, duration: 200, loud: -14 }])), repeat: false, shuffle: false, autoFrom: Infinity, joined: new Set(), skipped: [], history: [], playlists: [] };
  const LS = { id: 'a', heard: 0, from: null };
  const FITS = createFits(store, { on: () => rec.enabled, song: (id) => S.byId.get(id) });
  const SPEED = createSpeed(store, { seed: () => '7', fits: FITS, hand: (k, id, to) => FITS.hand(id, k, to, LS.id === id ? LS.heard : 0) });
  const env = {
    createGlider, songGlide, handGlide, glideMs, inSpeed, planAt, planGlided, SPEED, FITS, S, LS, chain, store, rec, HIT: {}, STATS: {}, TIRED: {}, RETRY: {}, MOOD: { events: [] }, SIG: {}, C: { name: 'Desk', savedAt: 0 },
    XF: { key: null, id: null, plan: null, i: -1, timer: 0, seek: null }, audio: decks[0], scrubbing: false, np: { hidden: true }, MOVE: { cur: null }, LVL: { head: 1, crest: 10 }, PLAN: { mine: new Set() }, SETTINGS: null, SLOTS: null, T: { removedFrom: (x) => x },
    current: () => S.byId.get(S.queue[S.qi]), remote: () => false, crossfades: () => xfade, xfFx: () => ({ style: 'smooth' }), levelTarget: () => -14, entries: () => S.queue, kindAt: () => 'list', autoplayPicks: () => [], playReady: () => false,
    listenEnd: () => null, volNow: () => 1, moodEvents: () => [], takeBack: (ev) => ev, quietTouches: () => ({}), takeShared: () => null, shareOf: () => null, myKind: () => 'computer', heardPos: () => env.audio.currentTime, homeNow: () => now, rateOf: (x) => x, metaOf: (t) => ({ title: t.id }), webOf: () => ({}), isLiked: () => false,
    cue(d, t, fx = SPEED.fxOf(t.id)) { d.dataset.id = t.id; d.currentTime = 0; d.ended = false; env.app.soundAt(d, fx, 0); }, note: (...x) => fromHand.push(x), ME: 'desk', RUN: 'r', savePlaylist: async () => {}, listToast: (pl, text, undo) => { env.undo = undo; },
    DIARY: { forgot: 0, forget() { this.forgot++; } }, measureTrack: async () => {}, performance: { now: () => now }, setTimeout: later, clearTimeout: (id) => timers.delete(id),
  };
  const nothing = () => undefined;
  env.app = run(NAMES, new Proxy(env, { has: (o, k) => typeof k === 'string' && (k in o || !(k in globalThis)) , get: (o, k) => (k in o ? o[k] : k === Symbol.unscopables ? undefined : nothing) }));
  SPEED.listen(env.app.speedChanged);
  /** Real time passes: the playing deck moves on at its own speed, a tick every 100 ms, and a song runs out by itself. */
  const pass = async (ms) => {
    for (const end = now + ms; now < end;) {
      now = Math.min(end, now + 10);
      const d = env.audio;
      if (!d.paused) { d.currentTime = Math.min(d.duration, d.currentTime + .01 * d.playbackRate); LS.heard += .01 * d.playbackRate; }
      for (const [k, t] of [...timers]) if (t.at <= now) { timers.delete(k); t.f(); }
      if (now % 100 === 0) await env.app.crossTick();
      if (d === env.audio && d.currentTime >= d.duration && !d.ended) { d.ended = true; env.app.ended(); }
    }
  };
  const to = (at) => { env.audio.currentTime = at; };
  return { ...env.app, env, S, LS, SPEED, FITS, chain, decks, crossed, kept, rec, pass, to, now: () => now, playing: () => [env.audio.dataset.id, env.audio.playbackRate] };
}

test('a slowed song on repeat: it runs out in its own time, starts again at its speed, and never blends into itself', async () => {
  for (const xfade of [true, false]) {
    const p = player({ xfade, speed: { speed: .5 } });
    p.holdRate(1); p.SPEED.set('a', .5); await p.pass(400);
    p.setRepeat('one');
    p.to(190);
    const from = p.now();
    await p.pass(19000);
    assert.equal(p.crossed.length, 0, '10 song seconds at half speed are 20 real ones');
    while (!p.crossed.length && p.now() - from < 30000) await p.pass(100);
    assert.ok(Math.abs(p.now() - from - 20000) <= 200, `after ${p.now() - from} ms`);
    assert.deepEqual([p.playing(), p.S.qi, p.crossed.length], [['a', .5], 0, 1]);
    assert.deepEqual([p.crossed[0].inDur, p.crossed[0].outDur], [.02, .05], 'no blend');
    // Round after round.
    p.to(195); await p.pass(10500);
    assert.deepEqual([p.playing(), p.crossed.length], [['a', .5], 2]);
  }
});

test('repeat let go of near the end: the blend into the next song is planned at both speeds, in real seconds', async () => {
  const p = player({ speed: { perSong: true, own: { a: { s: .5 }, b: { s: 1.5 } } } });
  p.soundAt(p.env.audio, p.SPEED.fxOf('a'), 0);
  p.setRepeat('one');
  p.to(187); await p.pass(300);
  assert.equal(p.env.XF.plan.gapless, true);
  p.setRepeat(false); await p.pass(200);
  const plan = p.env.XF.plan, at = plan.at;
  assert.ok(!plan.gapless && plan.at < 200);
  const from = p.now(), here = p.env.audio.currentTime;
  while (!p.crossed.length && p.now() - from < 60000) await p.pass(20);
  assert.ok(Math.abs((p.now() - from) / 1000 - (at - here) / .5) < .15, 'song seconds at half speed take twice as long');
  assert.deepEqual(p.playing(), ['b', 1.5]);
});

test('a remembered speed comes back with every round, and what the hand sets in one round holds in the next', async () => {
  const p = player();
  p.SPEED.set('a', .8); await p.pass(400);
  p.LS.heard = 90;
  p.setRepeat('one');
  p.to(199.5); await p.pass(1500);
  assert.deepEqual(p.playing(), ['a', .8]);
  assert.equal(p.FITS.of('a', 's')[0], .8, 'left alone for a round, it is the song\'s own');
  // Another speed for all songs meanwhile: the song keeps its own, the next one takes the one for all.
  p.next(); await p.pass(100);
  p.SPEED.set('b', 1.2); await p.pass(400);
  p.loadAt(0, true); await p.pass(100);
  p.to(199.5); await p.pass(1500);
  assert.deepEqual([p.playing(), p.S.repeat], [['a', .8], 'one']);
  // Set anew near the end, with the next round waiting on the spare deck already.
  p.to(198); await p.pass(200);
  p.SPEED.set('a', 1.1); await p.pass(3000);
  assert.deepEqual(p.playing(), ['a', 1.1]);
});

test('music taken over with a speed and a repeat keeps both, and its speed teaches nothing', async () => {
  const p = player();
  p.S.repeat = 'one';
  p.FITS.hand('a', 's', .7, 0); p.FITS.settle('a', 60, 200); p.FITS.ended('a', {});
  p.adopt({ queue: ['a', 'b'], qi: 0, track: 'a', repeat: true });
  p.loadAt(0, true); p.holdRate(.9);
  assert.deepEqual([p.S.repeat, p.playing()], ['one', ['a', .9]], 'the other device\'s speed, not the remembered one');
  p.to(199.5); await p.pass(1500);
  assert.deepEqual(p.playing(), ['a', .9], 'the same song goes on as it came');
  // The next song has nothing of it, and with it the taken over song is its own again.
  const kept = JSON.stringify(p.kept.get('fits'));
  p.LS.heard = 190;
  p.next(); await p.pass(100);
  assert.deepEqual(p.playing(), ['b', 1]);
  assert.equal(JSON.stringify(p.kept.get('fits')), kept);
  // Without a speed of its own neither: let run at another device's speed is not let run as recorded.
  p.holdRate(.9); p.LS.heard = 190; p.next(); await p.pass(100);
  assert.equal(p.kept.get('fits').songs.b, undefined);
  p.holdRate(.9); p.LS.heard = 190; p.soundedAs(); p.SPEED.newQueue(); p.loadAt(0, true);
  assert.equal(p.kept.get('fits').songs.c, undefined, 'nor when a new list begins');
  assert.match(source('playQueue'), /soundedAs\(\);\n\s*SPEED\.newQueue\(\);/);
  assert.equal(p.SPEED.of('a'), .7);
  // Another song with an on from the other device: its list, at its speed.
  p.adopt({ queue: ['c', 'b'], qi: 0, track: 'c', repeat: true });
  p.loadAt(0, true); p.holdRate(1.25);
  assert.deepEqual([p.S.repeat, p.playing()], ['all', ['c', 1.25]]);
});

test('another device takes a slowed song on repeat: it hears the real speed and on, nothing of what is remembered', async () => {
  const p = player();
  p.SPEED.set('a', .8); await p.pass(400);
  p.LS.heard = 60; p.FITS.settle('a', 60, 200);
  p.setRepeat('one');
  const said = p.snapshot(true);
  assert.deepEqual([said.rate, said.repeat, said.track], [.8, true, 'a']);
  assert.doesNotMatch(JSON.stringify(said), /fits|diary|"own"|perSong|"song"|"hand"/);
  p.saveHere(true);
  assert.equal(p.kept.get('here').repeat, 'one', 'a restart knows which repeat');
  // Everything that is written or sent goes through one of these; neither file knows a home, a file or a log of values.
  for (const f of ['fits.js', 'diary.js']) assert.doesNotMatch(fs.readFileSync(new URL('../../app/' + f, import.meta.url), 'utf8'), /fetch\(|home\.|XMLHttp|DESK|console\.(log|info|debug)/, f);
  for (const f of ['home.js', 'listening-profile.js']) assert.doesNotMatch(fs.readFileSync(new URL('../../app/' + f, import.meta.url), 'utf8'), /still-music-diary|'fits'|FITS|DIARY/, f);
});

test('Undo in a playlist while this song repeats: the song, its speed and its round go on', async () => {
  const p = player({ speed: { speed: .5 } });
  p.soundAt(p.env.audio, p.SPEED.fxOf('a'), 0);
  p.S.playlists = [{ id: 'p', name: 'Drive', items: [{ trackId: 'a', title: 'a' }, { trackId: 'b', title: 'b' }] }];
  p.setRepeat('one');
  p.to(190); await p.pass(200);
  const plan = p.env.XF.plan;
  await p.removeFromPlaylist('p', p.S.playlists[0].items[0], 0);
  await p.env.undo();
  assert.deepEqual(p.S.playlists[0].items.map((x) => x.trackId), ['a', 'b']);
  assert.equal(p.env.XF.plan, plan);
  await p.pass(20500);
  assert.deepEqual([p.playing(), p.S.repeat, p.crossed.length], [['a', .5], 'one', 1]);
});

test('Learn what I like turned off: the diary and every remembered speed are gone, the repeating song plays on', async () => {
  const p = player();
  p.SPEED.set('a', .8); await p.pass(400);
  p.LS.heard = 60; p.FITS.settle('a', 60, 200);
  p.SPEED.set('b', 1);
  p.setRepeat('one');
  p.rec.enabled = false;
  p.sigForget(); await p.pass(400);
  assert.deepEqual([p.env.DIARY.forgot, p.FITS.count, p.kept.get('fits')], [1, 0, null]);
  assert.deepEqual([p.playing(), p.S.repeat], [['a', 1], 'one']);
  p.to(199.5); await p.pass(1500);
  assert.deepEqual([p.playing(), p.kept.get('fits')], [['a', 1], null], 'and nothing new is kept');
});

test('the system\'s media panel has the place in the song and the speed it runs at', () => {
  const told = [], env = { playDur: () => 200, paintSeek() {}, $$: () => [], navigator: { mediaSession: { setPositionState: (x) => told.push(x) } }, remote: () => false, audio: { currentTime: 40, playbackRate: .5 } };
  run(['pace', 'updateTime'], env).updateTime();
  assert.deepEqual(told, [{ duration: 200, position: 40, playbackRate: .5 }]);
});
