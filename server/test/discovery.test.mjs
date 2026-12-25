import test from 'node:test';
import assert from 'node:assert/strict';
import { discover } from '../../app/discovery.js';
import { discoverAtHome } from '../discover.mjs';
import { packVec } from '../../app/home.js';

const now = Date.parse('2026-03-15T12:00Z');
const song = (id, artist = 'Ash', date) => ({ id, artist, title: id, date });
const base = { now, rows: [{ artist: 'Ash', weight: 2 }], kept: t => t.id === 'kept' };
const ids = songs => songs.map(s => s.id);
const empty = { releases: [], suggestions: [] };

test('only listeners with positive votes trigger lookups, and cancelling stops follow-ups', async () => {
  let active = true, calls = 0;
  const opts = { ...base, artist: () => { calls++; active = false; return { albums: [{ id:'a' }] }; },
    album: () => calls++, search: () => calls++, active: () => active };
  assert.deepEqual(await discover({ ...opts, rows: [...base.rows, { artist:'ASH', weight:-3 }], genres:['jazz'] }), empty);
  assert.equal(calls, 0);
  assert.deepEqual(await discover(opts), empty);
  assert.equal(calls, 1);
});

test('release dates come from the song or its album, never a guess from a year', async () => {
  const result = await discover({ ...base,
    artist: () => ({ top: [song('kept'), song('future','Ash','2026-04-01'), song('echo'), song('echo2','Ash','2026-03-01')],
      source: 'music', singles: [{ id:'record', releaseDate:'2026-03-12' }] }),
    album: record => record.source === 'music' && { tracks:[song('echo'), song('other','Else')] },
    search: () => [song('echo2')],
  });
  assert.deepEqual(ids(result.releases), ['echo','echo2']);
  assert.deepEqual(result.suggestions, []);
  for (const date of ['2026', '2026-02-31', '2025-12-01', undefined]) {
    const found = await discover({ ...base, artist: () => ({ top:[song('old','Ash',date)] }) });
    assert.deepEqual(found.releases, []);
    assert.deepEqual(ids(found.suggestions), ['old']);
  }
});

test('rotate through favourites and related artists, ignoring legacy genre seeds', async () => {
  const queries = [], artists = new Set();
  for (let hour = 0; hour < 6; hour++) {
    const result = await discover({ ...base, now: now + hour*3600000, genres:['jazz','soul'],
      rows: ['A','B','C','D','E','F'].map((artist,i) => ({ artist, weight:6-i })),
      artist: name => { artists.add(name); return { similar: [{name:'Birch'}, {name:'Pine'}] }; },
      search: q => { queries.push(q); if (q === 'jazz') throw Error('offline'); return [song(q,q), song(q,q)]; },
    });
    assert.ok(result.suggestions.length >= 1);
    assert.equal(new Set(ids(result.suggestions)).size, result.suggestions.length);
  }
  assert.equal(artists.size, 6);
  assert.deepEqual(new Set(queries), new Set(['Birch','Pine']));
});

test('home resolves trusted artists and discards weak embeddings without warming audio', async () => {
  const packed = (n,x) => packVec(Float32Array.from({ length:n }, (_, i) => i ? 0 : x));
  const pair = x => ({ clap:packed(512,x), eg:packed(768,x) });
  const calls = [];
  const lib = { tracks:{ one:{ artist:'Ash', ...pair(1) }, two:{ artist:'Hidden' } }, archived:{two:{on:true}} };
  const result = await discoverAtHome({ lib, now, kept: base.kept,
    signals:[['one',2,false],['two',3],['missing',2],['one',-3]],
    sources: {
      artist: ({name}) => { calls.push(name); return { top:[{...song('near'),...pair(.9)}, {...song('far'),...pair(-1)}] }; },
      search: async q => ({ songs:[song('kept',q)] }),
      warm: () => calls.push('warm'),
    },
  });
  assert.deepEqual(calls, ['Ash']);
  assert.deepEqual(ids(result.suggestions), ['near']);
  assert.equal('clap' in result.suggestions[0], false);
});

test('a legacy genre request never reaches a source or crowds out releases', async () => {
  const songs = Array.from({length:8}, (_, i) => song('g'+i,'artist'+i));
  const result = await discover({ ...base, genres:['house'],
    rows:[...base.rows, {artist:'artist0',weight:-1}],
    search: q => q === 'house' ? songs : [],
    artist: () => ({ top: [song('new','Ash','2026-03-03')] }),
  });
  assert.deepEqual(ids(result.releases), ['new']);
  assert.deepEqual(ids(result.suggestions), []);
});
