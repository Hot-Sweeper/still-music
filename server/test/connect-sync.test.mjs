// Still Connect never leaves a device showing another song than the one that plays (connect-sync.js, connect.mjs).
// The case behind it: the phone showed "MONTAGEM SPOOKY", playing from Sounds like "drill", shuffle off, while
// the computer played "VIRA FESTA" from Peak with shuffle on. The home had the right song, place and length
// but an older queue and context, and the computer's short reports never said them again.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { createConnect, cleanMeta } from '../connect.mjs';
import { deviceIcon, FULL_EVERY, metaOf, pictureOf, wantsFull, applyPatch, consistent } from '../../app/connect-sync.js';

async function home() {
  const data = await fs.mkdtemp(path.join(os.tmpdir(), 'still-connect-'));
  const answers = [];
  const send = (res, code, body) => { answers.push({ code, body }); res.end?.(); };
  const readBody = async (req) => Buffer.from(JSON.stringify(req.body));
  const c = await createConnect({ data, writeAtomic: async () => {}, readBody, send });
  return { c, answers, done: () => fs.rm(data, { recursive: true, force: true }) };
}
function line(c, id, kind = 'computer') {
  const req = Object.assign(new EventEmitter(), { method: 'GET' });
  const events = [];
  const res = { writeHead() {}, flushHeaders() {}, write(s) { const m = /^event: (\w+)\ndata: (.*)\n/.exec(s); if (m) events.push({ event: m[1], ...JSON.parse(m[2]) }); }, end() {} };
  c.handle(req, res, '/api/live', new URL(`http://h/api/live?id=${id}&name=Desk&kind=${kind}`), {}, 'me');
  return { events, close: () => req.emit('close') };
}
async function put(h, body) {
  await h.c.handle({ method: 'PUT', body }, { end() {} }, '/api/session', new URL('http://h/api/session'), {}, 'me');
  return h.answers.at(-1);
}
/** What a watching device ends up with: the session, then every patch in order (as app.js and Connect.kt apply them). */
function watched(events) {
  let s = null;
  for (const e of events) {
    if (e.event === 'session') s = e.session;
    if (e.event === 'patch') s = applyPatch(s, e.patch).session;
  }
  return s;
}

test('desktop recognizes a watch on current and older homes without relying on the label alone', () => {
  const legacy = { id: 'watch-123', name: 'Still Watch · Remote', kind: 'computer' };
  assert.equal(deviceIcon({ id: 'abc', name: 'Watch', kind: 'watch' }), 'watch');
  assert.equal(deviceIcon(legacy), 'watch');
  assert.equal(deviceIcon({ ...legacy, id: 'desktop' }), 'computer');
  assert.equal(deviceIcon({ ...legacy, name: 'Desk' }), 'computer');
  assert.equal(deviceIcon({ ...legacy, kind: 'phone' }), 'phone');
});

test('a device shows what it plays through, else what it is, with fallbacks for glyphs not there yet', () => {
  const all = () => true;
  assert.equal(deviceIcon({ kind: 'laptop', out: { kind: 'airpods-max' } }, all), 'airpods-max');
  assert.equal(deviceIcon({ kind: 'laptop', out: { kind: 'speaker' } }, all), 'laptop');
  assert.equal(deviceIcon({ kind: 'desktop', out: { kind: 'headphones-wired' } }), 'computer');
  assert.equal(deviceIcon({ kind: 'tablet' }), 'phone');
  assert.equal(deviceIcon({ kind: 'tablet' }, all), 'tablet');
  assert.equal(deviceIcon({ kind: 'phone', out: { kind: 'tv' } }, (id) => id === 'phone'), 'phone');
  assert.equal(deviceIcon({ kind: 'nonsense' }, all), 'computer');
});

