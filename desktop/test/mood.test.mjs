// What plays next follows the mood of the session (docs/mood.md, December 2026, after a drive:
// a calm stretch somebody had queued ended in an aggressive song, it was skipped and the next was just as
// aggressive). The nine rules on made up songs: calm, warm (a little more energy than calm), loud.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { moodOf, session, SESSION_GAP } from '../../app/mood.js';
import { plan, pickBy, endOf, addEvent, shareOf, takeShared, probeMay, fitted, runPlan, packLibrary, unpackLibrary, KEPT, SHARED, PROBE_REST } from '../../app/upnext.js';
import { freeplay } from '../../app/freeplay.js';
import { cleanMood, createConnect } from '../../server/connect.mjs';

const DIM = 8;
function rng(seed) { return () => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648; }; }
// Three sounds: each a direction of its own with a little spread, and an energy of its own.
function library() {
  const r = rng(11), tracks = [];
  const sounds = { calm: [0, .2], warm: [0, .4], loud: [3, .88], mid: [5, .55] };
  for (const [name, [axis, energy]] of Object.entries(sounds)) {
    for (let i = 0; i < 14; i++) {
      const v = new Float32Array(DIM);
      v[axis] = 1;
      if (name === 'warm') v[1] = .55; // near calm, a little apart
      for (let k = 0; k < DIM; k++) v[k] += (r() - .5) * .8;
      const n = Math.hypot(...v);
      for (let k = 0; k < DIM; k++) v[k] /= n;
      tracks.push({ id: `${name}${i}`, title: `${name} song ${i}`, artist: `${name} artist ${i % 5}`, v, energy: energy + (r() - .5) * .06, feel: { bpm: 90 + i } });
    }
  }
  return tracks;
}
const TRACKS = library();
const byId = new Map(TRACKS.map((t) => [t.id, t]));
const NO = { plays: 0, skips: 0, last: 0, liked: false, tired: 0 };
const known = new Set(['calm2', 'calm5', 'calm7']), liked = new Set(['loud1']);
const LIB = { tracks: TRACKS, byId, taste: (t) => ({ ...NO, plays: known.has(t.id) ? 6 : 0, liked: liked.has(t.id) }), affinity: new Map() };
const sound = (id) => id?.replace(/\d+$/, '');
const ev = (list) => list.map(([id, how]) => ({ id, how, at: 0 }));
const LOUD_START = [['loud3', 'heard'], ['loud4', 'heard'], ['loud5', 'heard'], ['loud6', 'heard']];
const base = (over = {}) => ({ hour: 15, random: rng(3), skip: new Set(), ...over });
const q = (over) => ({ events: [], current: { id: 'calm0', how: 'heard' }, ahead: [], auto: -1, mode: 'picks', hour: 15, random: rng(5), ...over });

test('rule 1: Freeplay, a radio, autoplay and the tail after your list all follow one mood', () => {
  const events = ev([...LOUD_START, ['calm0', 'picked'], ['calm1', 'picked']]);
  // Freeplay and a radio (Still's songs follow yours), autoplay after a list (its tail), a list's tail.
  const picks = plan(q({ events, current: { id: 'calm2', how: 'picked' }, want: 4 }), LIB).heard.ahead;
  const tail = plan(q({ events, current: { id: 'calm2', how: 'picked' }, mode: 'list', ahead: [{ id: 'calm3', kind: 'list' }, { id: 'loud9', kind: 'pick' }, { id: 'loud10', kind: 'pick' }], auto: 1 }), LIB).heard;
  assert.deepEqual(picks.map(sound), ['calm', 'calm', 'calm', 'calm'], picks.join());
  assert.equal(tail.ahead[0], 'calm3');
  assert.deepEqual(tail.ahead.slice(1).map(sound), ['calm', 'calm'], tail.ahead.join());
  assert.equal(tail.auto, 1);
  // Nothing known about the moment (a start): the old Freeplay scoring.
  const a = pickBy([], 3, LIB, base({ random: rng(9) })).ids;
  const b = freeplay(TRACKS, [], 3, { taste: LIB.taste, affinity: LIB.affinity, avoid: [], random: rng(9) }).map((t) => t.id);
  assert.deepEqual(a, b);
});

