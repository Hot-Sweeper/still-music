// The live line's `sound` command: a remote's per song sound reaches the playing device at once.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { createConnect } from '../connect.mjs';

async function home() {
  const data = await fs.mkdtemp(path.join(os.tmpdir(), 'still-connect-'));
  const answers = [];
  const send = (res, code, body) => { answers.push({ code, body }); res.end?.(); };
  const readBody = async (req) => Buffer.from(JSON.stringify(req.body));
  const c = await createConnect({ data, writeAtomic: async () => {}, readBody, send });
  return { c, answers, done: () => fs.rm(data, { recursive: true, force: true }) };
}

function line(c, id, run = '') {
  const req = Object.assign(new EventEmitter(), { method: 'GET' });
  const events = [];
  const res = { writeHead() {}, flushHeaders() {}, write(s) { const m = /^event: (\w+)\ndata: (.*)\n/.exec(s); if (m) events.push({ event: m[1], ...JSON.parse(m[2]) }); }, end() {} };
  c.handle(req, res, '/api/live', new URL(`http://h/api/live?id=${id}&name=Desk&kind=computer&run=${run}`), {}, 'me');
  return { events, close: () => req.emit('close') };
}

const post = (c, body) => c.handle({ method: 'POST', body }, { end() {} }, '/api/command', new URL('http://h/api/command'), {}, 'me');

test('a sound command reaches the device, cleaned, live or kept', async () => {
  const { c, answers, done } = await home();
  const desk = line(c, 'desk-1234');
  await post(c, { to: 'desk-1234', action: 'sound', song: 'satellites', live: true, from: 'phone-1', adjust: { pan: -3, eq: [0, 0, 0, 20, 0, 0], at: 5, later: 'kept' } });
  const got = desk.events.find((e) => e.event === 'command');
  assert.equal(got.action, 'sound');
  assert.equal(got.song, 'satellites');
  assert.equal(got.live, true);
  assert.equal(got.adjust.pan, -1);
  assert.deepEqual(got.adjust.eq, [0, 0, 0, 12, 0, 0]);
  assert.equal(got.adjust.later, 'kept');
  assert.equal(answers.at(-1).code, 200);
  desk.close();
  await done();
});

test('shuffle and repeat from a remote reach the playing device with their value', async () => {
  const { c, answers, done } = await home();
  const desk = line(c, 'desk-1234');
  await post(c, { to: 'desk-1234', action: 'shuffle', value: 1, from: 'phone-1' });
  assert.equal(answers.at(-1).code, 200);
  await post(c, { to: 'desk-1234', action: 'repeat', value: 0, from: 'phone-1' });
  const got = desk.events.filter((e) => e.event === 'command').map((e) => [e.action, e.value]);
  assert.deepEqual(got, [['shuffle', 1], ['repeat', 0]]);
  desk.close();
  await done();
});

test('a sound without a song or a valid adjust is refused', async () => {
  const { c, answers, done } = await home();
  const desk = line(c, 'desk-1234');
  await post(c, { to: 'desk-1234', action: 'sound', adjust: { pan: 1, at: 5 } });
  assert.equal(answers.at(-1).code, 400);
  await post(c, { to: 'desk-1234', action: 'sound', song: 'x', adjust: { pan: 1 } });
  assert.equal(answers.at(-1).code, 400);
  assert.equal(desk.events.filter((e) => e.event === 'command').length, 0);
  desk.close();
  await done();
});

test('position reports use a recent sample time in the reply and on the live line', async t => {
  const { c, answers, done } = await home();
  const desk = line(c, 'desk-1234');
  t.after(() => { desk.close(); return done(); });
  const now = 1800000000000;
  t.mock.method(Date, 'now', () => now);
  const url = new URL('http://h/api/session');
  async function report(fields, expected) {
    const body = { id: 'phone-1', kind: 'phone', ...fields };
    await c.handle({ method: 'PUT', body }, { end() {} }, url.pathname, url, {}, 'me');
    const reply = answers.at(-1);
    assert.equal(reply.code, 200);
    assert.equal(reply.body.at, expected);
    assert.equal(reply.body.now, now);
    const event = desk.events.at(-1);
    assert.equal((event.patch ?? event.session).at, expected);
    assert.equal(event.now, now);
  }
  await report({ claim: true, playing: true, pos: 10, posAt: now - 180.25 }, now - 180);
  await report({ playing: false, posAt: now - 90 }, now);
  assert.equal(desk.events.at(-1).patch.pos, 10.18);
  await report({ pos: 0, posAt: now + 4999 }, now + 4999);
  for (const posAt of [now - 60000, now - 5000, now + 5000, String(now - 180), null, undefined]) {
    await report({ pos: 12, posAt }, now);
  }
});