test('the computer reads its output from PipeWire, through virtual sinks', async () => {
  const { classify } = (await import('node:module')).createRequire(import.meta.url)('../../desktop/audio-out.js');
  const real = { index: 72, name: 'alsa_output.pci.analog-stereo', description: 'Built-in Audio Analog Stereo', active_port: 'analog-output-lineout',
    ports: [{ name: 'analog-output-lineout', type: 'Line' }, { name: 'analog-output-headphones', type: 'Headphones' }], properties: { 'device.bus': 'pci' } };
  const remap = { index: 39, name: 'headphones_normal', description: 'Headphones', properties: { 'node.virtual': 'true', 'device.class': 'filter', 'node.group': 'remap-1' } };
  const feed = { sink: 72, properties: { 'node.group': 'remap-1' } };
  assert.deepEqual(classify([real, remap], [feed], 'headphones_normal'), { kind: 'headphones-wired', name: 'Headphones' });
  assert.equal(classify([real], [], real.name).kind, 'speaker');
  assert.equal(classify([{ ...real, active_port: 'analog-output-headphones' }], [], real.name).kind, 'headphones-wired');
  const bt = (description, ff) => ({ index: 5, name: 'bluez_output.AA_BB.1', description, properties: { 'device.api': 'bluez5', ...(ff ? { 'device.form_factor': ff } : {}) } });
  assert.deepEqual(classify([bt('Ada’s AirPods Max')], [], 'bluez_output.AA_BB.1'), { kind: 'airpods-max', name: 'Ada’s AirPods Max' });
  assert.equal(classify([bt('AirPods Pro')], [], 'bluez_output.AA_BB.1').kind, 'airpods');
  assert.equal(classify([bt('JBL Flip 6', 'speaker')], [], 'bluez_output.AA_BB.1').kind, 'speaker-bluetooth');
  assert.equal(classify([bt('WH-1000XM5', 'headset')], [], 'bluez_output.AA_BB.1').kind, 'headphones');
  const hdmi = { index: 9, name: 'alsa_output.pci.hdmi-stereo', description: 'GA102 Digital Stereo (HDMI) [LG TV SSCR2]', active_port: 'hdmi-output-0', ports: [{ name: 'hdmi-output-0', type: 'HDMI' }], properties: {} };
  assert.deepEqual(classify([hdmi], [], hdmi.name), { kind: 'tv', name: 'LG TV SSCR2' });
  assert.equal(classify([], [], 'gone'), null);
});

test('the home passes on what a device is and what it plays through, and hears when that changes', async (t) => {
  const h = await home();
  t.after(h.done);
  const phone = line(h.c, 'phone-1', 'phone');
  const laptop = line(h.c, 'laptop-1', 'laptop');
  t.after(() => { laptop.close(); phone.close(); });
  let list = phone.events.filter(e => e.event === 'devices').at(-1).devices;
  assert.deepEqual(list.map(d => [d.kind, d.out]), [['phone', undefined], ['laptop', undefined]]);
  await h.c.handle({ method: 'PUT', body: { id: 'laptop-1', out: { kind: 'airpods-max', name: 'AirPods Max' } } }, { end() {} }, '/api/device', new URL('http://h/api/device'), {}, 'me');
  list = phone.events.filter(e => e.event === 'devices').at(-1).devices;
  assert.deepEqual(list.find(d => d.id === 'laptop-1').out, { kind: 'airpods-max', name: 'AirPods Max' });
  await put(h, { id: 'laptop-1', claim: true });
  assert.deepEqual(watched(phone.events).device.out, { kind: 'airpods-max', name: 'AirPods Max' });
  await h.c.handle({ method: 'PUT', body: { id: 'laptop-1', out: { kind: 'jetpack' } } }, { end() {} }, '/api/device', new URL('http://h/api/device'), {}, 'me');
  assert.equal(phone.events.filter(e => e.event === 'devices').at(-1).devices.find(d => d.id === 'laptop-1').out, undefined, 'an unknown output is no output');
  assert.equal(watched(phone.events).device.out, undefined);
});

test('the home preserves watch identity on the live list and session reports', async (t) => {
  const h = await home();
  t.after(h.done);
  const desktop = line(h.c, 'desktop');
  const watch = line(h.c, 'watch-123', 'watch');
  const unknown = line(h.c, 'unknown', 'other');
  t.after(() => { unknown.close(); watch.close(); desktop.close(); });
  const list = desktop.events.filter(e => e.event === 'devices').at(-1).devices;
  assert.deepEqual(list.map(d => d.kind), ['computer', 'watch', 'computer']);
  await put(h, { id: 'watch-123', claim: true });
  assert.equal(watched(desktop.events).device.kind, 'watch');
  await put(h, { id: 'standalone', kind: 'watch', claim: true });
  assert.equal(watched(desktop.events).device.kind, 'watch');
});

const PEAK = ['vira-festa', 'epinose', 'supersonico'];
const DRILL = ['montagem-spooky', 'scary-creep', 'acidic'];
const peakCtx = { name: 'Peak', key: 'playlist:peak' };
const drillCtx = { name: 'Sounds like “drill”', key: 'sound:drill' };
const vira = { id: 'vira-festa', title: 'VIRA FESTA', artist: 'Sayfalse, Aditya Sharma, TRXSHBXY', album: '', duration: 138.02, hasCover: true };