test('rule 2: songs you picked set the mood, also after they played; Still\'s count less', () => {
  const m = moodOf(ev([...LOUD_START, ['calm0', 'picked'], ['calm1', 'picked']]), (id) => byId.get(id));
  assert.ok(m.energy < .4, `mood energy ${m.energy}`);
  // The same two calm songs only heard (Still's): the loud start still weighs more.
  const heard = moodOf(ev([...LOUD_START, ['calm0', 'heard'], ['calm1', 'heard']]), (id) => byId.get(id));
  assert.ok(heard.energy > m.energy + .1, `${heard.energy} vs ${m.energy}`);
});

test('rule 3: any early skip is a not now, a liked song too; Something new only when it fitted', () => {
  assert.equal(endOf({ heard: 8, duration: 200 }), 'skipped');
  assert.equal(endOf({ heard: 8, duration: 200, picked: true }), 'skipped');
  // Still's song left after 40 s or a minute was not let run: not now. Two thirds of it is heard.
  assert.equal(endOf({ heard: 40, duration: 200 }), 'skipped');
  assert.equal(endOf({ heard: 130, duration: 200 }), 'skipped');
  assert.equal(endOf({ heard: 135, duration: 200 }), 'heard');
  assert.equal(endOf({ heard: 40, duration: 200, picked: true }), 'picked');
  // A press of Next within the first second counts; any other change that early says nothing.
  assert.equal(endOf({ heard: .2, duration: 200, byNext: true }), 'skipped');
  assert.equal(endOf({ heard: .2, duration: 200 }), null);
  // Not skips: a seek, a failed song, a song saved while it played, after a pause of three minutes or more.
  assert.equal(endOf({ heard: 8, duration: 200, sought: true }), null);
  assert.equal(endOf({ heard: 150, duration: 200, sought: true }), 'heard');
  assert.equal(endOf({ heard: 8, duration: 200, failed: true, byNext: true }), null);
  assert.equal(endOf({ heard: 8, duration: 200, saved: true }), 'heard');
  assert.equal(endOf({ heard: 8, duration: 200, rested: true, byNext: true }), null);
  // The liked loud song skipped in a calm moment: what follows is not loud.
  const events = ev([['calm0', 'picked'], ['calm1', 'picked'], ['loud1', 'skipped']]);
  assert.deepEqual(pickBy(events, 3, LIB, base()).ids.map(sound), ['calm', 'calm', 'calm']);
  // A known song skipped that fitted the mood: looking for something new. One off the mood: only "not now".
  assert.equal(fitted(ev([['calm0', 'picked'], ['calm1', 'heard']]), (id) => byId.get(id), byId.get('calm2')), true);
  assert.equal(fitted(ev([['calm0', 'picked'], ['calm1', 'heard']]), (id) => byId.get(id), byId.get('loud1')), false);
  assert.equal(fitted([], (id) => byId.get(id), byId.get('loud1')), true);
  const app = fs.readFileSync(new URL('../../app/app.js', import.meta.url), 'utf8');
  assert.match(app, /if \(LS\.fitted !== false\) knownSkip\(now\);/);
});

test('rule 4: every skip changes what comes next at once, in every mode, never the skipped sort twice', () => {
  // A loud start, then Still tried a loud song and you skipped it: no loud song next while others are left.
  const events = ev([['calm0', 'picked'], ['calm1', 'heard'], ['calm3', 'heard']]);
  for (const mode of ['picks', 'list', 'mood']) {
    const ahead = mode === 'picks' ? [{ id: 'loud8', kind: 'pick' }, { id: 'loud9', kind: 'pick' }]
      : [{ id: 'calm4', kind: 'list' }, { id: 'loud10', kind: 'list' }, { id: 'calm6', kind: 'list' }, { id: 'loud8', kind: 'pick' }, { id: 'loud9', kind: 'pick' }];
    const p = plan(q({ events, current: { id: 'loud2', how: 'heard' }, mode, ahead, auto: mode === 'picks' ? -1 : 3 }), LIB);
    const after = p.skipped.ahead;
    const tail = mode === 'picks' ? after : after.slice(3);
    assert.ok(tail.every((id) => sound(id) !== 'loud'), `${mode}: ${after.join()}`);
    if (mode === 'mood') assert.notEqual(sound(after[0]), 'loud', after.join());
  }
});

