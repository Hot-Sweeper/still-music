import test from 'node:test';
import assert from 'node:assert/strict';
import { elapsed, listeningProfile } from '../../app/listening-profile.js';
import { forYou } from '../../app/for-you.js';

const day = 86400000;
function setup() {
  let now = 21000 * day;
  const data = {};
  const store = { get:(k,d) => data[k] ?? d, set:(k,v) => data[k] = structuredClone(v) };
  const profile = listeningProfile(store, () => true, () => now);
  const play = (id, opts={}) => profile.record('listen',id,{ duration:180, heard:170, chosen:true, ...opts });
  return { profile, data, store, play, advance:days => now += days*day,
    model:() => profile.model(id => id[0]), weight:id => profile.model(()=>null).weight(id,0) };
}

test('seeks, playback failures and saving while skimming do not count as rejected songs', () => {
  const {play,data,profile,weight} = setup();
  assert.equal(elapsed(5,150,false),0);
  assert.equal(elapsed(2,3,true),0);
  assert.equal(elapsed(5,5.25,false),.25);
  play('a',{heard:8,failed:true});
  play('a',{heard:8,sought:true});
  assert.deepEqual(data,{});
  profile.record('save','a',{quick:true});
  play('a',{heard:8});
  assert.equal(data['listening-profile-v1'].length,1);
  assert.ok(weight('a')>0);
  play('b',{heard:8});
  assert.equal(weight('b'),0);
  play('b',{heard:8});
  assert.ok(weight('b')<0);
});

test('intentional returns, playlist use across days, and bounded queue nudges', () => {
  const {play,profile,advance,weight} = setup();
  for (let i=0;i<4;i++) { play('a',{list:'daily'}); advance(1); }
  profile.record('save','b',{list:'daily',quick:true});
  profile.record('save','c',{list:'other',quick:true});
  profile.record('save','d',{list:'other'});
  assert.ok(weight('b')>weight('c') && weight('c')>weight('d'));
  play('x'); play('y',{chosen:false});
  assert.ok(weight('x')>weight('y'));
  const before = weight('x');
  play('x');
  assert.ok(weight('x')>before);
  profile.record('queue','f');
  profile.record('queue','f');
  assert.equal(weight('f'),.25);
  profile.rename('f','g');
  assert.equal(weight('g'),.25);
  advance(91);
  assert.equal(weight('g'),0);
});

test('later deliberate plays calibrate queue hints, no response is neutral', () => {
  const {play,profile,advance,weight} = setup();
  for(let i=0;i<10;i++) profile.record('queue','q'+i);
  advance(1);
  profile.record('queue','before');
  assert.equal(weight('before'),.25);
  for(let i=0;i<10;i++) play('q'+i);
  assert.ok(weight('before')>.25);
});

test('learn transitions between sound groups and cool the individual recording', () => {
  const {play,advance,model} = setup();
  for(let i=0;i<4;i++) { play('a1'); play('b1'); advance(.1); }
  play('a1'); play('a1');
  const scores = new Map([['b2',.3],['a1',.3],['c2',.3],['a2',.3]]);
  const rows = [...scores.keys()].map(id => ({id,artist:id}));
  model().adjust(rows,scores,['c2','b2']);
  assert.ok(scores.get('b2')>scores.get('c2'));
  assert.ok(scores.get('a1')<scores.get('a2'));
  advance(12);
  model().adjust(rows,scores.set('a1',.3),[]);
  assert.ok(scores.get('a1')>=.3);
});

test('less can be undone and expires consistently', () => {
  const {profile,advance,model} = setup();
  const undo = profile.record('less','a',{artist:'A'});
  assert.equal(profile.blocked('a'),true);
  assert.ok(model().weight('a',2)<0);
  assert.ok(profile.downranked('A'));
  undo();
  assert.equal(profile.blocked('a'),false);
  profile.record('less','a');
  advance(31);
  assert.equal(profile.blocked('a'),false);
  assert.equal(model().weight('a',2),2);
  const scores = new Map([['a',.6]]);
  model().adjust([{id:'a'}],scores,['a']);
  assert.equal(scores.get('a'),.6);
});