test('a whole picture whenever more than the place changed, and every half minute', () => {
  const snap = { track: 'vira-festa', qi: 0, shuffle: true, repeat: false, queue: PEAK, ctx: peakCtx, order: null };
  const sent = { picture: pictureOf(snap), at: 1000 };
  assert.equal(wantsFull({ picture: pictureOf(snap), sent, now: 2000 }), false, 'only the place: a short report');
  assert.equal(wantsFull({ picture: pictureOf({ ...snap, track: 'epinose', qi: 1 }), sent, now: 2000 }), true, 'the next song');
  assert.equal(wantsFull({ picture: pictureOf({ ...snap, shuffle: false }), sent, now: 2000 }), true, 'shuffle');
  assert.equal(wantsFull({ picture: pictureOf({ ...snap, repeat: true }), sent, now: 2000 }), true, 'repeat');
  assert.equal(wantsFull({ picture: pictureOf({ ...snap, ctx: drillCtx }), sent, now: 2000 }), true, 'another list');
  assert.equal(wantsFull({ picture: pictureOf({ ...snap, queue: [...PEAK, 'x'] }), sent, now: 2000 }), true, 'the queue');
  assert.equal(wantsFull({ picture: pictureOf({ ...snap, entryIds: ['k1', 'k2'] }), sent, now: 2000 }), true, 'the places (two copies of a song crossed)');
  assert.equal(wantsFull({ picture: pictureOf({ ...snap, autoFrom: 3 }), sent, now: 2000 }), true, 'where autoplay starts');
  assert.equal(wantsFull({ picture: pictureOf(snap), sent, now: 1000 + FULL_EVERY }), true, 'half a minute');
  assert.equal(wantsFull({ picture: pictureOf(snap), sent: { ...sent, need: true }, now: 2000 }), true, 'the home asked');
  assert.equal(wantsFull({ claim: true, picture: pictureOf(snap), sent, now: 2000 }), true, 'a claim');
  assert.equal(wantsFull({ picture: pictureOf(snap), sent: null, now: 2000 }), true, 'nothing sent yet');
});

test('changes from the home apply in order: older ones are dropped, a missed one or one that does not fit fetches all', () => {
  const s = { seq: 10, track: 'vira-festa', queue: PEAK, qi: 0 };
  assert.equal(applyPatch(s, { seq: 9, track: 'montagem-spooky' }).stale, true);
  assert.equal(applyPatch(s, { seq: 10, track: 'montagem-spooky' }).stale, true);
  const next = applyPatch(s, { seq: 11, track: 'epinose', qi: 1, pos: 0 });
  assert.equal(next.stale, false);
  assert.equal(next.refetch, false);
  assert.equal(next.session.track, 'epinose');
  assert.equal(applyPatch(s, { seq: 13, track: 'epinose', qi: 1 }).refetch, true, 'seq 11 and 12 were missed');
  const lost = applyPatch({ seq: 10, track: 'montagem-spooky', queue: DRILL, ctx: drillCtx }, { seq: 11, track: 'vira-festa', qi: 0 });
  assert.equal(lost.refetch, true, 'a song not in its queue cannot be shown from that queue');
  assert.equal(consistent(lost.session), false);
});

test('the song itself travels with it, cleaned', () => {
  assert.deepEqual(metaOf({ ...vira, path: '/x', peaks: [1] }), vira);
  assert.equal(cleanMeta('VIRA FESTA'), null);
  assert.equal(cleanMeta({ title: 'no id' }), null);
  assert.deepEqual(cleanMeta({ ...vira, title: 'x'.repeat(400), duration: 'long', more: 1 }), { ...vira, title: 'x'.repeat(300), duration: 0 });
});