test('volume commands reach only the requested player, including zero and relative steps', async t => {
  const { c, answers, done } = await home();
  const desk = line(c, 'desk-1234'), phone = line(c, 'phone-1');
  t.after(() => { desk.close(); phone.close(); return done(); });
  const volume = fields => post(c, { to: 'desk-1234', from: 'phone-1', action: 'volume', ...fields });
  for (const fields of [{ value: 0 }, { value: 0.53 }, { value: 1 }, { step: -0.06 }]) {
    await volume(fields);
    assert.equal(answers.at(-1).code, 200);
    const cmd = desk.events.at(-1);
    assert.equal(cmd.action, 'volume');
    assert.equal(cmd.value, fields.value);
    assert.equal(cmd.step, fields.step);
  }
  for (const fields of [{}, { value: '1' }, { value: null }, { value: -1 }, { value: 1.01 }, { step: 2 }, { value: 0, step: 0.5 }]) {
    await volume(fields);
    assert.equal(answers.at(-1).code, 400);
  }
  assert.equal(desk.events.filter(e => e.event === 'command').length, 4);
  assert.equal(phone.events.filter(e => e.event === 'command').length, 0);
});

test('the volume follows the reporting device, including paused updates and older clients', async t => {
  const { c, answers, done } = await home();
  const phone = line(c, 'phone-1');
  t.after(() => { phone.close(); return done(); });
  const url = new URL('http://h/api/session');
  const report = fields => c.handle({ method: 'PUT', body: { id: 'desk-1234', ...fields } }, {}, url.pathname, url, {}, 'me');
  await report({ claim: true, playing: false, volume: 0.67 });
  assert.equal(phone.events.at(-1).session.volume, 0.67);
  await report({ volume: 0 });
  assert.equal(phone.events.at(-1).patch.volume, 0);
  await report({ pos: 20 });
  await report({ volume: 'bad' });
  await c.handle({ method: 'GET' }, {}, url.pathname, url, {}, 'me');
  assert.equal(answers.at(-1).body.session.volume, 0);
  await report({ id: 'other-desk', claim: true });
  assert.equal(phone.events.at(-1).session.volume, null);
});

test('pause age survives volume and seek, and idle seconds belong to one run', async t => {
  const { c, answers, done } = await home();
  const desk = line(c, 'desk-1234', 'main'), phone = line(c, 'phone-1');
  t.after(() => { desk.close(); phone.close(); return done(); });
  let now = 1800000000000;
  t.mock.method(Date, 'now', () => now);
  const url = new URL('http://h/api/session');
  const report = fields => c.handle({ method: 'PUT', body: { id: 'desk-1234', run: 'main', ...fields } }, {}, url.pathname, url, {}, 'me');
  const read = async () => {
    await c.handle({ method: 'GET' }, {}, url.pathname, url, {}, 'me');
    return answers.at(-1).body.session;
  };
  await report({ claim: true, track: 'old', playing: true, idle: 42 });
  now += 5000;
  const paused = now;
  await report({ playing: false, idle: 0, posAt: now - 80 });
  assert.equal(phone.events.at(-1).patch.pausedAt, paused);
  assert.equal(phone.events.at(-1).patch.idle, 0);
  now += 120000;
  await report({ volume: 0.5 });
  await report({ playing: false, pos: 25, idle: 930 });
  assert.equal((await read()).at, now);
  assert.equal((await read()).pausedAt, paused);
  assert.equal((await read()).idle, 930);
  await report({ idle: '90' });
  assert.equal((await read()).idle, null);
  await report({ idle: -1 });
  assert.equal((await read()).idle, null);
  await report({ playing: true, idle: 12 });
  assert.equal(phone.events.at(-1).patch.pausedAt, null);
  now += 7000;
  desk.close();
  assert.equal(phone.events.at(-2).patch.pausedAt, now);
  await report({ id: 'phone-1', kind: 'phone', claim: true, playing: true });
  assert.equal((await read()).idle, null);
  assert.equal((await read()).pausedAt, null);
});

