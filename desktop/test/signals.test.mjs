// Every touch says something (docs/signals.md, December 2026: "every micro interaction of the user can
// mean things"): what it is worth, what a song's end becomes, what the log learns. Made up songs only.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { prepareCore } from '../../app/sound.js';
import { TOUCH, touched, seekKind, endWith, takeBack, logged, trustOf, hitRate, openingOf, LOG_KEPT, PASSED, REMOVED } from '../../app/signals.js';
import { moodOf, overAt, searchRun } from '../../app/mood.js';
import { pickBy, plan, shareOf, takeShared, addEvent } from '../../app/upnext.js';
import { listeningProfile } from '../../app/listening-profile.js';
import { cleanMood } from '../../server/connect.mjs';

const MIN = 60000, DAY = 864e5;
function rng(seed) { return () => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648; }; }
const TRACKS = (() => {
  const r = rng(11), out = [];
  for (const [name, [axis, energy]] of Object.entries({ calm: [0, .2], soft: [2, .28], loud: [3, .88], mid: [5, .55] })) for (let i = 0; i < 14; i++) {
    const v = new Float32Array(8);
    v[axis] = 1;
    for (let k = 0; k < 8; k++) v[k] += (r() - .5) * .6;
    const n = Math.hypot(...v);
    for (let k = 0; k < 8; k++) v[k] /= n;
    out.push({ id: `${name}${i}`, title: `${name} song ${i}`, artist: `${name} artist ${i % 5}`, v, energy: energy + (r() - .5) * .06, feel: { bpm: 90 + i } });
  }
  return out;
})();
const byId = new Map(TRACKS.map((t) => [t.id, t])), song = (id) => byId.get(id);
const LIB = { tracks: TRACKS, byId, taste: (t) => ({ plays: /[1-6]$/.test(t.id) ? 4 : 0, skips: 0, last: 0, liked: false, tired: 0 }), affinity: new Map() };
const kind = (id) => id?.replace(/\d+$/, '');
const ev = (...list) => list.map(([id, how, w]) => ({ id, how, at: 0, ...(w ? { w } : {}) }));
const L = (o = {}) => ({ heard: 200, duration: 200, picked: false, ...o });

test('a song let run counts more with what you did in it, less with a jump ahead', () => {
  assert.deepEqual(endWith(L()), { how: 'heard', w: 1 });
  // A song nothing was done in: the player keeps null for it.
  assert.deepEqual(endWith(L({ touches: null })), { how: 'heard', w: 1 });
  assert.deepEqual(endWith(L({ touches: null, heard: 4, byNext: true })), { how: 'skipped', w: 1 });
  assert.ok(endWith(L({ touches: { louder: 1 } })).w > 1);
  assert.ok(endWith(L({ touches: { replay: 2 } })).w > endWith(L({ touches: { louder: 1 } })).w);
  assert.ok(endWith(L({ touches: { ahead: 1 } })).w < 1);
  // Two of a kind count, more do not; the whole stays within bounds.
  assert.equal(touched({ replay: 9 }), touched({ replay: 2 }));
  assert.ok(endWith(L({ touches: { hit: 2, save: 2, like: 2 } })).w <= 1.8);
  // Turned down is hardly anything: somebody may only be talking.
  assert.ok(endWith(L({ touches: { softer: 1 } })).w >= .9);
});

test('a skip is clearest at the start and fades to two thirds', () => {
  const at = (heard, o) => endWith(L({ heard, byNext: true, ...o }));
  assert.deepEqual(at(5), { how: 'skipped', w: 1 });
  assert.ok(at(60).w < 1 && at(60).w > at(120).w && at(120).w >= .6);
  assert.equal(at(140).how, 'heard');
  // Left for the song before, or for one you chose: it only gave way.
  assert.ok(at(5, { back: true }).w <= .4);
  assert.ok(at(5, { other: true }).w < 1);
  // A skip after you turned it up is a milder one; after goosebumps it is none.
  assert.ok(at(20, { touches: { louder: 1 } }).w < 1);
  assert.equal(at(20, { touches: { hit: 1 } }).how, 'heard');
  // Asked for less of it, or put away: a no even when it ran to its end.
  assert.deepEqual(endWith(L({ touches: { less: 1 } })), { how: 'skipped', w: 1 });
  assert.deepEqual(endWith(L({ picked: true, touches: { gone: 1 } })), { how: 'skipped', w: 1 });
  assert.equal(endWith(L({ failed: true, touches: { like: 1 } })), null);
});