test('a report whose song is not in the queue kept at home asks for everything, and nobody sees another song', async () => {
  const h = await home();
  const desk = line(h.c, 'desk-1234');
  const phone = line(h.c, 'phone-5678', 'phone');
  // The computer plays from Peak and says so.
  await put(h, { id: 'desk-1234', claim: true, track: 'vira-festa', meta: vira, qi: 0, queue: PEAK, ctx: peakCtx, shuffle: true, repeat: false, pos: 50, dur: 138.02, playing: true });
  // Another copy of the same device (or an older report overtaking) puts back the list from before.
  await put(h, { id: 'desk-1234', track: 'montagem-spooky', qi: 0, queue: DRILL, ctx: drillCtx, shuffle: false, repeat: false, pos: 28.7, dur: 28.7, playing: false });
  // The computer's next short report: the place and the song, no queue (it thinks the home has it).
  const r = await put(h, { id: 'desk-1234', track: 'vira-festa', meta: vira, qi: 0, shuffle: true, repeat: false, pos: 52, dur: 138.02, playing: true });
  assert.equal(r.code, 200);
  assert.equal(r.body.need, 'full', 'the home asks for everything again');
  const s = watched(phone.events);
  assert.equal(s.track, 'vira-festa');
  assert.deepEqual(s.queue, ['vira-festa'], 'never the old list, whose first song would show instead');
  assert.equal(s.ctx, null, 'and not the old list\'s name');
  assert.deepEqual(s.meta, vira);
  assert.equal(s.shuffle, true);
  assert.ok(consistent(s));
  // The whole picture again, as the computer sends it on `need`: the phone has all of it.
  await put(h, { id: 'desk-1234', track: 'vira-festa', meta: vira, qi: 0, queue: PEAK, ctx: peakCtx, order: null, autoFrom: null, web: {}, shuffle: true, repeat: false, pos: 52.4, dur: 138.02, playing: true });
  const t = watched(phone.events);
  assert.deepEqual(t.queue, PEAK);
  assert.deepEqual(t.ctx, peakCtx);
  desk.close(); phone.close();
  await h.done();
});

test('a new song without its description drops the old one, so no device shows the song before', async () => {
  const h = await home();
  const phone = line(h.c, 'phone-5678', 'phone');
  await put(h, { id: 'desk-1234', claim: true, track: 'vira-festa', meta: vira, qi: 0, queue: PEAK, ctx: peakCtx, pos: 1, dur: 138, playing: true });
  await put(h, { id: 'desk-1234', track: 'epinose', qi: 1, pos: 0, dur: 129, playing: true });
  const s = watched(phone.events);
  assert.equal(s.track, 'epinose');
  assert.equal(s.meta, null);
  phone.close();
  await h.done();
});

test('the computer\'s rules keep a watching phone right even through a home that keeps an older queue', async () => {
  // A desktop as app.js reports: the whole picture by connect-sync.js, short reports otherwise.
  const h = await home();
  const phone = line(h.c, 'phone-5678', 'phone');
  let sent = null;
  let now = 0;
  async function report(state, claim = false) {
    const picture = pictureOf(state);
    const full = wantsFull({ claim, picture, sent, now });
    const body = { id: 'desk-1234', track: state.track, meta: { ...vira, id: state.track }, qi: state.qi, shuffle: state.shuffle, repeat: false, pos: state.pos, dur: 138, playing: true, ...(claim ? { claim } : {}) };
    if (full) Object.assign(body, { queue: state.queue, ctx: state.ctx, order: null, web: {} });
    const r = await put(h, body);
    if (full) sent = { picture, at: now };
    if (r.body.need === 'full') sent = null;
    return r;
  }
  const st = { track: 'montagem-spooky', qi: 0, queue: DRILL, ctx: drillCtx, shuffle: false, pos: 10 };
  await report(st, true);
  // An old copy of the drill report lands after the Peak one (reports overtaking each other).
  const peak = { track: 'vira-festa', qi: 0, queue: PEAK, ctx: peakCtx, shuffle: true, pos: 0 };
  now = 1000; await report(peak);
  await put(h, { id: 'desk-1234', track: 'montagem-spooky', qi: 0, queue: DRILL, ctx: drillCtx, shuffle: false, pos: 11, dur: 28.7, playing: true });
  // The computer goes on: place only, then the next song.
  now = 2000; await report({ ...peak, pos: 2 });
  now = 3000; await report({ ...peak, pos: 3 });
  let s = watched(phone.events);
  assert.equal(s.track, 'vira-festa');
  assert.deepEqual(s.queue, PEAK, 'healed by the report after the home asked');
  assert.deepEqual(s.ctx, peakCtx);
  assert.equal(s.shuffle, true);
  now = 4000; await report({ ...peak, track: 'epinose', qi: 1, pos: 0 });
  s = watched(phone.events);
  assert.equal(s.track, 'epinose');
  assert.equal(s.queue[s.qi], 'epinose');
  phone.close();
  await h.done();
});

/** A line as a device opens it, with the run that names this start of the app. */
function lineRun(c, id, run, kind = 'computer') {
  const req = Object.assign(new EventEmitter(), { method: 'GET' });
  const events = [];
  const res = { writeHead() {}, flushHeaders() {}, write(s) { const m = /^event: (\w+)\ndata: (.*)\n/.exec(s); if (m) events.push({ event: m[1], ...JSON.parse(m[2]) }); }, end() {} };
  c.handle(req, res, '/api/live', new URL(`http://h/api/live?id=${id}&name=Spacestation&kind=${kind}&run=${run}`), {}, 'me');
  return { events, close: () => req.emit('close') };
}