test('hello distinguishes a previous start of this phone from an open copy', async t => {
  const { c, done } = await home();
  const original = line(c, 'phone-1', 'original');
  const url = new URL('http://h/api/session');
  await c.handle({ method: 'PUT', body: { id: 'phone-1', run: 'original', claim: true } }, {}, url.pathname, url, {}, 'me');
  const copy = line(c, 'phone-1', 'copied');
  original.close();
  const restart = line(c, 'phone-1', 'restart');
  t.after(() => { copy.close(); restart.close(); return done(); });
  assert.equal(copy.events[0].resumedRun, undefined);
  assert.equal(restart.events[0].resumedRun, 'original');
});

test('load targets the owning run and only its playback report confirms the selection', async t => {
  const { c, answers, done } = await home();
  const desk = line(c, 'desk-1234', 'main'), copy = line(c, 'desk-1234', 'copy'), phone = line(c, 'phone-1');
  t.after(() => { desk.close(); copy.close(); phone.close(); return done(); });
  const url = new URL('http://h/api/session');
  const report = fields => c.handle({ method: 'PUT', body: { id: 'desk-1234', run: 'main', ...fields } }, {}, url.pathname, url, {}, 'me');
  await report({ claim: true, track: 'old', playing: false });
  const load = { action: 'load', loadId: 'selection-1', to: 'desk-1234', run: 'main', from: 'phone-1',
    queue: ['song', 'bc:123', 'song'], qi: 1, ctx: { name: 'Road trip' }, play: true, shuffle: true,
    web: { 'bc:123': { title: 'Preview', bc: '123', path: 'local', art: 'file:///local' }, other: {} } };
  for (const fields of [{ queue: [] }, { queue: [null, 1] }, { qi: 3 }, { qi: 0.1 }, { qi: -1 }, { play: false }, { shuffle: 1 }, { loadId: '' }]) {
    await post(c, { ...load, ...fields });
    assert.equal(answers.at(-1).code, 400);
  }
  for (const run of [undefined, 'copy', 'gone']) {
    await post(c, { ...load, run });
    assert.equal(answers.at(-1).code, 409);
  }
  await post(c, load);
  assert.equal(answers.at(-1).code, 200);
  assert.equal(desk.events.filter(e => e.event === 'command').length, 1);
  assert.equal(copy.events.some(e => e.event === 'command'), false);
  assert.equal(phone.events.at(-1).session.track, 'old');
  const cmd = desk.events.at(-1);
  for (const k of ['action', 'loadId', 'from', 'queue', 'qi', 'ctx', 'play', 'shuffle']) assert.deepEqual(cmd[k], load[k]);
  assert.deepEqual(cmd.web, { 'bc:123': { sid: '123', title: 'Preview', artist: '', album: '', duration: 0, art: null } });
  await report({ loadId: load.loadId, playing: true, track: 'bc:123', queue: load.queue, qi: 1 });
  assert.equal(phone.events.at(-1).patch.loadId, load.loadId);
  await report({ volume: 0.52 });
  assert.equal(phone.events.at(-1).patch.loadId, undefined);
  await c.handle({ method: 'GET' }, {}, url.pathname, url, {}, 'me');
  assert.equal(answers.at(-1).body.session.loadId, undefined);
});

test('a library change reaches every open device with its rev', async () => {
  const { c, done } = await home();
  const desk = line(c, 'desk-1234');
  const phone = line(c, 'phone-5678');
  c.library(42);
  for (const l of [desk, phone]) assert.deepEqual(l.events.filter((e) => e.event === 'library').map((e) => e.rev), [42]);
  desk.close(); phone.close();
  await done();
});

