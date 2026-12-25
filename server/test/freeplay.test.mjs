import test from 'node:test';
import assert from 'node:assert/strict';
import { freeplay } from '../../app/freeplay.js';

const tracks = ['a','b','c','d'].map(id => ({id,artist:id}));
const opts = { taste:()=>({plays:0}), affinity:new Map([['b',.9]]), avoid:[], random:()=>0 };
const ids = rows => rows.map(t=>t.id);

test('starts with taste, respects a skip and avoids the most recent songs', () => {
  assert.deepEqual(ids(freeplay(tracks, [], 1, opts)), ['b']);
  assert.notEqual(freeplay(tracks, [], 1, {...opts,avoid:[tracks[1]]})[0].id,'b');
  assert.equal(freeplay(tracks, ['a','b'], 1, opts)[0].id,'c');
});

test('the last sound guides the next choice even without personal scores', () => {
  const rows = tracks.map(t=>({...t,v:['a','c'].includes(t.id)?[1,0]:[0,1]}));
  assert.equal(freeplay(rows,['a'],1,{...opts,affinity:new Map()})[0].id,'c');
});

test('small libraries keep going without adjacent repeats or duplicates inside a batch', () => {
  for (const n of [2,3,4]) {
    const played = [];
    for (let i=0;i<12;i++) {
      const more = ids(freeplay(tracks.slice(0,n),played.slice().reverse(),3,opts));
      assert.ok(more.length);
      assert.equal(new Set(more).size,more.length);
      played.push(...more);
    }
    assert.ok(played.every((id,i)=>id!==played[i-1]));
  }
  assert.deepEqual(freeplay([],[],4,opts),[]);
  assert.deepEqual(freeplay(tracks.slice(0,1),['a'],3,opts),[]);
});