test('rule 5: two continuations; your songs come first in both; a skip changes the rest', () => {
  // The heard loud song keeps a louder line; skipped, the calm one.
  const events = ev([['calm0', 'heard'], ['calm1', 'heard'], ['warm0', 'heard']]);
  const ahead = [{ id: 'mid1', kind: 'mine' }, { id: 'loud8', kind: 'pick' }, { id: 'loud9', kind: 'pick' }, { id: 'calm9', kind: 'mine' }];
  const p = plan(q({ events, current: { id: 'loud2', how: 'heard' }, ahead, want: 3 }), LIB);
  for (const path of [p.heard, p.skipped]) assert.deepEqual(path.ahead.slice(0, 2), ['mid1', 'calm9']);
  assert.notDeepEqual(p.heard.ahead, p.skipped.ahead);
  // Without songs of yours the first song itself is another: Still tried a loud one in a calm hour.
  const p2 = plan(q({ events: ev([['calm0', 'heard'], ['calm1', 'heard'], ['calm3', 'heard']]), current: { id: 'loud2', how: 'heard' }, want: 3 }), LIB);
  assert.notDeepEqual(p2.heard.ahead, p2.skipped.ahead);
  assert.ok(p2.skipped.ahead.every((id) => sound(id) !== 'loud'), p2.skipped.ahead.join());
  // In a loud hour one loud song skipped is "not this one", not "nothing loud" (mood.js: a skipped
  // song keeps out only songs more like it than like what you kept).
  const p3 = plan(q({ events: ev(LOUD_START), current: { id: 'loud2', how: 'heard' }, want: 3 }), LIB);
  assert.ok(!p3.skipped.ahead.includes('loud2'));
  // Songs Still keeps where they are (moved by hand, a goosebumps moment) keep their place.
  const held = plan(q({ events, ahead: [{ id: 'loud8', kind: 'pick' }, { id: 'warm5', kind: 'held' }, { id: 'loud9', kind: 'pick' }], want: 3 }), LIB);
  assert.equal(held.heard.ahead[1], 'warm5');
  assert.equal(held.heard.ahead.length, 4);
});

test('rule 6: a probe only after three heard through, never after your songs or twice; a skipped one rests eight', () => {
  const heard3 = ev([['calm0', 'picked'], ['calm1', 'heard'], ['calm3', 'heard'], ['calm4', 'heard']]);
  assert.equal(probeMay(heard3), true);
  assert.equal(probeMay(heard3.slice(0, 2)), false); // only two so far
  assert.equal(probeMay([...heard3.slice(0, 3), { id: 'calm9', how: 'skipped' }, ...heard3.slice(1)]), true);
  assert.equal(probeMay([...heard3.slice(0, 2), { id: 'calm9', how: 'skipped' }, ...heard3.slice(2)]), false);
  assert.equal(probeMay([...heard3, { id: 'calm6', how: 'picked' }]), false);
  assert.equal(probeMay([...heard3.slice(0, -1), { id: 'warm2', how: 'heard', probe: true }]), false);
  assert.equal(probeMay([...heard3, { id: 'calm9', how: 'skipped' }]), false);
  const always = () => 0;
  const tried = pickBy(heard3, 2, LIB, base({ random: always, probes: true }));
  assert.ok(tried.probe, 'a probe was tried');
  assert.equal(sound(tried.probe), 'warm');
  assert.equal(tried.ids[0], tried.probe);
  assert.equal(sound(tried.ids[1]), 'calm');
  // Never right after songs you added (in the plan: Still's first place after them is no probe).
  const after = plan(q({ events: heard3, current: { id: 'calm5', how: 'heard' }, ahead: [{ id: 'calm8', kind: 'mine' }], want: 2, random: always }), LIB);
  assert.equal(after.heard.probe, null);
  // The probe skipped: the safest pick (a song you know that fits), and no probe for the next eight.
  const skipped = [...heard3, { id: tried.probe, how: 'skipped', probe: true, at: 0 }];
  const safe = pickBy(skipped, 1, LIB, base({ random: always, probes: true }));
  assert.ok(known.has(safe.ids[0]), safe.ids.join());
  let later = [...skipped];
  for (let i = 0; i < PROBE_REST - 1; i++) later.push({ id: `calm${i}`, how: 'heard', at: 0 });
  assert.equal(probeMay(later), false);
  later.push({ id: 'calm13', how: 'heard', at: 0 });
  assert.equal(probeMay(later), true);
});

