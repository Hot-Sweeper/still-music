// What a music source says is shown as text, never run (app/app.js webRow, cover): a track number or a
// cover address with markup in it stays a number and an address.
import test from 'node:test';
import assert from 'node:assert/strict';
import { run } from './app-source.mjs';

const base = {
  T: { explicit: 'Explicit', notDownloaded: '', inLibrary: '' }, S: { byId: new Map(), index: null }, WEB: { getting: new Map() },
  current: () => null, mineOf: () => null, icon: () => '', artistLinks: (s) => s, canSave: () => false, foundId: (x) => `pr:${x.id}`,
  isNew: () => false, letter: (s) => s, coverPx: () => 0, PACK_COVER: { url: '' }, home: { connected: true, coverUrl: () => '' },
};

test('the track number of a found song is a number', () => {
  const { webRow } = run(['esc', 'fmt', 'webRow'], base);
  const row = (n) => webRow({ id: 'a', title: 'A', artist: 'B', album: 'C', n }, 4).match(/<span class="num">(.*?)<\/span><span class="eq">/)[1];
  assert.equal(row(7), '7');
  assert.equal(row('7'), '7');
  assert.equal(row(undefined), '5');
  assert.equal(row('1</span><img src=x onerror=alert(1)>'), '5');
});

test('a found song\'s cover address cannot leave its attribute', () => {
  const { cover } = run(['esc', 'coverUrl', 'cover'], base);
  const html = cover({ id: 'pr:a', web: true, art: 'https://x/"onerror="alert(1)' }, 'sm');
  assert.match(html, /<img src="https:\/\/x\/&quot;onerror=&quot;alert\(1\)"/);
  assert.doesNotMatch(html, /"onerror="/);
});
