// Sync in the page (app/app.js syncHome, sendHome) against a home in memory that counts revisions as
// server/home.mjs does: a change made while a sync is on its way still goes, songs being sent home stop
// nothing else, and what other devices change meanwhile arrives here too.
import test from 'node:test';
import assert from 'node:assert/strict';
import { createHome, packTrack, unpackTrack, HEARD } from '../../app/home.js';
import { knownFields, mergeMeasurements } from '../../app/edge-sync.js';
import { settleMemory, mergeMemory } from '../../app/shuffle.js';
import { run } from './app-source.mjs';

/** A home: its library with a revision on every change, as /api/library, /api/changes and PUT /api/songs/<id> answer. */
function homeInMemory() {
  const h = { rev: 0, tracks: {}, playlists: {}, removed: [], likes: {}, asked: [], during: () => {}, upload: async () => {} };
  h.put = (kind, x) => { h[kind][x.id] = { ...x, rev: ++h.rev }; };
  h.drop = (id) => { delete h.tracks[id]; h.removed.push({ id, rev: ++h.rev }); };
  h.fetch = async (_base, route, { method = 'GET', body } = {}) => {
    const url = new URL(route, 'http://home');
    h.asked.push(`${method} ${route}`);
    if (url.pathname === '/api/changes') {
      body = structuredClone(body);
      await h.during(body);
      for (const pl of body.playlists) if (!(h.playlists[pl.id]?.updated >= pl.updated)) h.put('playlists', pl);
      for (const [id, l] of Object.entries(body.likes)) if (!(h.likes[id]?.at >= l.at)) h.likes[id] = l;
      for (const t of body.tracks) if (h.tracks[t.id]) h.put('tracks', { ...h.tracks[t.id], ...t });
      return { status: 200, json: { rev: h.rev, fields: HEARD } };
    }
    if (url.pathname === '/api/library') {
      const since = +url.searchParams.get('since');
      const plain = ({ rev, ...x }) => x;
      const newer = (kind) => Object.values(h[kind]).filter((x) => x.rev > since).map(plain);
      return { status: 200, json: { rev: h.rev, tracks: newer('tracks'), playlists: newer('playlists'), likes: h.likes, archived: {}, ids: since ? undefined : Object.keys(h.tracks), removed: h.removed.filter((r) => r.rev > since).map((r) => r.id) } };
    }
    if (method === 'DELETE') { h.drop(url.pathname.split('/').pop()); return { status: 200, json: {} }; }
    throw new Error(`the test home has no ${route}`);
  };
  return h;
}
/** A device: the page's sync over its own database and store. */
function device(h, { tracks = [], playlists = [], kept = { home: { base: 'http://home', name: 'Home', token: 't', rev: 0 } } } = {}) {
  const db = { tracks: new Map(), playlists: new Map() };
  const put = (name, x) => db[name].set(x.id, structuredClone(x));
  for (const t of tracks) put('tracks', t);
  for (const pl of playlists) put('playlists', pl);
  const store = { get: (k, d) => (k in kept ? kept[k] : d ?? null), set: (k, v) => { kept[k] = v; } };
  const uploads = [];
  const home = createHome({ store, NATIVE: { homeFetch: h.fetch, homeUpload: async (_b, _t, id, _f, meta) => {
    uploads.push(id);
    await h.upload(id);
    h.put('tracks', { id, ...meta, hasCover: false });
    return { status: 201 };
  } } });
  const S = { every: [], tracks: [], byId: new Map(), playlists: [], likes: kept.likes || [], archived: new Set() };
  const env = {
    S, home, store, packTrack, unpackTrack, knownFields, mergeMeasurements, settleMemory, mergeMemory, HOME_HEARD: HEARD, console: { ...console, warn: () => {} },
    HS: { busy: false, send: null }, likeLog: {}, likeSeen: {}, editLog: {}, archiveLog: {}, deadLists: {}, deadSongs: {}, uploads, painted: [],
    MEM: { played: {}, rounds: {}, hits: {} }, MEM_OUT: { played: {}, rounds: {}, hits: {} }, ICONS_OUT: {}, takeIcons() {}, DRAWN: { failed: new Set() }, PLORDER: { held: () => false },
    SET: { homeLost: 'lost', homeAway: 'away' }, SP: {}, location: { hash: '#/' }, DESK: null,
    SS: { outgoing: () => [], sent() {}, take() {} }, rec: { shared: { sync() {} } }, extras: { refresh() {} },
    putAll: async (name, items) => { for (const x of items) put(name, x); },
    remove: async (name, id) => { db[name].delete(id); },
    load: async () => {
      S.every = S.tracks = [...db.tracks.values()].map((x) => structuredClone(x));
      S.byId = new Map(S.every.map((t) => [t.id, t]));
      S.playlists = [...db.playlists.values()].map((x) => structuredClone(x));
    },
    render() {}, redrawSynced() {}, duration: async () => 100, fileOf: async () => null, loadSources: async () => {}, soonSync: () => { env.soon = true; },
    paintHome: () => { env.painted.push(env.HS.send && `${env.HS.send.done} of ${env.HS.send.total}`); },
  };
  for (const name of ['placesOk', 'isHere', 'wantsMeasure', 'refreshMixes', 'drawnPass', 'analyze', 'levelPass', 'paintLikes', 'popHeart', 'mirrorPass', 'mirrorDir', 'memSave', 'paintHit', 'likesChanged']) env[name] = () => false;
  Object.assign(env, run(['fieldsOf', 'forgetTrack', 'sendHome', 'newerAtHome', 'learnLengths', 'syncHome', 'savePlaylist'], env));
  return Object.assign(env, { db, kept });
}
const settled = async (d) => { for (let i = 0; i < 200 && (d.HS.busy || d.HS.send || d.HS.again); i++) await new Promise((r) => setTimeout(r, 1)); };
const own = (id) => ({ id, title: id, artist: 'Ann', path: `/music/${id}.flac`, duration: 100 });