test('rule 7: your lists stay yours; a shuffled or big list keeps its songs, in the mood\'s order', () => {
  const events = ev([['calm0', 'picked'], ['calm1', 'picked']]);
  const list = ['loud8', 'calm4', 'loud9', 'mid2', 'calm6', 'calm8'].map((id) => ({ id, kind: 'list' }));
  const ahead = [...list.slice(0, 2), { id: 'calm10', kind: 'mine' }, ...list.slice(2)];
  const own = plan(q({ events, current: { id: 'calm2', how: 'heard' }, mode: 'list', ahead }), LIB);
  // In its own order: Next plays the list's next song, skipped or not.
  for (const path of [own.heard, own.skipped]) assert.deepEqual(path.ahead, ahead.map((x) => x.id));
  const moody = plan(q({ events, current: { id: 'calm2', how: 'heard' }, mode: 'mood', ahead }), LIB);
  for (const path of [moody.heard, moody.skipped]) {
    assert.deepEqual([...path.ahead].sort(), ahead.map((x) => x.id).sort(), 'the same songs, none lost, none added');
    assert.equal(path.ahead[2], 'calm10', 'your song stays where you put it');
    assert.equal(sound(path.ahead[0]), 'calm');
    assert.equal(path.ahead.indexOf('loud8') > 3 && path.ahead.indexOf('loud9') > 3, true, path.ahead.join());
  }
});

test('rule 8: a session ends after 45 minutes without music', () => {
  const t0 = 1e12;
  const events = [{ id: 'calm0', how: 'picked', at: t0 }, { id: 'calm1', how: 'heard', at: t0 + 4 * 60000 }];
  assert.equal(session(events, t0 + 30 * 60000).length, 2);
  assert.equal(session(events, t0 + 4 * 60000 + SESSION_GAP).length, 0);
  const later = addEvent(events, { id: 'loud1', how: 'heard' }, t0 + 4 * 60000 + SESSION_GAP + 1000);
  assert.deepEqual(later.map((e) => e.id), ['loud1']);
});

