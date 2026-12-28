import test from 'node:test';
import assert from 'node:assert/strict';
import { recommend, vote } from '../../app/recommend.js';
import { forYou } from '../../app/for-you.js';
import { packVec } from '../../app/home.js';
import { rankAtHome } from '../recommend.mjs';
import { radio } from '../../app/sound.js';

test('skip resistance, bounded repeats and multiple artists', () => {
  assert.equal(vote(0, 1, false), 0);
  assert.equal(vote(500, 0, false), 2);
  assert.ok(vote(4, 0, false) > vote(1, 0, false));
  const rows = [
    { id: 'liked', v: [1,0], weight: vote(0,0,true) },
    { id: 'skipped', v: [0,1], weight: vote(0,4,false) },
    ...['a','b','c'].map(id => ({ id, artist: 'same', v: [1,0], fresh: true })),
    { id: 'near', v: [.8,.6], fresh: true },
    { id: 'other', v: [0,1], fresh: true },
  ];
  const result = recommend(rows);
  // Two by one artist first; the third only fills the row.
  assert.deepEqual(result.picks, ['a','b','near','c']);
  assert.ok(Math.abs(new Map(result.scores).get('a') - Math.SQRT1_2) < 1e-6);
  assert.deepEqual(recommend(rows.slice(1)).scores, []);
  assert.deepEqual(recommend([]).picks, []);
});

test('the real home worker uses existing vectors and excludes archived or damaged songs', async () => {
  const packed = (n, x) => packVec(Float32Array.from({ length:n }, (_, i) => i ? 0 : x));
  const song = x => ({ clap:packed(512,x), eg:packed(768,x) });
  const lib = { tracks: { seed:song(1), match:song(.9), far:song(-1), broken:{clap:'?',eg:'?'}, hidden:song(1) },
    archived: { hidden:{on:true} } };
  const result = await rankAtHome(lib, Object.keys(lib.tracks).map(id => [id, id === 'seed' ? 2 : 0, id !== 'seed']));
  assert.deepEqual(result.picks, ['match']);
  assert.equal(result.scores.length, 3);
});

test('affinity breaks a seed tie, while original radio works unchanged without it', () => {
  const seed = {id:'seed', title:'Seed', v:[1,0]};
  const pool = ['a','b'].map(id => ({id, title:id, v:[0,1]}));
  const pick = affinity => radio(seed, pool, 1, new Set(), { affinity, random: () => .5 })[0].id;
  assert.equal(pick(), 'a');
  assert.equal(pick(new Map([['b', .8]])), 'b');
});

test('off by default, device mode stays local, home sends only votes and late answers are ignored', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const calls = [];
  let release;
  const rec = forYou({
    store: {get: () => ({}), set() {}},
    tracks: () => [{id:'song', artist:'name', path:'private'}],
    taste: () => ({liked:true, plays:0, skips:0, last:42}),
    mixJob: async () => { calls.push('device'); return {scores:[['song',1]],picks:[]}; },
    home: {connected:true, call(path, opts) {
      calls.push([path, opts.body]);
      return new Promise(resolve => { release = resolve; });
    }}, changed() {},
  });
  const tick = async () => { t.mock.timers.tick(1000); await Promise.resolve(); };
  rec.refresh(); await tick();
  assert.deepEqual(calls, []);
  rec.configure('enabled', true); await tick();
  assert.deepEqual(calls, ['device']);
  rec.configure('remote', true); await tick();
  assert.deepEqual(calls[1], ['/api/recommend', {signals:[['song',2,false]], artists:[]}]);
  rec.configure('enabled', false);
  release({ scores:[['song',1]], picks:['song'] });
  await tick();
  assert.equal(rec.scores.size, 0);
  assert.equal(rec.remote, false);
  assert.deepEqual(rec.picks, []);
});

test('temporary source embeddings keep the match and discard the mismatch without changing the library', async () => {
  const packed = (n, x) => packVec(Float32Array.from({ length:n }, (_, i) => i ? 0 : x));
  const pair = x => [packed(512, x), packed(768, x)];
  const tracks = Object.fromEntries([1,-1].map((x,i) => [String(i), {clap:pair(x)[0], eg:pair(x)[1]}]));
  const before = JSON.stringify(tracks);
  const result = await rankAtHome({tracks}, [['0',2,false],['1',0,true]], [pair(-.9), pair(.9)]);
  assert.deepEqual(result.picks, ['preview:1']);
  assert.equal(JSON.stringify(tracks), before);
});

test('artist lookup is a separate choice and hides already kept tracks', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const calls = [];
  const rec = forYou({
    store: {get: () => ({}), set() {}}, tracks: () => [{ id:'id',artist:'Original' }],
    taste: () => ({ liked:true, plays:1, skips:0 }),
    mixJob: async () => ({scores:[['id', .8]], picks:[]}),
    home: {connected:true, async call(path) {
      calls.push(path);
      if (path.includes('/artist?')) return {artist:{similar:[{name:'Neighbour'}]}};
      return { songs:[{id:'one',title:'One',artist:'Neighbour'}, {id:'two',title:'Two',artist:'Neighbour',have:'kept'}] };
    }}, changed() {}, kept: t => t.have,
  });
  const tick = async () => { t.mock.timers.tick(1000); for (let i = 0; i < 20; i++) await new Promise(resolve => setImmediate(resolve)); };
  rec.configure('enabled', true);
  await tick();
  assert.deepEqual(calls, []);
  rec.configure('explore', true);
  await tick();
  assert.deepEqual(calls,['/api/web/artist?name=Original','/api/web/search?q=Neighbour&background=1']);
  assert.deepEqual(rec.suggestions.map(t => t.id), ['one']);
  rec.refresh(); await tick();
  assert.equal(calls.length, 2);
  rec.configure('enabled', false);
  assert.deepEqual(rec.suggestions, []);
});