test('a move in the song: again, a part again, ahead; to the ending or by the player itself nothing', () => {
  assert.equal(seekKind(120, 1, 200, 100), 'again');
  assert.equal(seekKind(10, 0, 200, 10), 'replay');
  assert.equal(seekKind(90, 60, 200, 60), 'replay');
  assert.equal(seekKind(20, 80, 200, 20), 'ahead');
  assert.equal(seekKind(20, 190, 200, 20), null);
  assert.equal(seekKind(20, 25, 200, 20), null);
  assert.equal(seekKind(0, 80, 200, .4), null, 'a handover or a retry starts in the middle');
  // Jumped into it and left soon after: tried, not taken. Listened on for a while: nothing is said.
  assert.deepEqual(endWith(L({ heard: 25, sought: true, touches: { ahead: 1 }, aheadAt: 18 })), { how: 'skipped', w: .6 });
  assert.equal(endWith(L({ heard: 60, sought: true, touches: { ahead: 1 }, aheadAt: 18 })), null);
  assert.equal(endWith(L({ heard: 25, sought: true, touches: { ahead: 1, replay: 1 }, aheadAt: 18 })), null);
  assert.equal(endWith(L({ heard: 25, sought: true })), null);
  assert.equal(endWith(L({ heard: 60, sought: true, touches: { replay: 1 } })).how, 'heard');
});

test('looking for a song: the one you stay on after two skips or more is what you wanted', () => {
  const events = ev(['calm0', 'heard'], ['loud1', 'skipped'], ['loud2', 'skipped']);
  assert.equal(searchRun(events), 2);
  assert.ok(endWith(L({ search: 2 })).w >= 1.5);
  assert.equal(endWith(L({ search: 1 })).w, 1);
  // Songs jumped over do not make a run.
  assert.equal(searchRun(ev(['calm0', 'heard'], ['loud1', 'skipped', PASSED], ['loud2', 'skipped', PASSED])), 0);
  // Back to a skipped song: the skip was a slip.
  assert.deepEqual(takeBack(events, 'loud2').map((e) => e.id), ['calm0', 'loud1']);
  assert.equal(takeBack(events, 'calm0'), events);
});

test('the mood hears the strengths', () => {
  const e = (w) => moodOf(ev(['calm0', 'heard'], ['loud1', 'heard', w], ['calm2', 'heard']), song).energy;
  assert.ok(e(1.8) > e(1) && e(1) > e(.4));
  // Taken out of Up next: nothing like it next. Only jumped over: far milder.
  const away = (w) => moodOf(ev(['mid0', 'heard'], ['loud1', 'skipped', w]), song).away(byId.get('loud2').v);
  assert.ok(away(REMOVED) > away(PASSED) * 1.5);
  // Without strengths everything is as before.
  const plain = moodOf(ev(['calm0', 'heard'], ['loud1', 'skipped']), song), one = moodOf(ev(['calm0', 'heard'], ['loud1', 'skipped', 1]), song);
  assert.equal(plain.score(byId.get('calm3')), one.score(byId.get('calm3')));
});

