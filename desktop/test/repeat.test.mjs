// Repeat: off, the list, this song, as on the phone (Playback.kt, PlaybackService.kt).
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import './words-setup.mjs';
import { run, source } from './app-source.mjs';

const app = fs.readFileSync(new URL('../../app/app.js', import.meta.url), 'utf8');
const html = fs.readFileSync(new URL('../../app/index.html', import.meta.url), 'utf8');

/** A button as paintRepeat uses it. */
const button = () => ({ at: {}, icon: '', setAttribute(k, v) { this.at[k] = String(v); }, querySelector() { return { setAttribute: (k, v) => { this.icon = v; } }; } });
function player({ songs = 3, qi = 0, away = false } = {}) {
  const queue = Array.from({ length: songs }, (_, i) => 's' + i), b = button();
  const env = {
    S: { queue, qi, repeat: false, byId: new Map(queue.map((id) => [id, { id }])), autoFrom: Infinity },
    XF: { key: 'k', plan: null, i: -1, id: null, timer: 0, seek: null }, LS: { id: queue[qi], touches: null },
    T: { repeat: 'Repeat' }, w: (k) => STRINGS.en[k], $$: () => [b], loaded: [], calm: 0, said: [], b,
    chain: { calm: () => env.calm++ }, remote: () => away, current: () => env.S.byId.get(env.S.queue[env.S.qi]),
    audio: { paused: false }, glyphRepeat() {}, takeSkipPath() {}, playReady: () => false, autoplayPicks: () => [], planMode: () => '', renderSide() {},
    loadAt: (i) => env.loaded.push(i), tell: (a) => env.said.push(a), replanNext: () => { env.XF.key = null; env.XF.timer = 0; },
  };
  return { env, ...run(['stillThere', 'setRepeat', 'paintRepeat', 'upcoming', 'next', 'neighbour'], env) };
}

test('the button goes off, all, one, off, and says which', () => {
  const p = player(), { S, b } = p.env, seen = [];
  const pressed = app.match(/case 'repeat':\n\s*if \(remote\(\)\) return remoteMode\('repeat', !S\.repeat\);\n\s*(setRepeat\(.*\);)/)[1];
  const press = new Function('S', 'setRepeat', pressed);
  for (let i = 0; i < 4; i++) { p.paintRepeat(); seen.push([S.repeat, b.at['aria-pressed'], b.at['aria-label'], b.icon]); press(S, p.setRepeat); }
  assert.deepEqual(seen, [
    [false, 'false', 'Repeat', '#i-repeat'], ['all', 'true', 'Repeat', '#i-repeat'],
    ['one', 'true', 'Repeat this song', '#i-repeat-one'], [false, 'false', 'Repeat', '#i-repeat'],
  ]);
  for (const id of ['i-repeat', 'i-repeat-one']) assert.ok(html.includes(`id="${id}"`), id);
  assert.equal(STRINGS.de['repeat.one'], 'Diesen Song wiederholen');
});

test('this song: it comes again when it runs out, Next goes on as if repeat were off', () => {
  const p = player({ qi: 1 });
  p.setRepeat('one');
  assert.equal(p.upcoming(), 1);
  p.next(true);
  p.next();
  assert.deepEqual(p.env.loaded, [1, 2]);
  // At the end of the list Next does not start over, and no swipe shows the first song.
  const last = player({ qi: 2 });
  last.setRepeat('one');
  last.next();
  assert.deepEqual(last.env.loaded, []);
  assert.equal(last.neighbour(1), null);
});

test('the list: it goes on, and starts over past its end', () => {
  const p = player({ qi: 2 });
  p.setRepeat('all');
  assert.equal(p.upcoming(), 0);
  assert.equal(p.neighbour(1).id, 's0');
  p.next(true);
  assert.deepEqual(p.env.loaded, [0]);
});

test('a song deleted meanwhile, playing or waiting, never ends the music while others wait', () => {
  // The song on repeat was deleted while it played: the next one follows, and at the end none starts over.
  const one = player({ qi: 1 });
  one.setRepeat('one');
  one.env.S.byId.delete('s1');
  assert.equal(one.upcoming(), 2);
  one.next(true);
  assert.deepEqual(one.env.loaded, [2]);
  const last = player({ qi: 2 });
  last.setRepeat('one');
  last.env.S.byId.delete('s2');
  assert.equal(last.upcoming(), -1);
  // Deleted on another device, it still stands in the queue: passed over, also when the list starts over.
  const list = player({ songs: 4 });
  list.setRepeat('all');
  list.env.S.byId.delete('s1');
  assert.deepEqual([list.upcoming(), list.neighbour(1).id], [2, 's2']);
  list.next(true);
  Object.assign(list.env.S, { qi: 3 });
  list.env.S.byId.delete('s0');
  assert.deepEqual([list.upcoming(), list.neighbour(1).id], [2, 's2']);
  list.next(true);
  assert.deepEqual(list.env.loaded, [2, 2]);
  // What autoplay adds is found behind them too.
  const more = player({ qi: 0, songs: 2 });
  more.env.S.byId.delete('s1');
  more.env.S.byId.set('new', { id: 'new' });
  more.env.autoplayPicks = () => [{ id: 'new' }];
  more.next(true);
  assert.deepEqual([more.env.S.queue, more.env.loaded], [['s0', 's1', 'new'], [2]]);
});