test('two copies of one device (a copied profile) are kept apart: only the one that plays reports', async () => {
  // What happened: test copies of the desktop app ran with the real profile, so with its device id, and the
  // home took both copies' reports as one device's. The phone then showed one copy's list with the other's song.
  const h = await home();
  const warn = console.warn; const warned = []; console.warn = (m) => warned.push(m);
  const real = lineRun(h.c, 'desk-1234', 'run-real');
  const copy = lineRun(h.c, 'desk-1234', 'run-copy');
  console.warn = warn;
  assert.equal(warned.length, 1, 'the home says so');
  const phone = line(h.c, 'phone-5678', 'phone');
  await put(h, { id: 'desk-1234', run: 'run-real', claim: true, track: 'vira-festa', meta: vira, qi: 0, queue: PEAK, ctx: peakCtx, shuffle: true, repeat: false, pos: 50, dur: 138.02, playing: true });
  // The copy, which played "drill" with shuffle off, reports without taking the music: turned away.
  const r = await put(h, { id: 'desk-1234', run: 'run-copy', track: 'montagem-spooky', qi: 0, queue: DRILL, ctx: drillCtx, shuffle: false, repeat: false, pos: 28.7, dur: 28.7, playing: false });
  assert.equal(r.code, 409);
  // The real one goes on with short reports; the phone sees one device's word, whole.
  await put(h, { id: 'desk-1234', run: 'run-real', track: 'vira-festa', qi: 0, shuffle: true, repeat: false, pos: 52, dur: 138.02, playing: true });
  const s = watched(phone.events);
  assert.equal(s.track, 'vira-festa');
  assert.deepEqual(s.queue, PEAK);
  assert.deepEqual(s.ctx, peakCtx);
  assert.equal(s.shuffle, true);
  assert.equal(s.device.run, 'run-real');
  // The copy hears the real one's changes like any other device (it is one, to the home).
  assert.ok(copy.events.some((e) => e.event === 'patch' && e.patch.pos === 52));
  assert.ok(!real.events.some((e) => e.event === 'patch' && e.patch.pos === 52), 'not its own echo');
  // A command for the device reaches the copy that plays.
  await h.c.handle({ method: 'POST', body: { to: 'desk-1234', run: 'run-real', action: 'pause', from: 'phone-5678' } }, { end() {} }, '/api/command', new URL('http://h/api/command'), {}, 'me');
  assert.equal(real.events.filter((e) => e.event === 'command').length, 1);
  assert.equal(copy.events.filter((e) => e.event === 'command').length, 0);
  // Pressing play on the copy takes the music there, as on any device.
  const c2 = await put(h, { id: 'desk-1234', run: 'run-copy', claim: true, track: 'montagem-spooky', qi: 0, queue: DRILL, ctx: drillCtx, shuffle: false, repeat: false, pos: 0, dur: 28.7, playing: true });
  assert.equal(c2.code, 200);
  assert.equal((await put(h, { id: 'desk-1234', run: 'run-real', track: 'vira-festa', qi: 0, pos: 60, dur: 138.02, playing: true })).code, 409);
  // The copy that plays closes: the session waits, paused; the other copy keeps the device open.
  copy.close();
  const last = watched(phone.events);
  assert.equal(last.playing, false);
  assert.equal(last.track, 'montagem-spooky');
  assert.ok(!phone.events.filter((e) => e.event === 'devices').at(-1).devices.every((d) => d.id !== 'desk-1234'));
  real.close(); phone.close();
  await h.done();
});

test('a device that starts again (a new run, the old one gone) carries on with its session', async () => {
  const h = await home();
  const a = lineRun(h.c, 'desk-1234', 'run-before');
  await put(h, { id: 'desk-1234', run: 'run-before', claim: true, track: 'vira-festa', qi: 0, queue: PEAK, pos: 5, dur: 138, playing: true });
  a.close();
  const b = lineRun(h.c, 'desk-1234', 'run-after');
  assert.equal((await put(h, { id: 'desk-1234', run: 'run-after', track: 'vira-festa', qi: 0, pos: 6, dur: 138, playing: false })).code, 200);
  // And devices that name no run are one device by their id, as before.
  assert.equal((await put(h, { id: 'desk-1234', track: 'vira-festa', qi: 0, pos: 7, dur: 138, playing: false })).code, 200);
  b.close();
  await h.done();
});
