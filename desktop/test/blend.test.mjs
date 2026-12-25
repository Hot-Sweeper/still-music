import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { planBlend } from '../../app/blend.js';

const fixture = JSON.parse(readFileSync(new URL('../../android/app/src/test/resources/blend-cases.json', import.meta.url)));
const song = (bpm, beat = .35) => ({
  loud:-14, duration:65, feel:{ bpm, beat, pulse:.9 },
  edges:{ in:0, end:60, rise:0, out:60, head:Array(32).fill(0), tail:Array(48).fill(0) },
});

test('aligned, half-time and unrelated tempos use different bass handoffs', () => {
  for (const bpm of [60,120,121,240]) {
    const plan = planBlend(song(120,0),song(bpm,bpm === 240 ? .1 : .35));
    if (bpm === 240) assert.equal(plan.swap,null); // too short
    else assert.ok(Math.abs(plan.swap - .35) < .001);
  }
  for (const bpm of [81,100,150]) assert.equal(planBlend(song(120),song(bpm)).swap,null);
  assert.equal(planBlend(song(120),{...song(120),feel:null}).swap,null);
});

test('a sudden decay does not wait in silence for the next grid beat', () => {
  const a = song(120,0);
  a.edges.tail.fill(-30,40);
  const p = planBlend(a,song(97,0));
  assert.equal(p.kind,'ring');
  assert.ok(p.land - p.last <= .041);
  assert.equal(p.out[0],1);
});

test('quiet lead-in stays intact under the final phrase', () => {
  const b = song(null);
  b.edges.in = 1.25;
  b.edges.head.fill(-22,0,16);
  const p = planBlend(song(null),b);
  assert.equal(p.offset,1.25);
  assert.equal(p.land-p.at,4);
  assert.equal(p.kind,'cut');
});

test('seeded song pairs are bounded and monotone, with no silent or invalid gain endpoints', () => {
  for (const c of fixture.cases) {
    const a=fixture.songs[c.a], b=fixture.songs[c.b];
    const p=planBlend(a,b,c);
    if (!p) { assert.equal(c.plan,null); continue; }
    assert.ok(p.at>=0 && p.at<=p.land && p.land<=p.end && p.outDur>0);
    assert.ok(p.offset === (b.edges?.in || 0));
    if (!p.out) continue;
    assert.equal(p.out[0],1);
    assert.equal(p.in[0],0);
    assert.equal(p.in.at(-1),1);
    assert.ok(p.out.at(-1)<1e-5);
    for(let i=1;i<p.out.length;i++) {
      assert.ok(p.out[i]<=p.out[i-1] && p.out[i]>=0);
      assert.ok(p.in[i]>=p.in[i-1] && p.in[i]<=1);
    }
  }
});

test('a quiet sustained outro is music, not twelve seconds of padding', () => {
  const a = song(null);
  a.edges.tail.fill(-32);
  const p = planBlend(a,song(null));
  assert.equal(p.land,60);
  assert.equal(p.at,60);
});
