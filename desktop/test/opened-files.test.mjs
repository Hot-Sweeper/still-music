// Files opened with Still Music: what a start names (desktop/opened-files.js) and what the page does with them.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { createRequire } from 'node:module';
import { run } from './app-source.mjs';

const { openedPaths, againArgs } = createRequire(import.meta.url)('../opened-files.js');
const APP = '/home/me/still-music/desktop';

test('a start names files by path, by address or from its own folder; options and the app itself are none', () => {
  const argv = ['/x/electron', '--allow-file-access', APP, '/m/a b.mp3', 'new/c.wav', 'file:///m/%C3%BC%23.flac', '--like', '/m/a b.mp3', ''];
  assert.deepEqual(openedPaths(argv, '/home/me', APP), ['/m/a b.mp3', '/home/me/new/c.wav', '/m/ü#.flac']);
  assert.deepEqual(openedPaths(['/x/electron', 'desktop', '--next'], '/home/me/still-music', APP), []);
});

test('starting again by itself opens nothing twice', () => {
  const argv = ['/x/electron', APP, '--devtools', '/m/a.mp3', 'c.wav'];
  assert.deepEqual(againArgs(argv, '/home/me', APP), [APP, '--devtools']);
});

test('the launcher file passes files on, and offers the app for music only', () => {
  const text = fs.readFileSync(new URL('../kde/still-music.desktop', import.meta.url), 'utf8');
  assert.match(text, /^Exec=@BIN@ %F$/m);
  const types = text.match(/^MimeType=(.*);$/m)[1].split(';');
  assert.ok(types.length > 5 && types.every((t) => t.startsWith('audio/')));
});

/** The page around openFiles: its queue, and what was started. */
function page({ files, ids, during = () => {} }) {
  const env = {
    S: { queue: ['was'], qi: 0 }, C: { ready: false }, did: [],
    DESK: { openedFiles: async () => files.splice(0) },
    entries: () => env.S.queue.map((id) => `slot-${id}`),
    playQueue: (list, start, ctx, chosen, keep) => { env.did.push(`play ${list}`); assert.equal(keep, true); env.S.queue = [...list, 'auto']; env.S.qi = 0; },
    insertAll: (at, list) => { env.did.push(`after ${at}: ${list}`); },
    addFiles: async (_files, { first }) => { if (ids.length) first(ids[0]); await during(env); return ids; },
  };
  return Object.assign(env, run(['openFiles'], env));
}

test('the first opened song plays, once the home had its first word, and the others follow it', async () => {
  const p = page({ files: ['a', 'b', 'c'], ids: ['s1', 's2', 's3', 's2'] });
  const done = p.openFiles();
  await new Promise((r) => setTimeout(r, 20));
  assert.deepEqual(p.did, [], 'waits for the home');
  p.C.ready = true;
  await done;
  assert.deepEqual(p.did, ['play s1', 'after 1: s2,s3']);
  await p.openFiles();
  assert.equal(p.did.length, 2, 'nothing left to open');
});

test('what was started while a folder still came in goes on', async () => {
  const p = page({ files: ['a', 'b'], ids: ['s1', 's2'], during: (env) => { env.S.queue = ['other']; } });
  p.C.ready = true;
  await p.openFiles();
  assert.deepEqual(p.did, ['play s1']);
});
