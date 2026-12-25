import test from 'node:test';
import assert from 'node:assert/strict';
import { readTags } from '../../app/tags.js';

import fsp from 'node:fs/promises';
import path from 'node:path';
import { startHome } from './home-fixture.mjs';

const bytes = (...xs) => Buffer.concat(xs.map(x => Buffer.from(x)));
function int(n, le = false) {
  const b = Buffer.alloc(4);
  if (le) b.writeUInt32LE(n); else b.writeUInt32BE(n);
  return b;
}
const read = async (ext, data) => (await readTags(new File([data], 'Artist - Track.' + ext))).explicit;
function id3(text, wide) {
  const body = wide ? bytes([1,255,254], Buffer.from(text,'utf16le')) : bytes([3],text);
  const frame = bytes('TXXX', int(body.length), [0,0], body);
  return bytes('ID3', [wide ? 3 : 4,0,0], int(frame.length), frame);
}
function comments(value) {
  const tag = 'itunesadvisory=' + value;
  return bytes(int(0), int(1,true), int(tag.length,true), tag);
}
function ogg(value, opus) {
  const head = opus ? 'OpusHead' : '\x01vorbis';
  const tags = bytes(opus ? 'OpusTags' : '\x03vorbis',comments(value));
  return bytes('OggS', Buffer.alloc(22), [2,head.length,tags.length], head, tags);
}
const box = (type, body) => bytes(int(body.length+8),type,body);
function mp4(value) {
  const rating = box('rtng',box('data',bytes(int(21),int(0),[value])));
  return bytes(box('ftyp','M4A '), box('mdat',Buffer.alloc(4096)),
    box('moov',box('udta',box('meta',bytes(int(0),box('ilst',rating))))));
}
for (const value of [0,1,2,4]) test('advisory value ' + value + ' across saved formats', async () => {
  const expected = value === 1 || value === 4;
  for (const wide of [true,false]) assert.equal(await read('mp3',id3('ITUNESADVISORY\0'+(wide?'\ufeff':'')+value,wide)),expected);
  assert.equal(await read('m4a',mp4(value)),expected);
  const c = comments(value);
  assert.equal(await read('flac',bytes('fLaC',[132,0,0,c.length],c)),expected);
  for (const opus of [true,false]) assert.equal(await read('ogg',ogg(value,opus)),expected);
});
test('unrelated text, media payloads and truncated atoms cannot set the badge', async () => {
  assert.equal(await read('mp3',id3('NOTES\0ITUNESADVISORY=1')),false);
  assert.equal(await read('m4a',box('mdat',mp4(1))),false);
  assert.equal(await read('m4a',mp4(1).subarray(0,-1)),false);
});

test('home backfills by id and syncs uploads and scans without a second revision', async t => {
  const { base } = await startHome(t, async (music, data) => {
    await fsp.mkdir(data);
    await fsp.writeFile(path.join(music,'old.m4a'),mp4(1));
    await fsp.writeFile(path.join(music,'clean.m4a'),mp4(2));
    const old = { id:'oldSong',file:'old.m4a',title:'My edit',rev:1 };
    await fsp.writeFile(path.join(data,'library.json'),JSON.stringify({rev:1,tracks:{oldSong:old}}));
  });
  const {token} = await (await fetch(base+'/api/pair',{method:'POST',body:'{"device":"Music"}'})).json();
  const headers = {authorization:'Bearer '+token};
  const scan = () => fetch(base+'/api/scan',{method:'POST',headers});
  const since = async rev => (await fetch(base+'/api/library?since='+rev,{headers})).json();
  await scan();
  const library = await since(1);
  assert.equal(library.tracks.length,2);
  const old = library.tracks.find(t=>t.id==='oldSong');
  assert.equal(old.title,'My edit');
  assert.equal(old.explicit,true);
  assert.equal(library.tracks.find(t=>t.file==='clean.m4a').explicit,false);
  await scan();
  assert.deepEqual((await since(library.rev)).tracks,[]);
  const meta = Buffer.from(JSON.stringify({title:'Upload',file:'song.mp3'})).toString('base64');
  const put = await fetch(base+'/api/songs/myUpload',{method:'PUT',headers:{...headers,'x-still-meta':meta},body:id3('ITUNESADVISORY\0'+'1')});
  assert.equal(put.status,201);
  assert.equal((await since(library.rev)).tracks[0].explicit,true);
});
