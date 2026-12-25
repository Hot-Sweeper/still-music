// The desktop and web side of one listening profile per home (docs/profile-sync.md).
import test from 'node:test';
import assert from 'node:assert/strict';
import { openProfile } from '../profile.mjs';
import { vote } from '../../app/recommend.js';
import { forYou } from '../../app/for-you.js';
import { clamp, combine, contribution, nextSeq, parseReply, rowsOf, sharedProfile, summary, weightOf } from '../../app/shared-profile.js';

const memory = (init = {}) => {
  const data = structuredClone(init);
  return { data, get: (k, d) => data[k] ?? d, set: (k, v) => { data[k] = structuredClone(v); } };
};
const flush = () => new Promise(resolve => setImmediate(resolve));

// A home with server/profile.mjs behind it, reached like home.call does.
async function homeWith(ids, { old = false } = {}) {
  const lib = { tracks: Object.fromEntries(ids.map(id => [id, { id }])) };
  const exchange = await openProfile('/nowhere', lib, async () => {});
  const sent = [];
  const home = {
    connected: true, conf: { base: 'http://ares:4747', token: 'key' }, down: false, hold: null,
    async call(route, { body }) {
      assert.equal(route, '/api/profile');
      sent.push(structuredClone(body));
      if (this.hold) await this.hold;
      if (this.down) throw new Error('fetch failed');
      if (old) throw Object.assign(new Error('Not found'), { status: 404 });
      const reply = await exchange(structuredClone(body));
      return { ...reply, listening: 'ready' };
    },
  };
  return { home, sent, exchange };
}

test('sequences only go up and stay safe integers', () => {
  assert.equal(nextSeq(0, 1000), 1000);
  assert.equal(nextSeq(5000, 1000), 5001);
  assert.equal(nextSeq(-3, 7.6), 7);
  assert.equal(nextSeq('x', 10), 10);
  assert.equal(nextSeq(Number.MAX_SAFE_INTEGER, 1), null);
});

test('a row holds plays, skips, saves and what learning added beyond the plain vote', () => {
  const plain = contribution({ plays: 3, liked: true });
  assert.deepEqual(plain, { plays: 3, skips: 0, saves: 0, extra: 0, noticed: true });
  const learned = contribution({ plays: 1, skips: 2, saves: 1, learned: vote(1, 0, false) + .5 });
  assert.ok(Math.abs(learned.extra - .5) < 1e-12);
  assert.equal(contribution({ skips: 1, deferred: true }).noticed, false);
  assert.equal(contribution({ skips: 1 }).noticed, true);
  const rows = rowsOf([
    { id: 'quiet', local: contribution({}) },
    { id: 'liked only', local: contribution({ liked: true }) },
    { id: 'played', local: learned },
  ]);
  // Likes travel with the library, so a like alone is not a row.
  assert.deepEqual(rows.map(r => r[0]), ['played']);
  assert.deepEqual(rows[0].slice(0, 4), ['played', 1, 2, 1]);
  assert.equal(rows[0][5], true);
});

test('other devices add their plays and learning, flags combine and the vote stays within ±4', () => {
  const here = contribution({ plays: 2, liked: true, learned: vote(2, 0, true) + 1 });
  const total = combine(here, { plays: 30, skips: 1, saves: 2, extra: 3, noticed: false });
  assert.deepEqual({ ...total, extra: Math.round(total.extra * 1e9) / 1e9 }, { plays: 32, skips: 1, saves: 2, extra: 4, noticed: true });
  assert.equal(weightOf(total, true), 4);
  assert.equal(weightOf({ plays: 0, skips: 0, saves: 0, extra: -9, noticed: true }, false), -4);
  assert.equal(clamp(.3), .3);
  assert.equal(combine(here, undefined), here);
});

test('the answer keeps only well formed rows and the other devices', () => {
  const r = parseReply({ others: [['a', 1, 0, 0, .2, true], ['b', -1, 0, 0, 0, false], ['c', 1, 0, 0], 'x'],
    devices: [{ name: 'Phone', here: false }, { name: 'Space Station', here: true }, { name: ' ' }], listening: 'ready' });
  assert.deepEqual([...r.others.keys()], ['a']);
  assert.deepEqual(r.names, ['Phone']);
  assert.equal(r.listening, 'ready');
  assert.deepEqual(parseReply(null), { others: new Map(), names: [], devices: [], artists: new Map(), profile: '', listening: '' });
});