test('rule 9: the mood is a short list of events in memory, kept small; another device gets ids and how only', () => {
  let events = [];
  for (let i = 0; i < 80; i++) events = addEvent(events, { id: `calm${i % 14}`, how: i % 3 ? 'heard' : 'skipped', probe: i === 79 }, 1e12 + i * 1000);
  assert.equal(events.length, KEPT);
  assert.equal(events.at(-1).probe, true);
  const shared = shareOf(events);
  assert.equal(shared.length, SHARED);
  assert.deepEqual(Object.keys(shared.at(-1)).sort(), ['how', 'id']);
  assert.deepEqual(takeShared([{ id: 'a', how: 'picked' }, { id: 'b', how: 'loved' }, null, { id: 7, how: 'heard' }, { id: 'c', how: 'skipped', at: 3 }], 5),
    [{ id: 'a', how: 'picked', at: 5 }, { id: 'c', how: 'skipped', at: 5 }]);
  assert.equal(takeShared(undefined), null, 'an older device sends none: this one keeps its own');
  // Nothing of it becomes a setting or a profile: the app keeps it under one store key, read for the session only.
  const app = fs.readFileSync(new URL('../../app/app.js', import.meta.url), 'utf8');
  assert.equal((app.match(/store\.(get|set)\('mood'/g) || []).length >= 2, true);
  assert.doesNotMatch(app, /rec\.profile\.record\('mood/);
});

test('a real drive: loud start, three calm songs queued, their end, one skip, a liked loud song skipped', () => {
  // Phonk heard, then three calm songs queued while the last loud one plays.
  let events = ev(LOUD_START);
  const queued = ['calm0', 'calm1', 'calm2'].map((id) => ({ id, kind: 'mine' }));
  const p = plan(q({ events, current: { id: 'loud7', how: 'heard' }, ahead: [...queued, { id: 'loud8', kind: 'pick' }, { id: 'loud9', kind: 'pick' }], want: 3 }), LIB);
  assert.deepEqual(p.heard.ahead.slice(0, 3), ['calm0', 'calm1', 'calm2']);
  // The first is calm, and every one of them fits the mood of the three.
  const after = moodOf([...events, ...ev([['loud7', 'heard'], ['calm0', 'picked'], ['calm1', 'picked'], ['calm2', 'picked']])], (id) => byId.get(id));
  assert.equal(sound(p.heard.ahead[3]), 'calm', p.heard.ahead.join());
  for (const id of p.heard.ahead.slice(3)) assert.equal(after.tier(byId.get(id)), 0, `${id} fits`);
  // Their end: the calm songs played (picked). Still's next is calm, and a skip of it brings calm again.
  events = ev([...LOUD_START, ['loud7', 'heard'], ['calm0', 'picked'], ['calm1', 'picked']]);
  const end = plan(q({ events, current: { id: 'calm2', how: 'picked' }, want: 3 }), LIB);
  assert.equal(sound(end.heard.ahead[0]), 'calm', end.heard.ahead.join());
  const skipOne = plan(q({ events: [...events, { id: 'calm2', how: 'picked', at: 0 }], current: { id: end.heard.ahead[0], how: 'heard' }, want: 3 }), LIB);
  assert.notEqual(sound(skipOne.skipped.ahead[0]), 'loud', skipOne.skipped.ahead.join());
  // The liked loud song came (say from your list) and you skipped it: the next one is not loud.
  const liked = plan(q({ events: [...events, { id: 'calm2', how: 'picked', at: 0 }], current: { id: 'loud1', how: 'heard' }, want: 3 }), LIB);
  assert.ok(liked.skipped.ahead.every((id) => sound(id) !== 'loud'), liked.skipped.ahead.join());
});

test('the worker gives the same plan as the window, from plain data', () => {
  const { msg } = packLibrary(TRACKS);
  const there = unpackLibrary(structuredClone(msg));
  const m = { events: ev([['calm0', 'picked'], ['calm1', 'heard']]), current: { id: 'warm1', how: 'heard' }, ahead: [{ id: 'mid1', kind: 'mine' }], auto: -1, mode: 'picks', want: 4, hour: 15,
    taste: [...known].map((id) => [id, 6, 0, 0, 0, 0]), affinity: [['calm3', .5]], deny: ['calm4'], skip: ['calm5'], avoid: ['loud2'], paths: ['heard', 'skipped'] };
  const here = runPlan({ ...m, random: rng(4) }, { tracks: TRACKS, byId });
  const far = runPlan({ ...structuredClone(m), random: rng(4) }, there);
  assert.deepEqual(far, here);
  for (const path of [here.heard, here.skipped]) assert.ok(!path.ahead.includes('calm4') && !path.ahead.includes('calm5'));
  // A quick answer (a skip before the worker answered): only the first of Still's places.
  assert.equal(runPlan({ ...m, n: 1, paths: ['skipped'] }, { tracks: TRACKS, byId }).skipped.ahead.length, 2);
});

test('every way to skip lands on the skip path; a song that ran out takes the queue\'s next', () => {
  const app = fs.readFileSync(new URL('../../app/app.js', import.meta.url), 'utf8');
  // The button, a media key and the lock screen, a command from another device, the player's actions, the wheel, a swipe.
  for (const way of [/if \(c === 'next'\) next\(\);/, /case 'next': return next\(\);/, /if \(action === 'next'\) return next\(\);/, /next: \(\) => next\(\),/, /step < 0 \? next\(\) : prev\(\)/, /return dir > 0 \? next\(\) : prevSong/])
    assert.match(app, way);
  const body = app.slice(app.indexOf('function next(ended = false) {'), app.indexOf('function prev() {'));
  assert.match(body, /if \(!ended\) takeSkipPath\(\);\n  const i = stillThere\(S\.qi \+ 1\)[^\n]*\n  if \(i >= 0\) return playReady\(i\) \|\| loadAt\(i, true\);/);
  // next() is called nowhere else with an argument but where the song ended.
  assert.deepEqual(app.match(/\bnext\(true\)/g), ['next(true)']);
  assert.match(app.slice(app.indexOf('function ended() {'), app.indexOf('function next(')), /next\(true\);/);
  // The skip path is what the queue shows afterwards: it is put in the queue, then its first is played.
  const take = app.slice(app.indexOf('function takeSkipPath() {'), app.indexOf('function readySkip() {'));
  assert.match(take, /applyPath\(path\);/);
  assert.match(app.slice(app.indexOf('function applyPath(path) {'), app.indexOf('function takeSkipPath() {')), /S\.queue = \[\.\.\.S\.queue\.slice\(0, S\.qi \+ 1\), \.\.\.ahead\];[\s\S]*paintUpNext\(\);/);
});

test('Still Connect: the mood goes along, an old home or an old device in between breaks nothing', async (t) => {
  assert.equal(cleanMood('x'), null);
  assert.deepEqual(cleanMood([...Array(25)].map((_, i) => ({ id: `s${i}`, how: 'heard', extra: 1 }))).map((e) => e.id), [...Array(20)].map((_, i) => `s${i + 5}`));
  const os = await import('node:os'), path = await import('node:path');
  const data = fs.mkdtempSync(path.join(os.tmpdir(), 'still-mood-'));
  t.after(() => fs.rmSync(data, { recursive: true, force: true }));
  const answers = [];
  const c = await createConnect({ data, writeAtomic: async () => {}, readBody: async (req) => Buffer.from(JSON.stringify(req.body)), send: (res, code, body) => answers.push({ code, body }) });
  const url = new URL('http://h/api/session');
  const put = (body) => c.handle({ method: 'PUT', body }, { end() {} }, url.pathname, url, {}, 'me');
  const get = async () => { await c.handle({ method: 'GET' }, { end() {} }, url.pathname, url, {}, 'me'); return answers.at(-1).body.session; };
  const mood = [{ id: 'calm0', how: 'picked' }, { id: 'loud1', how: 'skipped' }];
  await put({ id: 'desk-1234', claim: true, track: 'calm1', queue: ['calm0', 'loud1', 'calm1'], qi: 2, playing: true, pos: 1, mood });
  assert.deepEqual((await get()).mood, mood);
  // A report without it (only the place) keeps it.
  await put({ id: 'desk-1234', pos: 5 });
  assert.deepEqual((await get()).mood, mood);
  // An older phone takes the music: it sends none, so it takes none over (null), and nothing fails.
  await put({ id: 'phone-5678', claim: true, track: 'calm1', playing: true, pos: 6 });
  assert.equal(answers.at(-1).code, 200);
  assert.equal((await get()).mood, null);
  // A new device reading a session without it (an old home) keeps its own: takeShared gives nothing to take.
  assert.equal(takeShared((await get()).mood), null);
  assert.equal(takeShared({ ...(await get()) }.nothing), null);
});