test('three skipped songs that fitted end a mood; songs that did not fit never do (a real drive)', () => {
  const calm = ev(['calm0', 'picked'], ['calm1', 'picked'], ['calm2', 'heard']);
  const drive = [...calm, ...ev(['loud1', 'skipped'], ['loud2', 'skipped'], ['loud3', 'skipped'])];
  assert.equal(overAt(drive, song), -1);
  for (let s = 1; s < 30; s++) for (const id of pickBy(drive, 3, LIB, { hour: 15, random: rng(s) }).ids) assert.notEqual(kind(id), 'loud');
  assert.equal(kind(pickBy(drive, 1, LIB, { hour: 15, random: rng(4) }).ids[0]), 'calm');
  // Calm songs skipped three times: something else, a song you know, and nothing clearly louder.
  const done = [...calm, ...ev(['calm4', 'skipped'], ['calm5', 'skipped'], ['calm6', 'skipped'])];
  assert.equal(overAt(done, song), 3);
  assert.equal(overAt(done.slice(0, -1), song), -1, 'two are not enough');
  // One that did not fit among them only puts it off by a song.
  assert.equal(overAt([...calm, ...ev(['calm4', 'skipped'], ['loud5', 'skipped'], ['calm5', 'skipped'])], song), -1);
  assert.equal(overAt([...calm, ...ev(['calm4', 'skipped'], ['loud5', 'skipped'], ['calm5', 'skipped'], ['calm6', 'skipped'])], song), 3);
  // An earlier skip of the same sort does not hide it.
  assert.equal(overAt([...ev(['calm9', 'skipped'], ['calm0', 'heard'], ['calm4', 'skipped'], ['calm5', 'skipped'], ['calm6', 'skipped'])], song), 2);
  for (let s = 1; s < 30; s++) {
    const [first] = pickBy(done, 3, LIB, { hour: 15, random: rng(s) }).ids;
    assert.equal(kind(first), 'soft', first);
    assert.ok(LIB.taste(byId.get(first)).plays);
  }
  // Let run, it is the new mood; what was before hardly counts.
  const next = pickBy([...done, ...ev(['soft1', 'heard', 1.6])], 4, LIB, { hour: 15, random: rng(8) }).ids;
  assert.ok(next.filter((id) => kind(id) === 'soft').length >= 3, next.join());
  // Weak words (jumped over, went back) and probes never end a mood.
  assert.equal(overAt([...calm, ...ev(['calm4', 'skipped', .35], ['calm5', 'skipped', .35], ['calm6', 'skipped', .4])], song), -1);
});

test('two misses in a row: the next is no longer left to chance', () => {
  const events = ev(['calm0', 'picked'], ['calm1', 'heard'], ['loud1', 'skipped'], ['loud2', 'skipped']);
  const first = new Set();
  for (let s = 1; s < 25; s++) first.add(pickBy(events, 1, LIB, { hour: 15, random: rng(s) }).ids[0]);
  assert.equal(first.size, 1);
});

test('the plan: what you do in a song moves the heard path; both paths stay', () => {
  const q = (w) => ({ events: ev(['calm0', 'heard'], ['calm1', 'heard']), current: { id: 'mid1', how: 'heard', w }, ahead: [], auto: -1, mode: 'picks', want: 6, hour: 15, random: rng(5) });
  const share = (w) => plan(q(w), LIB).heard.ahead.filter((id) => kind(id) === 'mid').length;
  assert.ok(share(1.8) >= share(.3), `${share(1.8)} ${share(.3)}`);
  assert.deepEqual(plan(q(1.8), LIB, ['skipped']).skipped.ahead, plan(q(.3), LIB, ['skipped']).skipped.ahead);
});

test('Still Connect: the strength goes along, an older device or home only leaves it out', () => {
  const events = addEvent(addEvent([], { id: 'a', how: 'heard', w: 1.5 }, 1e12), { id: 'b', how: 'skipped', w: 1 }, 1e12 + 1);
  const shared = shareOf(events);
  assert.deepEqual(shared, [{ id: 'a', how: 'heard', w: 1.5 }, { id: 'b', how: 'skipped' }]);
  assert.deepEqual(cleanMood(shared), shared);
  assert.deepEqual(takeShared(shared, 5), [{ id: 'a', how: 'heard', at: 5, w: 1.5 }, { id: 'b', how: 'skipped', at: 5 }]);
  for (const w of [99, -1, 0, NaN, '1.5', null]) assert.deepEqual([cleanMood([{ id: 'a', how: 'heard', w }]), takeShared([{ id: 'a', how: 'heard', w }], 5)], [[{ id: 'a', how: 'heard' }], [{ id: 'a', how: 'heard', at: 5 }]]);
});