test('a playlist changed again while its first change is on its way goes home with the next sync', async () => {
  const h = homeInMemory();
  const d = device(h, { playlists: [{ id: 'p', name: 'Mix', items: [{ title: 'One' }], created: 1, updated: 10 }] });
  await d.load();
  // The second song lands while the first is being sent.
  h.during = async () => { h.during = () => {}; const pl = d.S.playlists[0]; pl.items.push({ title: 'Two' }); await d.savePlaylist(pl); };
  await d.syncHome();
  assert.equal(h.playlists.p.items.length, 1);
  assert.equal(d.db.playlists.get('p').pushed, 10, 'only what went counts as sent');
  await d.syncHome();
  assert.deepEqual(h.playlists.p.items.map((i) => i.title), ['One', 'Two']);
  const { pushed, updated } = d.db.playlists.get('p');
  assert.equal(pushed, updated);
});

test('while songs are sent home, likes and playlists go both ways, and nothing of the other devices is skipped', async () => {
  const h = homeInMemory();
  h.put('playlists', { id: 'p', name: 'Mix', items: [], updated: 5 });
  h.put('tracks', { id: 'old', title: 'Old', artist: 'Bo' });
  const d = device(h, { tracks: [own('a'), own('b')] });
  await d.load();
  let go; const line = new Promise((r) => { go = r; });
  h.upload = () => line;
  await d.syncHome();
  assert.equal(d.HS.busy, false, 'sync is free while the first song is still going');
  assert.deepEqual(d.uploads, ['a']);
  assert.equal(d.painted.at(-1), '0 of 2');
  // Meanwhile the phone renames a playlist, adds a song and deletes one; a like is given here.
  h.put('playlists', { id: 'p', name: 'Renamed', items: [], updated: 6 });
  h.put('tracks', { id: 'phone', title: 'From the phone', artist: 'Cy' });
  h.drop('old');
  d.likeLog.a = { on: true, at: 9 };
  await d.syncHome();
  assert.equal(h.likes.a.on, true);
  assert.equal(d.S.playlists[0].name, 'Renamed');
  // And while the second one goes, once more: this came with the answer that only looked for covers.
  go();
  let second; h.upload = () => new Promise((r) => { second = r; });
  for (let i = 0; i < 50 && !second; i++) await new Promise((r) => setTimeout(r, 1));
  h.put('playlists', { id: 'p', name: 'Renamed again', items: [], updated: 7 });
  h.put('tracks', { id: 'phone2', title: 'Another', artist: 'Cy' });
  second();
  await settled(d);
  assert.deepEqual(d.S.every.map((t) => t.id).sort(), ['a', 'b', 'phone', 'phone2']);
  assert.equal(d.S.playlists[0].name, 'Renamed again');
  assert.ok(d.S.byId.get('a').home && d.S.byId.get('b').home, 'the songs as they are now know they are at home');
  assert.equal(d.kept.home.rev, h.rev);
  assert.deepEqual(d.uploads, ['a', 'b'], 'each song went once');
});