test('queue edits go to the owning run and only its report changes the queue', async t => {
  const { c, answers, done } = await home();
  const desk = line(c, 'desk-1234', 'main'), copy = line(c, 'desk-1234', 'copy'), phone = line(c, 'phone-1');
  t.after(() => { desk.close(); copy.close(); phone.close(); return done(); });
  const url = new URL('http://h/api/session');
  const report = fields => c.handle({ method: 'PUT', body: { id: 'desk-1234', run: 'main', ...fields } }, {}, url.pathname, url, {}, 'me');
  const original = { queue: ['a', 'b', 'c', 'b'], entryIds: ['aaaa', 'bbb1', 'cccc', 'bbb2'] };
  await report({ claim: true, track: 'a', playing: false, qi: 0, ...original });
  const edit = { action: 'queue', editId: 'edit-1', to: 'desk-1234', run: 'main', from: 'phone-1' };
  const move = { ...edit, op: 'move', entry: 'bbb2', after: null };
  await post(c, move);
  assert.equal(answers.at(-1).code, 200);
  assert.deepEqual(phone.events.at(-1).session.entryIds, original.entryIds);
  for (const k of ['op', 'entry', 'after', 'from', 'editId']) assert.equal(desk.events.at(-1)[k], move[k]);
  for (const fields of [{ op: 'unknown' }, { editId: '' }, { entry: 2 }, { entry: '' }, { after: 1 }, { after: undefined },
    { after: 'bbb2' }, { op: 'add', id: '' }, { op: 'playNext', id: 1 }, { op: 'remove', entry: null }]) {
    await post(c, { ...move, ...fields });
    assert.equal(answers.at(-1).code, 400);
  }
  for (const run of [undefined, 'copy', 'gone', '']) {
    await post(c, { ...move, run });
    assert.equal(answers.at(-1).code, 409);
  }
  await post(c, { ...edit, op: 'remove', entry: 'bbb1' });
  assert.equal(desk.events.at(-1).op, 'remove');
  for (const op of ['playNext', 'add']) {
    await post(c, { ...edit, op, id: 'bc:123', web: { 'bc:123': { title: 'Preview', path: 'local', art: 'file:///local' }, other: {} } });
    assert.deepEqual(desk.events.at(-1).web, { 'bc:123': { sid: '123', title: 'Preview', artist: '', album: '', duration: 0, art: null } });
  }
  assert.equal(copy.events.some(e => e.event === 'command'), false);
  assert.equal(desk.events.filter(e => e.event === 'command').length, 4);
  const changed = { queue: ['a', 'b', 'b', 'c'], entryIds: ['aaaa', 'bbb2', 'bbb1', 'cccc'] };
  await report({ ...changed, editId: edit.editId, queueOk: true });
  assert.equal(phone.events.at(-1).patch.editId, edit.editId);
  assert.equal(phone.events.at(-1).patch.queueOk, true);
  await report({ pos: 42, editId: edit.editId, queueOk: true });
  assert.equal(phone.events.at(-1).patch.editId, undefined);
  await c.handle({ method: 'GET' }, {}, url.pathname, url, {}, 'me');
  const session = answers.at(-1).body.session;
  assert.deepEqual(session.entryIds, changed.entryIds);
  assert.equal(session.editId, undefined);
  assert.equal(session.queueOk, undefined);
  assert.equal(session.playing, false);
  await report({ editId: 'edit-2', queueOk: false });
  assert.equal(phone.events.at(-1).patch.queueOk, false);
  await report({ queue: ['a', 'z'] });
  assert.equal(phone.events.at(-1).patch.entryIds, null);
});

test('a queue command never fans out when the owner has no run and a copy opens', async t => {
  const { c, answers, done } = await home();
  const desk = line(c, 'desk-1234'), copy = line(c, 'desk-1234', 'copy');
  t.after(() => { desk.close(); copy.close(); return done(); });
  const url = new URL('http://h/api/session');
  await c.handle({ method: 'PUT', body: { id: 'desk-1234', claim: true, track: 'a', queue: ['a'], entryIds: ['aaaa'] } }, {}, url.pathname, url, {}, 'me');
  await post(c, { action: 'queue', op: 'add', id: 'b', to: 'desk-1234', editId: 'edit-1' });
  assert.equal(answers.at(-1).code, 409);
  assert.equal(desk.events.some(e => e.event === 'command'), false);
  assert.equal(copy.events.some(e => e.event === 'command'), false);
});