test('old favourites rotate fairly even for a pool of three', () => {
  const {model,profile,advance} = setup();
  profile.record('queue','seed');
  const rows = ['a','b','c'].map(id=>({id,artist:id,last:20900*day,weight:1}));
  const seen = new Set();
  for(let i=0;i<3;i++) {
    const picks = model().adjust(rows,new Map(rows.map(t=>[t.id,.6])),[]);
    seen.add(picks[0]);
    advance(3);
  }
  assert.deepEqual(seen,new Set(['a','b','c']));
});

test('disable clears profile and old undo cannot restore it, home sees only derived signals', async t => {
  t.mock.timers.enable({apis:['setTimeout']});
  const {store,data} = setup();
  const calls = [];
  const rec = forYou({store, tracks:()=>[{id:'x'}],taste:()=>({plays:0,skips:0,liked:false}),
    home:{call:async (url,{body})=>{calls.push(body);return {picks:[],scores:[]};}}, changed(){}});
  rec.profile.record('queue','x');
  assert.deepEqual(data,{});
  rec.configure('enabled',true);
  rec.configure('remote',true);
  const undo = rec.profile.record('save','x',{list:'private'});
  t.mock.timers.tick(1000);
  await Promise.resolve();
  assert.equal(calls[0].signals[0].length,3);
  assert.equal(calls[0].signals[0][2],false);
  assert.ok(calls[0].signals[0][1] > 0);
  assert.ok(!JSON.stringify(calls).includes('private'));
  rec.configure('enabled',false);
  undo();
  assert.equal(data['listening-profile-v1'],null);
});

test('two skips rest an unkept preview until it is chosen, saved or a week passes', () => {
  const {play,profile,advance} = setup();
  for (const id of ['one','two','three']) {
    play(id,{heard:5});
    assert.equal(profile.restPreview(id),false);
    play(id,{heard:5});
    assert.equal(profile.restPreview(id),true);
  }
  play('one');
  profile.record('save','two');
  assert.equal(profile.restPreview('one'),false);
  assert.equal(profile.restPreview('two'),false);
  advance(8);
  assert.equal(profile.restPreview('three'),false);
});

test('after a session break, recent preference can shift without a false transition', () => {
  const {play,advance,model} = setup();
  const rows = ['a2','b2'].map(id => ({id,artist:id,fresh:true}));
  const order = () => model().adjust(rows, new Map(rows.map(t=>[t.id,.5])), ['a2','b2']);
  play('a1');
  assert.equal(order()[0],'a2');
  advance(7);
  play('b1');
  assert.equal(order()[0],'b2');
  advance(7);
  play('a1');
  assert.equal(order()[0],'a2');
});

test('one exploratory pick rotates without promoting an artist past the cap', () => {
  const {profile,advance,model} = setup();
  profile.record('queue','known');
  const rows = Array.from({length:18},(_,i)=>({id:String(i),artist:i<3?'same':String(i),fresh:true}));
  const selected = rows.slice(0,13).filter(t=>t.id!=='2').map(t=>t.id);
  const seen = new Set();
  for (let i=0;i<9;i++) {
    advance(1);
    const scores = new Map(rows.map((t,j)=>[t.id,.8-j*.01]));
    const out = model().adjust(rows,scores,selected);
    // The whole row is filled; its first dozen keeps to two songs by one artist.
    assert.equal(out.length,18);
    assert.equal(new Set(out).size,18);
    assert.ok(!out.slice(0,12).includes('2'));
    const extra = out.slice(0,12).filter(id=>!selected.includes(id));
    assert.ok(extra.length<=1);
    if (extra.length) seen.add(extra[0]);
  }
  assert.equal(seen.size,5);
});

test('two matching neighbours spare a skip, and a change of sound ends the rest', () => {
  const { play, model, advance } = setup();
  play('a1');
  play('b1',{heard:4});
  play('a2');
  play('b1',{heard:6});
  const picks = () => model().adjust([{id:'b1',fresh:true}],new Map([['b1',.8]]),['b1']);
  assert.equal(model().weight('b1',2),2);
  assert.equal(model().deferred('b1'),true);
  assert.deepEqual(picks(),[]);
  play('b2');
  assert.deepEqual(picks(),['b1']);
  advance(1);
  play('b1',{heard:5});
  play('b1',{heard:5});
  assert.ok(model().weight('b1',0)<0);
});