test('the log stays small and learns which touches mean something', () => {
  let log = [];
  const now = 1e12;
  for (let i = 0; i < LOG_KEPT + 50; i++) log = logged(log, [now + i, 'look', 'x'], now + i);
  assert.equal(log.length, LOG_KEPT);
  assert.equal(logged([[now - 91 * DAY, 'like', 'a']], [now, 'like', 'b'], now).length, 1);
  assert.deepEqual(trustOf([]), {});
  // 20 songs turned up and let run the next day, 20 looked up and skipped the next day, 20 untouched half and half.
  const rows = [];
  for (let i = 0; i < 20; i++) {
    rows.push([now, 'louder', 'u' + i], [now, 'look', 'l' + i]);
    rows.push([now + DAY, 'end', 'u' + i, { how: 'heard' }], [now + DAY, 'end', 'l' + i, { how: 'skipped' }], [now + DAY, 'end', 'n' + i, { how: i % 2 ? 'heard' : 'skipped' }]);
  }
  const t = trustOf(rows);
  assert.ok(t.louder > 1.2 && t.louder <= 1.6, `louder ${t.louder}`);
  assert.ok(t.look < .8 && t.look >= .4, `look ${t.look}`);
  // One case hardly moves it, and the same session says nothing.
  const one = trustOf([[now, 'louder', 'a'], [now + DAY, 'end', 'a', { how: 'skipped' }]]).louder;
  assert.ok(one > .75 && one < 1, `one ${one}`);
  assert.equal(trustOf([[now, 'louder', 'a'], [now + 5 * MIN, 'end', 'a', { how: 'heard' }]]).louder, undefined);
  assert.ok(endWith(L({ touches: { louder: 1 } }), { louder: 1.6 }).w > endWith(L({ touches: { louder: 1 } })).w);
  for (const k of Object.keys(t)) assert.ok(k in TOUCH);
});

test('how often a song Still chose was let run: only its own choices, only that week', () => {
  const now = 1e12, end = (days, by, how) => [now - days * DAY, 'end', 'a', { by, how }];
  const log = [end(9, 'still', 'heard'), end(8, 'still', 'skipped'), end(2, 'me', 'heard'), end(2, 'list', 'skipped'), end(1, 'still', 'heard'), end(1, 'still', 'heard'), end(.5, 'still', 'skipped')];
  assert.deepEqual(hitRate(log, now), { n: 3, kept: 2 });
  assert.deepEqual(hitRate(log, now - 7 * DAY), { n: 2, kept: 1 });
});

test('a session begins like an earlier one at this hour, never like one at another', () => {
  const night = new Date(2026, 11, 15, 23, 0).getTime(), noon = new Date(2026, 11, 16, 12, 0).getTime(), now = new Date(2026, 11, 17, 22, 30).getTime();
  const rows = [
    ...['calm0', 'calm1', 'calm2', 'calm3', 'calm4'].map((id, i) => ({ id, at: night + i * 3 * MIN, how: i === 1 ? 'skipped' : 'heard' })),
    ...['loud0', 'loud1', 'loud2'].map((id, i) => ({ id, at: noon + i * 3 * MIN, how: 'heard' })),
  ];
  for (let s = 1; s < 20; s++) {
    const open = openingOf(rows, now, rng(s));
    assert.deepEqual(open.map((e) => e.id), ['calm4', 'calm3', 'calm2', 'calm0']);
    assert.equal(kind(pickBy(open, 1, LIB, { hour: 22, random: rng(s) }).ids[0]), 'calm');
  }
  assert.deepEqual(openingOf(rows, new Date(2026, 11, 17, 6, 0).getTime()), []);
  assert.deepEqual(openingOf([], now), []);
});

test('in the long run a touched listen counts more, and only with learning on', () => {
  const data = {}, store = { get: (k, d) => data[k] ?? d, set: (k, v) => { data[k] = v; } };
  let on = true;
  const weight = (touch) => { for (const k of Object.keys(data)) delete data[k]; const p = listeningProfile(store, () => on, () => 1e12); p.record('listen', 'a', { heard: 100, duration: 200, touch }); return p.model(() => null).weight('a', 0); };
  assert.ok(weight(.5) > weight(0));
  assert.equal(weight(-1), weight(0), 'a touch against it is for the moment only');
  const p = listeningProfile(store, () => on, () => 1e12);
  assert.deepEqual(p.ends(), [{ id: 'a', at: 1e12, how: 'heard' }]);
  on = false;
  assert.deepEqual(p.ends(), []);
});

test('the sound is known without the mood words: a new computer whose home has not sent them picks by sound too', () => {
  const vec = (n, s) => Float32Array.from({ length: n }, (_, i) => Math.sin(i * s));
  const { v, z } = prepareCore([1, 2, 3].map((s) => vec(512, s)), [1, 2, 3].map((s) => vec(768, s)), null);
  assert.equal(v.length, 3);
  assert.equal(z, null);
  const app = fs.readFileSync(new URL('../../app/app.js', import.meta.url), 'utf8');
  const body = app.slice(app.indexOf('async function refreshSound() {'), app.indexOf('function showMixes() {'));
  assert.ok(body.indexOf('await prepareOff(') < body.indexOf('if (wait) return;'), 'the vectors come before the wait for the words');
});