test('clock probes carry home time without changing the session, and rate follows the audible sample', async t => {
  const { c, answers, done } = await home();
  const desk = line(c, 'desk-1234');
  t.after(() => { desk.close(); return done(); });
  let now = 1800000000000;
  t.mock.method(Date, 'now', () => now);
  const session = new URL('http://h/api/session');
  const put = async fields => {
    await c.handle({ method: 'PUT', body: { id: 'phone-1', ...fields } }, {}, session.pathname, session, {}, 'me');
    const event = desk.events.at(-1);
    return event.patch ?? event.session;
  };
  const start = await put({ claim: true, playing: true, pos: 8.123, posAt: now - 80, rate: 1.25 });
  assert.equal(start.rate, 1.25);
  assert.equal(start.at, now - 80);
  const count = desk.events.length;
  now += 320;
  assert.equal(await c.handle({ method: 'GET' }, {}, '/api/clock', new URL('http://h/api/clock'), {}, 'me'), true);
  assert.deepEqual(answers.at(-1), { code: 200, body: { now } });
  assert.equal(desk.events.length, count);
  assert.equal((await put({ volume: .25 })).pos, 8.623);
  now += 400;
  const slower = await put({ rate: .5 });
  assert.equal(slower.pos, 9.123);
  assert.equal(slower.rate, .5);
  now += 400;
  assert.ok(Math.abs((await put({ playing: false })).pos - 9.323) < 1e-9);
  for (const rate of [undefined, '1.5', 0, -2, 500]) {
    assert.equal((await put({ pos: 10, rate })).rate, 1);
  }
});

test('a late receiver revises a transfer without moving the session until both outputs agree', async t => {
  const { c, answers, done } = await home();
  const desk = line(c, 'desk-1234', 'desk-run'), phone = line(c, 'phone-1', 'mobile');
  t.after(() => { desk.close(); phone.close(); return done(); });
  let now = 1800000000000;
  t.mock.method(Date, 'now', () => now);
  const url = new URL('http://h/api/session');
  async function put(body, code = 200) {
    await c.handle({ method: 'PUT', body }, { end() {} }, url.pathname, url, {}, 'me');
    assert.equal(answers.at(-1).code, code);
    return answers.at(-1).body;
  }
  const owner = { id: 'desk-1234', run: 'desk-run', handoffV: 1, claim: true, track: 'blue', pos: 20, dur: 230, playing: true, rate: .8 };
  await put(owner);
  await post(c, { to: 'phone-1', from: owner.id, action: 'transfer', value: 1 });
  const seed = phone.events.at(-1).handoff;
  assert.equal(seed.at, now + 600);
  assert.equal(seed.pos, 20.48);
  assert.equal(seed.run, owner.run);
  now += 900;
  const update = { to: owner.id, run: owner.run, from: 'phone-1', action: 'handoff', handoff: { ...seed, at: now + 500 } };
  await post(c, { ...update, run: 'another' });
  assert.equal(answers.at(-1).code, 409);
  await post(c, update);
  const h = desk.events.at(-1).handoff;
  assert.deepEqual(h, { ...seed, at: now + 500, pos: 21.12 });
  const claim = { ...owner, id: 'phone-1', run: 'mobile', pos: 20.72, posAt: now, handoff: h };
  const n = desk.events.length;
  for (const fields of [{ handoff: seed }, { track: 'other' }, { rate: 1 }, { pos: 20.68 },
    { handoff: { ...h, from: 'wrong' } }, { handoff: { ...h, run: 'wrong' } },
    { handoff: { ...h, pos: 21.135 }, pos: 20.75 }, // Both within 15 ms of the plan, 30 ms apart.
    { handoff: { ...h, pos: 21.2 }, pos: 20.8 }, { handoff: { ...h, at: now + 99 } }])
    await put({ ...claim, ...fields }, 409);
  await put({ ...claim, handoff: null }, 400);
  assert.equal(desk.events.length, n);
  now += 80;
  const reply = await put({ ...claim, handoff: { ...h, unknown: true } });
  assert.deepEqual(reply.handoff, h);
  assert.equal(reply.at, now - 80);
  for (const peer of [desk, phone]) {
    const event = peer.events.at(-1);
    assert.deepEqual(event.handoff, h);
    assert.equal(event.session.device.id, claim.id);
    assert.ok(!('handoff' in event.session));
  }
  await put(claim, 409);
  await c.handle({ method: 'GET' }, { end() {} }, url.pathname, url, {}, 'me');
  assert.equal(answers.at(-1).body.handoff, undefined);
  assert.equal(answers.at(-1).body.session.handoff, undefined);
  await put({ id: 'phone-1', run: 'mobile', pos: 21 });
  assert.equal(desk.events.at(-1).handoff, undefined);
  await post(c, { to: owner.id, action: 'transfer', value: 0 });
  assert.equal(desk.events.at(-1).handoff, undefined);
  await put({ ...owner, handoffV: undefined });
  await post(c, { to: 'phone-1', action: 'transfer', value: 1 });
  assert.equal(phone.events.at(-1).handoff, undefined);
});