test('a change that came in during an upload stays, a song deleted meanwhile goes at home too', async () => {
  const h = homeInMemory();
  const d = device(h, { tracks: [own('a'), own('b')] });
  await d.load();
  h.upload = async (id) => {
    if (id === 'a') { const t = d.S.byId.get('a'); await d.putAll('tracks', [{ ...t, title: 'New title', loud: -9 }]); await d.load(); }
    if (id === 'b') { await d.remove('tracks', 'b'); await d.load(); }
  };
  await d.syncHome();
  await settled(d);
  const a = d.db.tracks.get('a');
  assert.equal(a.loud, -9);
  assert.equal(a.home, true);
  assert.ok(!d.db.tracks.has('b'), 'it does not come back');
  assert.ok(d.deadSongs.b, 'and is taken away at home');
});

test('leaving the home stops the sending', async () => {
  const h = homeInMemory();
  const d = device(h, { tracks: [own('a'), own('b')] });
  await d.load();
  let go; h.upload = () => new Promise((r) => { go = r; });
  await d.syncHome();
  // leaveHome: the run ends first, then the link goes.
  d.HS.send = null;
  d.home.leave();
  go();
  await new Promise((r) => setTimeout(r, 5));
  assert.deepEqual(d.uploads, ['a']);
  assert.ok(!d.S.byId.get('a').home);
});

test('songs that cannot be sent are tried again with the next sync, never at once', async () => {
  const h = homeInMemory();
  const d = device(h, { tracks: [own('a'), own('b')] });
  await d.load();
  h.upload = async (id) => { if (id === 'a') throw new Error('unreadable'); };
  await d.syncHome();
  await settled(d);
  await settled(d);
  assert.deepEqual(d.uploads, ['a', 'b', 'a']);
});

test('one whole pull per home gets again what sending songs skipped, and gives no like anew', async () => {
  const h = homeInMemory();
  h.put('tracks', { id: 'missed', title: 'Missed', artist: 'Bo', duration: 90 });
  h.put('playlists', { id: 'p', name: 'Missed list', items: [], updated: 5 });
  h.put('tracks', { id: 'mine', title: 'Mine', artist: 'Ann', duration: 100 });
  h.put('tracks', { id: 'gone', title: 'Gone', artist: 'Bo' });
  h.drop('gone');
  h.likes.mine = { on: false, at: 50 }; // taken away on the phone
  // This computer believes it has everything up to the newest revision.
  const d = device(h, {
    tracks: [{ ...own('mine'), home: true, homeKeys: ['duration'] }, { ...own('gone'), home: true, homeKeys: ['duration'] }],
    kept: { home: { base: 'http://home', name: 'Home', token: 't', rev: h.rev }, likes: ['mine'] },
  });
  await d.load();
  await d.syncHome();
  await settled(d);
  assert.deepEqual(d.S.every.map((t) => t.id).sort(), ['mine', 'missed'], 'a song deleted meanwhile goes, and is not sent again');
  assert.equal(d.S.playlists[0].name, 'Missed list');
  assert.deepEqual(d.S.likes, []);
  assert.equal(h.likes.mine.on, false);
  h.asked.length = 0;
  await d.syncHome();
  assert.deepEqual(h.asked, [`GET /api/library?since=${h.rev}`], 'the next pull asks for what is new only');
});

test('while songs are sent, their own echo is looked at every 10 s, not for each song', () => {
  const calls = [];
  const env = { home: { conf: { rev: 3 } }, HS: { send: null }, syncHome: () => calls.push('sync'), setTimeout: (fn, ms) => { calls.push(ms); env.later = fn; return 1; } };
  const { newerAtHome } = run(['newerAtHome'], env);
  newerAtHome(3); newerAtHome(undefined);
  assert.deepEqual(calls, []);
  newerAtHome(4);
  assert.deepEqual(calls, ['sync']);
  env.HS.send = { done: 1, total: 9 };
  newerAtHome(5); newerAtHome(6);
  assert.deepEqual(calls, ['sync', 10000]);
  env.later();
  assert.equal(calls.at(-1), 'sync');
});
