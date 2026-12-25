import test from 'node:test';
import assert from 'node:assert/strict';
import { edgesOf, EDGES_V, EDGE_STEP } from '../../app/chain.js';
import { backgroundMeasure, knownFields, mergeMeasurements } from '../../app/edge-sync.js';

function signal(rate, duration, level) {
  return Float32Array.from({ length: Math.round(rate * duration) }, (_, i) =>
    Math.SQRT2 * Math.sin(2 * Math.PI * 330 * i / rate) * 10 ** (level(i / rate) / 20));
}

test('quiet pickup and trailing ambience survive a much louder middle', () => {
  const song = signal(22050, 10, t => {
    if (t < 1.235 || t >= 8.917) return -88;
    return t < 2.7 || t > 7 ? -59 : -12;
  });
  const e = edgesOf(song, 22050, -12);
  assert.equal(e.v, EDGES_V);
  assert.ok(e.in <= 1.235 && e.in >= 1.215, e.in);
  assert.ok(e.end >= 8.917 && e.end <= 8.927, e.end);
  assert.ok(e.rise > .9 && e.out < 7.5);
  assert.ok(e.head[0] < -40 && e.tail.at(-1) < -40);
});

test('exponential decay rings until it reaches the floor, then skips the padding', () => {
  const song = signal(16000, 13, t => t < 4 ? -20 : Math.max(-85, -20 - (t - 4) * 10));
  const e = edgesOf(song, 16000, -20);
  assert.ok(Math.abs(e.end - 8.5) <= .04, e.end);
  assert.ok(Math.abs(e.last - 5.2) <= .04, e.last);
  assert.ok(e.last > e.out && e.end > e.last);
});

test('stray clicks on either side cannot extend a song into the padding', () => {
  const song = signal(48000, 5, t => t >= .8 && t < 3.2 ? -17 : -95);
  for (const at of [.4,4.7]) song.fill(.9, at*48000-3, at*48000+3);
  const e = edgesOf(song, 48000, -17);
  assert.equal(e.in,.79);
  assert.equal(e.end,3.2);
});

test('22.05 kHz clock stays aligned, even across a long silent passage and partial last frame', () => {
  const rate = 22050;
  const song = new Float32Array(Math.round(180.047 * rate));
  song.fill(.2,0,rate*3);
  song.fill(.2,rate*179);
  const e = edgesOf(song,rate,-14);
  assert.equal(e.in,0);
  assert.equal(e.end,song.length/rate);
  assert.equal(e.last,e.end);
  assert.equal(e.head.length,8 / EDGE_STEP);
  assert.equal(e.tail.length,12 / EDGE_STEP);
  assert.ok(e.tail.every(Number.isFinite));
});

test('silence, isolated impulse and empty audio produce no plan metadata', () => {
  const samples = new Float32Array(40000);
  assert.equal(edgesOf(samples,8000,null),null);
  samples[1200]=1;
  assert.equal(edgesOf(samples,8000,null),null);
  assert.equal(edgesOf(new Float32Array(),8000,null),null);
});

test('existing home files wait until playback, local files upgrade in the level pass', () => {
  const song = { home:true, edges:{ v:2 }, loud:-15 };
  assert.equal(backgroundMeasure(song,true,false,false),false);
  assert.equal(backgroundMeasure({...song, path:'/music/file'},true,false,false),true);
  assert.equal(backgroundMeasure({...song, blob:{}},true,true,false),false);
  assert.equal(backgroundMeasure({...song, edges:null},true,false,false),true);
  assert.equal(backgroundMeasure({...song, edges:null},false,false,false),false);
});

test('versioned edges and their corresponding beat grid travel together to home and back', () => {
  const old = {edges:{v:2,end:132},feel:{v:2,beat:.4}};
  const updated = {edges:{v:3,end:134},feel:{v:2,beat:.5}};
  const home = structuredClone(old), device = structuredClone(old);
  const keys = ['edges','feel','clap'];
  assert.equal(mergeMeasurements(device,updated),true);
  assert.deepEqual(knownFields(device,home,keys),['clap']);
  assert.equal(mergeMeasurements(home,device),true);
  assert.deepEqual(home,updated);
  assert.equal(mergeMeasurements(home,old),false);
  assert.deepEqual(home,updated);
  assert.deepEqual(knownFields(device,home,keys),keys);
  assert.equal(mergeMeasurements(device,old),false);
  assert.deepEqual(device,updated);
  assert.equal(mergeMeasurements(device,{edges:{v:4,end:135},feel:{v:1,beat:.1}}),true);
  assert.deepEqual(device.feel,updated.feel);
});