test('a device may ask for a slower beat on its live line, within limits', async () => {
  const { beatOf } = await import('../connect.mjs');
  assert.equal(beatOf(null), 20);
  assert.equal(beatOf('abc'), 20);
  assert.equal(beatOf('5'), 20);
  assert.equal(beatOf('120'), 120);
  assert.equal(beatOf('9999'), 300);
});

test('a report says whether its device still has a live line here', async t => {
  const { c, answers, done } = await home();
  t.after(done);
  const url = new URL('http://h/api/session');
  const put = (body) => c.handle({ method: 'PUT', body }, { end() {} }, url.pathname, url, {}, 'me');
  const phone = line(c, 'phone-1234', 'run-aaaa');
  await put({ id: 'phone-1234', run: 'run-aaaa', kind: 'phone', track: 'a', pos: 1, playing: true });
  assert.equal(answers.at(-1).body.line, true);
  // Another run of the same device has no line of its own.
  await put({ id: 'phone-1234', run: 'run-bbbb', kind: 'phone', track: 'a', pos: 2, playing: true, claim: true });
  assert.equal(answers.at(-1).body.line, false);
  phone.close();
  // The home restarted (or the line went) while the phone still waits on it.
  await put({ id: 'phone-1234', run: 'run-bbbb', kind: 'phone', track: 'a', pos: 3, playing: true });
  assert.equal(answers.at(-1).body.line, false);
});

test('the slow beat holds only while no other device is open', async t => {
  t.mock.timers.enable({ apis: ['setInterval'] });
  const { c, done } = await home();
  t.after(done);
  const open = (id, beat) => {
    const req = Object.assign(new EventEmitter(), { method: 'GET' });
    const seen = { beats: 0, close: () => req.emit('close') };
    const res = { writeHead() {}, flushHeaders() {}, end() {}, write(s) { if (s.startsWith(':')) seen.beats++; } };
    c.handle(req, res, '/api/live', new URL(`http://h/api/live?id=${id}&name=X&kind=phone${beat ? `&beat=${beat}` : ''}`), {}, 'me');
    return seen;
  };
  const phone = open('phone-1234', 120);
  t.mock.timers.tick(119_000);
  assert.equal(phone.beats, 0);
  t.mock.timers.tick(1_000);
  assert.equal(phone.beats, 1);
  // A computer opens: both lines beat every 20 s, so a phone out of reach shows as gone as soon as before.
  const desk = open('desk-1234');
  t.mock.timers.tick(60_000);
  assert.equal(phone.beats, 4);
  assert.equal(desk.beats, 3);
  desk.close();
  t.mock.timers.tick(120_000);
  assert.equal(phone.beats, 5);
  phone.close();
});