test('the answer carries the profile code, every device with its state and the others\' artist looks', () => {
  const r = parseReply({ profile: 'K7QX-2MPD', devices: [{ name: 'Phone', here: false, at: 5, learns: true }, { name: 'Laptop', here: false, learns: false }, { name: 'Space Station', here: true }],
    artists: [['khaos', 1.5, 0], ['moby', 0, 9], ['bad', 'x', 0], ['', 1, 0]] });
  assert.equal(r.profile, 'K7QX-2MPD');
  assert.deepEqual(r.names, ['Phone']);
  assert.deepEqual(r.devices.map(d => [d.name, d.here, d.learns]), [['Phone', false, true], ['Laptop', false, false], ['Space Station', true, true]]);
  assert.deepEqual([...r.artists], [['khaos', { interest: 1.5, less: 0 }], ['moby', { interest: 0, less: 9 }]]);
  assert.equal(parseReply({ profile: 'nope' }).profile, '');
});

test('your profile ranks artists and two sound words per song by positive combined weight', () => {
  const votes = [
    { id: 'a1', weight: 2, local: contribution({ plays: 4 }), total: { plays: 6, skips: 0, saves: 1, extra: 0, noticed: true } },
    { id: 'a2', weight: 1.5, total: { plays: 1, skips: 0, saves: 0, extra: 0, noticed: true } },
    { id: 'b1', weight: 3, total: { plays: 2, skips: 0, saves: 0, extra: 0, noticed: true } },
    { id: 'c1', weight: -2, total: { plays: 0, skips: 3, saves: 0, extra: 0, noticed: true } },
    { id: 'd1', weight: .1, total: { plays: 0, skips: 0, saves: 0, extra: 0, noticed: false } },
    { id: 'e1', weight: .1, total: { plays: 0, skips: 0, saves: 0, extra: 0, noticed: false } },
  ];
  const artist = { a1: 'Ana', a2: 'Ana', b1: 'Bo', c1: 'Cy', d1: 'Di', e1: 'Ed' };
  const vibes = { a1: ['warm', 'calm'], a2: ['warm'], b1: ['bright', 'calm'], c1: ['dark'] };
  const p = summary(votes, { artist: id => artist[id], vibes: id => vibes[id] });
  assert.deepEqual(p.artists, ['Ana', 'Bo', 'Di', 'Ed']);
  assert.deepEqual(p.sounds, ['calm', 'warm', 'bright']);
  assert.deepEqual([p.plays, p.skips, p.saves, p.here], [9, 3, 1, true]);
  assert.equal(summary([{ id: 'x', weight: 1, total: { plays: 1, skips: 0, saves: 0, extra: 0, noticed: true } }]).here, false);
});

test('exchanges are serialized, numbered and merged; an older or offline home keeps the last answer', async () => {
  const { home, sent, exchange } = await homeWith(['a', 'b']);
  await exchange({ device: 'phone', name: 'Phone', seq: 1, learn: true, rows: [['a', 3, 1, 0, .2, true]] });
  const store = memory();
  let rows = [['a', 1, 0, 0, 0, true]], seen = 0;
  const shared = sharedProfile({ store, home, enabled: () => true, rows: () => rows,
    device: () => ({ id: 'dpc', name: 'Space Station' }), clock: () => 5000, changed: () => seen++ });
  let open;
  home.hold = new Promise(resolve => { open = resolve; });
  const first = shared.sync();
  shared.sync();
  await flush();
  assert.equal(sent.length, 1);
  home.hold = null;
  open();
  await first;
  await flush();
  assert.equal(sent.length, 2);
  assert.deepEqual(sent.map(b => b.seq), [5000, 5001]);
  assert.equal(store.data['shared-profile-seq'], 5001);
  assert.deepEqual(sent[0], { device: 'dpc', name: 'Space Station', seq: 5000, learn: true, words: false, rows, artists: [] });
  assert.deepEqual([...shared.others.entries()], [['a', { plays: 3, skips: 1, saves: 0, extra: .2, noticed: true }]]);
  assert.deepEqual(shared.names, ['Phone']);
  assert.equal(shared.synced, 5000);
  assert.ok(seen >= 2);
  // Nothing new: a change notice sends nothing.
  shared.soon();
  await new Promise(resolve => setTimeout(resolve, 2600));
  assert.equal(sent.length, 2);
  // Away: the last answer and its time stay.
  home.down = true;
  rows = [['b', 1, 0, 0, 0, true]];
  await shared.sync();
  assert.equal(shared.waiting, true);
  assert.equal(shared.synced, 5000);
  assert.equal(shared.others.get('a').plays, 3);
  // Restarting keeps it, for this home only.
  assert.equal(sharedProfile({ store, home, enabled: () => true, rows: () => [], device: () => ({}) }).others.get('a').plays, 3);
  const elsewhere = { ...home, conf: { base: 'http://other:4747', token: 'k' } };
  assert.equal(sharedProfile({ store, home: elsewhere, enabled: () => true, rows: () => [], device: () => ({}) }).others.size, 0);
});