test('home discovery sends only votes, even with old mix names, and waits for a first vote', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const calls = [], saved = {};
  let liked = false;
  const songs = [{ id:'a', artist:'A' }, { id:'b', artist:'B' }, { id:'c', artist:'C' }];
  const rec = forYou({
    store: { get: k => saved[k] ?? {}, set(k, v) { saved[k] = v; } }, tracks: () => songs,
    taste: x => ({ liked: liked && x.id === 'a', plays:0, skips:0 }),
    mixJob: async () => ({ scores:[], picks:[] }),
    vibes: () => [{ name:'phonk', tracks:[songs[0]] }, { name:'My private list', tracks:[songs[0]] }, { name:'house', tracks:[songs[1]] }],
    home: { connected:true, async call(path, opts) {
      calls.push([path, opts?.body]);
      if (path === '/api/discover') return { releases:[{ id:'new', title:'New', artist:'A' }], suggestions:[{ id:'old', title:'Old', artist:'Z', have:'k' }] };
      return { scores:[], picks:[] };
    } }, changed() {},
  });
  const tick = async () => { t.mock.timers.tick(1000); for (let i = 0; i < 20; i++) await new Promise(resolve => setImmediate(resolve)); };
  rec.configure('enabled', true);
  rec.configure('remote', true);
  rec.configure('explore', true);
  await tick();
  assert.equal(calls.filter(([p]) => p === '/api/discover').length, 0);
  liked = true;
  rec.refresh(); await tick();
  const sent = calls.find(([p]) => p === '/api/discover')[1];
  assert.deepEqual(sent, { signals:[['a',2,false],['b',0,true],['c',0,true]] });
  assert.deepEqual(rec.releases.map(x => x.id), ['new']);
  assert.deepEqual(rec.suggestions, []);
  assert.equal(saved['recommendations-found'].releases[0].id, 'new');
});

test('opposite favourites keep their own neighbours instead of cancelling out', () => {
  const rows = [
    {id:'a', v:[1,0], weight:2}, {id:'b', v:[-1,0], weight:2},
    {id:'left', v:[-.98,.2], fresh:true}, {id:'right', v:[.98,.2], fresh:true},
    {id:'unrelated', v:[0,1], fresh:true},
  ];
  assert.deepEqual(recommend(rows).picks, ['left','right']);
  assert.deepEqual(recommend([...rows, {id:'skip', v:[0,1], weight:-3}]).picks, ['left','right']);
});

test('a less frequent favourite survives a large group of similar likes', () => {
  const rows = Array.from({length:25}, (_,i) => ({id:'loud'+i, v:[1,0], weight:2}));
  rows.push({id:'gentle', v:[0,1], weight:2}, {id:'near', v:[-.1,.995], fresh:true});
  assert.deepEqual(recommend(rows).picks, ['near']);
});

test('saved sound hints add weak votes without undoing skips or sharing source data', async t => {
  t.mock.timers.enable({apis:['setTimeout']});
  let signals;
  const rec = forYou({
    store: {get: () => ({}), set() {}}, changed() {},
    tracks: () => [{id:'a', artist:'one'}, {id:'b',artist:'two'}],
    context: () => new Set(['a','b']),
    taste: t => ({liked:false, plays:0, skips:t.id === 'a' ? 0 : 1, last:42}),
    home: {connected:true, call:async (_, opts) => { signals=opts.body.signals; return {scores:[],picks:[]}; }},
  });
  rec.configure('enabled',true);
  rec.configure('remote',true);
  t.mock.timers.tick(1000);
  assert.deepEqual(signals,[['a',.6,false],['b',0,false]]);
});

test('an artist leans more with more of their songs and with looks at their page; each name on a song counts', async () => {
  const { recommend, artistLean, artistNames } = await import('../../app/recommend.js');
  assert.deepEqual(artistNames('KHAOS, vultury'), ['khaos', 'vultury']);
  assert.deepEqual(artistNames('A feat. B & C'), ['a', 'b', 'c']);
  assert.ok(artistLean(2) < artistLean(6) && artistLean(6) < artistLean(12) && artistLean(100) <= .12);
  const v = (x, y) => { const n = Math.hypot(x, y); return [x / n, y / n]; };
  const rows = [
    { id: 'l1', v: v(1, 0), artist: 'Seed', weight: 3 },
    { id: 'l2', v: v(1, .1), artist: 'Seed', weight: 3 },
    { id: 'k1', v: v(.6, .8), artist: 'KHAOS, vultury', weight: 1 },
    { id: 'c1', v: v(.5, .5), artist: 'KHAOS', weight: 0, fresh: true },
    { id: 'c2', v: v(.5, .5), artist: 'Other', weight: 0, fresh: true },
  ];
  const plain = new Map(recommend(rows).scores);
  assert.ok(plain.get('c1') > plain.get('c2'), 'a collaboration counts for each name');
  const looked = new Map(recommend(rows, { interest: new Map([['other', 3]]) }).scores);
  assert.ok(looked.get('c2') > plain.get('c2'), 'opening an artist leans towards them');
});