test('replays, missing tags and session breaks do not manufacture a sound context', () => {
  const { play, model, advance, profile } = setup();
  play('a1'); play('a1'); play('b1',{heard:3});
  assert.equal(model().deferred('b1'),false);
  advance(1); play('a2'); play('b2',{heard:4});
  assert.equal(model().deferred('b2'),false);
  play('a3');
  assert.equal(profile.model(()=>null).deferred('b2'),false);
  advance(30/1440);
  assert.deepEqual(model().adjust([{id:'b2'}],new Map([['b2',.6]]),['b2']),['b2']);
});

test('home receives a neutral vote despite raw out-of-context skips', async t => {
  t.mock.timers.enable({apis:['setTimeout']});
  const { store } = setup(), calls = [];
  const rec = forYou({store, tracks:()=>[{id:'b'}],taste:()=>({plays:0,skips:2,liked:false}),
    vibes:()=>[{id:'first',name:'dreamy',tracks:[{id:'a1'},{id:'a2'}]},{id:'second',name:'dreamy',tracks:[{id:'b'}]}],
    home:{call:async (url,{body})=>{calls.push(body);return {picks:['b'],scores:[['b',.9]]};}},changed(){}});
  rec.configure('enabled',true);
  rec.configure('remote',true);
  for (const id of ['a1','b','a2','b']) rec.profile.record('listen',id,{duration:180,heard:id==='b'?5:150});
  t.mock.timers.tick(1000);
  await new Promise(resolve=>setImmediate(resolve));
  assert.deepEqual(calls[0].signals,[['b',0,true]]);
  assert.deepEqual(rec.picks,[]);
});

test('a like counts now, a like taken back and given again counts more, an unlike takes it back', () => {
  const {profile,advance,weight} = setup();
  profile.record('like','a');
  profile.record('like','b');
  profile.record('unlike','b');
  advance(.001);
  profile.record('like','b');
  assert.ok(weight('a')>0);
  assert.ok(weight('b')>weight('a'), 'a re-like is the song wanted now');
  profile.record('like','c');
  profile.record('unlike','c');
  assert.equal(weight('c'),0);
  // Given again days later it is an ordinary like.
  profile.record('like','d');
  profile.record('unlike','d');
  advance(3);
  profile.record('like','d');
  assert.ok(Math.abs(weight('d')-weight('a')*1)<.6 && weight('d')<weight('b'));
  // It fades: weeks later little of it is left.
  const now = weight('b');
  advance(60);
  assert.ok(weight('b')<now/4);
});

test('a re-like leans the picks towards its sound for a few days', () => {
  const {profile,play,advance} = setup();
  const m = () => profile.model(id => id[0]);
  play('xa'); play('yb');
  advance(.5);
  profile.record('like','yc'); profile.record('unlike','yc'); profile.record('like','yc');
  const rows = [{ id:'x1', weight:0 }, { id:'y1', weight:0 }];
  const scores = new Map([['x1',.1],['y1',.1]]);
  m().adjust(rows, scores, []);
  assert.ok(scores.get('y1')>scores.get('x1'));
});

test('opening an artist is a look: once per ten minutes, fading over two weeks, at most 3; less like this rides along', () => {
  let now = 21000 * day;
  const data = {};
  const store = { get:(k,d) => data[k] ?? d, set:(k,v) => data[k] = structuredClone(v) };
  const profile = listeningProfile(store, () => true, () => now);
  assert.ok(profile.record('artist', 'artist:khaos', { artist: 'KHAOS' }));
  assert.equal(profile.record('artist', 'artist:khaos', { artist: 'KHAOS' }), undefined);
  assert.deepEqual(profile.artists(), [['khaos', .5, 0]]);
  now += 14 * day;
  assert.deepEqual(profile.artists(), [['khaos', .25, 0]]);
  for (let i = 0; i < 20; i++) { now += 11 * 60000; profile.record('artist', 'artist:khaos', { artist: 'KHAOS' }); }
  assert.equal(profile.artists()[0][1], 3);
  profile.record('less', 'song-1', { artist: 'Moby' });
  assert.deepEqual(profile.artists().find(([k]) => k === 'moby'), ['moby', 0, now]);
  assert.equal(profile.record('artist', 'artist:', {}), undefined);
});