test('switched near the end of a song, what follows is planned again, only when it is another one', () => {
  const p = player({ qi: 0 }), { XF } = p.env;
  XF.plan = { echoed: true };
  p.setRepeat('all');
  assert.ok(XF.plan && XF.key === 'k', 'the next song stays the next song');
  p.setRepeat('one');
  assert.deepEqual([XF.plan, XF.key, p.env.calm], [null, null, 1]);
  XF.key = 'k';
  p.setRepeat(false);
  assert.equal(XF.key, null);
  const last = player({ qi: 2 });
  last.setRepeat('all');
  assert.equal(last.env.XF.key, null, 'the last song goes on to the first one now');
});

/** One tick near the end of the playing song: what was planned. */
async function tick(songs, repeat) {
  const cued = [], p = player({ songs });
  Object.assign(p.env.S, { repeat });
  Object.assign(p.env, {
    cued, XF: { key: null, plan: null, i: -1, id: null, timer: 0, seek: null }, scrubbing: false, readySkip() {}, crossfades: () => true,
    audio: { paused: false, duration: 100, currentTime: 80 }, chain: { spare: {}, prepare() {} }, cue: (deck, t) => cued.push(t.id),
    measureTrack: async () => {}, fadePlan: () => ({ at: 95, offset: 0 }), xfFx: () => ({}), nextAt: (x) => x.at, pace: () => 1, waitFx() {},
  });
  await run(['stillThere', 'upcoming', 'crossTick'], p.env).crossTick();
  return { cued, gapless: !!p.env.XF.plan?.gapless };
}

test('a song that repeats waits on the spare deck and never blends into itself, round after round', async () => {
  assert.deepEqual(await tick(3, 'one'), { cued: ['s0'], gapless: true });
  // A list of one song on repeat is the same thing; two songs blend.
  assert.deepEqual(await tick(1, 'all'), { cued: ['s0'], gapless: true });
  assert.deepEqual(await tick(2, 'all'), { cued: ['s1'], gapless: false });
  // A plan still being measured for the song that was next does not come in over it.
  assert.match(source('crossTick'), /if \(XF\.key !== key \|\| XF\.id !== b\.id \|\| !plan\) return;/);
  // The second round has the first one's place and name: only a cleared key plans it.
  assert.match(source('arrived'), /XF\.seek = XF\.key = null;/);
});

test('another device hears and sets on or off; on leaves this song alone, off ends it', () => {
  const p = player({ away: true }), { S, b } = p.env;
  p.setRepeat('one'); p.setRepeat(true);
  assert.equal(S.repeat, 'one');
  p.paintRepeat();
  assert.deepEqual([b.icon, b.at['aria-label'], b.at['aria-pressed']], ['#i-repeat', 'Repeat', 'true'], 'a remote shows on, not which');
  p.setRepeat(false); p.setRepeat(true);
  assert.equal(S.repeat, 'all');
  // The phone reads true or false only; the player's own notes keep which it was.
  assert.match(source('snapshot'), /repeat: !!S\.repeat/);
  assert.match(source('saveHere'), /\.\.\.snapshot\(true\), repeat: S\.repeat/);
  assert.match(app, /if \(action === 'repeat'\) \{ setRepeat\(value !== 0\); return updateNow\(\); \}/);
});

test('what another device or the last start said is taken over', () => {
  const S = { queue: ['a', 'b'], qi: 0, repeat: false };
  const { adopt } = run(['adopt'], { S, goodTokens: () => false, takeShared: () => null });
  const take = (was, repeat, more) => { Object.assign(S, { queue: ['a', 'b'], qi: 0, repeat: was }); adopt({ repeat, ...more }); return S.repeat; };
  assert.deepEqual([take(false, true), take(false, 'one'), take('one', true), take('one', false), take('all', undefined)], ['all', 'one', 'one', false, false]);
  // An old "this song" here was for that song: another one, or another list, plays there with the list on repeat.
  assert.equal(take('one', true, { queue: ['x', 'y'], qi: 0, track: 'x' }), 'all');
  assert.equal(take('one', true, { queue: ['x', 'a'], qi: 1, track: 'a' }), 'one');
  S.repeat = 'one';
  adopt({ qi: 0 });
  assert.equal(S.repeat, 'all', 'the other device went on to the next song');
  // The last start's own notes say which it was.
  assert.equal(take('one', 'one', { queue: ['x'], qi: 0, track: 'x' }), 'one');
});