test('a home from before profiles (404) breaks nothing', async () => {
  const { home, sent } = await homeWith(['a'], { old: true });
  const shared = sharedProfile({ store: memory(), home, enabled: () => true, rows: () => [['a', 1, 0, 0, 0, true]], device: () => ({ id: 'd', name: 'PC' }) });
  await shared.sync();
  assert.equal(sent.length, 1);
  assert.equal(shared.waiting, true);
  assert.equal(shared.synced, 0);
  assert.equal(shared.others.size, 0);
});

test('turning off withdraws with a higher sequence until home has it, and late answers are dropped', async () => {
  const { home, sent, exchange } = await homeWith(['a']);
  const store = memory();
  let on = true, now = 100;
  const shared = sharedProfile({ store, home, enabled: () => on, rows: () => [['a', 4, 0, 0, 0, true]],
    device: () => ({ id: 'dpc', name: 'PC' }), clock: () => now });
  let open;
  home.hold = new Promise(resolve => { open = resolve; });
  const late = shared.sync();
  await flush();
  on = false;
  shared.clear(true);
  home.down = true;
  open();
  await late;
  await flush();
  // The answer to the request sent while on does not count.
  assert.equal(shared.synced, 0);
  assert.equal(store.data['shared-profile'], null);
  assert.equal(store.data['shared-profile-withdraw'], 'http://ares:4747');
  home.hold = null;
  await shared.sync();
  assert.equal(store.data['shared-profile-withdraw'], 'http://ares:4747');
  home.down = false;
  await shared.sync();
  assert.equal(store.data['shared-profile-withdraw'], null);
  const tries = sent.slice(1);
  assert.ok(tries.every(b => b.learn === false && b.rows.length === 0));
  assert.ok(tries.every((b, i) => b.seq > sent[i].seq));
  // Home holds nothing of this computer any more.
  const phone = await exchange({ device: 'phone', name: 'Phone', seq: 9, learn: true, rows: [] });
  assert.deepEqual(phone.others, []);
  // Nothing left to withdraw: no more requests while off.
  await shared.sync();
  assert.equal(sent.length, tries.length + 1);
});

test('for you ranks with the other devices merged and keeps sessions local', async t => {
  const { home, sent, exchange } = await homeWith(['mine', 'theirs', 'new']);
  await exchange({ device: 'phone', name: 'Phone', seq: 1, learn: true, rows: [['theirs', 12, 0, 2, .4, true]] });
  const store = memory({ recommendations: { enabled: true } });
  const ranked = [];
  const rec = forYou({
    store, home,
    tracks: () => [{ id: 'mine', artist: 'Ana' }, { id: 'theirs', artist: 'Bo' }, { id: 'new', artist: 'Cy' }, { id: 'p', preview: true }],
    taste: t => ({ plays: t.id === 'mine' ? 2 : 0, skips: 0, liked: false, last: 0 }),
    mixJob: async ({ rows }) => { ranked.push(rows); return { scores: [], picks: [] }; },
    device: () => ({ id: 'dpc', name: 'Space Station' }), changed() {},
  });
  await rec.shared.sync();
  assert.deepEqual(sent[0].rows, [['mine', 2, 0, 0, 0, true]]);
  assert.ok(!JSON.stringify(sent).includes('"p"'));
  rec.refresh();
  await new Promise(resolve => setTimeout(resolve, 900));
  const rows = Object.fromEntries(ranked.at(-1).map(r => [r.id, r]));
  assert.equal(rows.theirs.weight, clamp(vote(12, 0, false) + .4));
  assert.equal(rows.theirs.fresh, false);
  assert.equal(rows.mine.weight, vote(2, 0, false));
  assert.equal(rows.new.fresh, true);
  assert.equal(rows.p, undefined);
  const p = rec.overview();
  assert.deepEqual(p.artists, ['Bo', 'Ana']);
  assert.deepEqual([p.plays, p.saves, p.here], [14, 2, true]);
  t.after(() => rec.configure('enabled', false));
});
