// Two Still apps on one packs folder (still-ecosystem plans/PACK-FORMAT.md, Where packs live):
// Still Music's page side (app/packs.js folderHost over the kit's sharedStore) and its desktop
// side (desktop/packs-folder.js, compare and swap) for both, on a temp folder. Each changes a
// different pack at nearly the same time; both changes are in the folder after.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { createRequire } from 'node:module';
import * as P from '../../app/vendor/still/still-packs.js';
import { folderHost } from '../../app/packs.js';

// Still Music's contract as app-info.js builds it from contracts/.
const CONTRACT = { app: 'still-music', version: 1 };
for (const name of ['layouts', 'settings', 'images', 'slots', 'gestures']) {
  const c = JSON.parse(fs.readFileSync(new URL(`../../contracts/${name}.json`, import.meta.url), 'utf8'));
  for (const [k, v] of Object.entries(c)) if (!['$comment', 'app', 'version'].includes(k)) CONTRACT[k] = v;
}

const require = createRequire(import.meta.url);
const { createFolder } = require('../packs-folder.js');
const enc = (s) => new TextEncoder().encode(JSON.stringify(s));
const manifest = (id, name) => ({ format: 1, id, name, version: '1.0.0', author: 'Test', look: [{ colors: { dark: { 'still-accent': '#9fd3c7' } } }],
  options: [{ key: 'glow', type: 'switch', default: true, title: 'Glow' }] });

async function open(dir, app) {
  const folder = createFolder({ dir, app });
  const DESK = { packsLoad: () => folder.load(), packsSave: (d) => folder.save(d) };
  const { host } = folderHost(DESK, P, app);
  const store = P.sharedStore(host, await host.read(), { tell: (e) => { store.failed = e; } });
  const packs = P.createPacks({ app, appName: app, contract: CONTRACT, root: null, store });
  return { packs, store };
}

test('two apps change different packs at nearly the same time: both changes stay', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'packs-shared-'));
  try {
    const music = await open(dir, 'still-music');
    await music.packs.add(P.writeZip({ 'still-pack.json': enc(manifest('org.test.amber', 'Amber')) }));
    await music.packs.add(P.writeZip({ 'still-pack.json': enc(manifest('org.test.moss', 'Moss')) }));
    await music.store.idle();
    const player = await open(dir, 'still-player');
    await music.store.changed();
    music.packs.setOn('org.test.amber', false);
    player.packs.setOption('org.test.moss', 'glow', false);
    await Promise.all([music.store.idle(), player.store.idle()]);
    const s = JSON.parse(fs.readFileSync(path.join(dir, 'state.json'), 'utf8'));
    assert.equal(s.shared.packs['org.test.amber'].on, false);
    assert.equal(s.shared.packs['org.test.moss'].options.glow, false);
    assert.equal(Object.keys(s.installed).length, 2);
    assert.equal(fs.readdirSync(path.join(dir, 'files')).length, 2);
    await music.store.changed();
    assert.equal(music.packs.options('org.test.moss').find((o) => o.key === 'glow').value, false);
    assert.equal(music.store.failed, undefined);
    assert.equal(player.store.failed, undefined);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});

// ROUND2-ADOPT.md, Sync, everything an app does: points 5, 6, 8 and 9.
test('a pack file sync took away while the page waited is asked for under the lock and written again', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'packs-shared-'));
  try {
    const music = await open(dir, 'still-music');
    await music.packs.add(P.writeZip({ 'still-pack.json': enc(manifest('org.test.amber', 'Amber')) }));
    await music.store.idle();
    const [file] = fs.readdirSync(path.join(dir, 'files'));
    // Sync holds the lock and takes the file away; the page saves meanwhile.
    fs.writeFileSync(path.join(dir, '.lock'), '1');
    music.packs.setOn('org.test.amber', false);
    const saved = music.store.idle();
    await new Promise((r) => setTimeout(r, 150));
    fs.rmSync(path.join(dir, 'files', file));
    fs.rmSync(path.join(dir, '.lock'));
    await saved;
    assert.ok(fs.existsSync(path.join(dir, 'files', file)), 'the file is there again');
    assert.equal(JSON.parse(fs.readFileSync(path.join(dir, 'state.json'), 'utf8')).shared.packs['org.test.amber'].on, false);
    assert.equal(music.store.failed, undefined);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});

test('a pack whose file never came is named as it is and does not hold the save up', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'packs-shared-'));
  try {
    const fp = 'c'.repeat(64);
    fs.writeFileSync(path.join(dir, 'state.json'), JSON.stringify({ v: 1, shared: { order: ['org.example.moss', 'app.still.base'], packs: { 'org.example.moss': { on: true } } }, installed: { 'org.example.moss': { fingerprint: fp, source: 'sync', added: 1 } }, removed: [] }));
    const music = await open(dir, 'still-music');
    music.packs.setUserSetting('cover.bounce', 50);
    await music.store.idle();
    const s = JSON.parse(fs.readFileSync(path.join(dir, 'state.json'), 'utf8'));
    assert.equal(s.installed['org.example.moss'].fingerprint, fp);
    assert.ok(!fs.existsSync(path.join(dir, 'files', `${fp}.stillpack`)));
    assert.equal(music.store.failed, undefined);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});

test('a list that says the same is not written again; its time stays when it last changed', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'packs-shared-'));
  try {
    const music = await open(dir, 'still-music');
    await music.packs.add(P.writeZip({ 'still-pack.json': enc(manifest('org.test.amber', 'Amber')) }));
    await music.store.idle();
    const list = path.join(dir, 'state.json'), own = path.join(dir, 'apps', 'still-music.json');
    // Laid out by somebody else (sync, a Python app), some time ago.
    fs.writeFileSync(list, JSON.stringify(JSON.parse(fs.readFileSync(list, 'utf8'))));
    const old = new Date(Date.now() - 3600_000);
    fs.utimesSync(list, old, old);
    const was = fs.readFileSync(list, 'utf8');
    await music.store.changed();
    music.packs.setUserSetting('cover.bounce', 50);
    await music.store.idle();
    assert.equal(fs.readFileSync(list, 'utf8'), was);
    assert.ok(Math.abs(fs.statSync(list).mtimeMs - old.getTime()) < 2000);
    assert.equal(JSON.parse(fs.readFileSync(own, 'utf8')).user.settings['cover.bounce'], 50);
    const folder = createFolder({ dir, app: 'still-music' });
    const r = await folder.save({ state: was.replace(/^\{/, '{ '), expect: (await folder.load()).hash });
    assert.equal(r.ok, true);
    assert.equal(r.hash, (await folder.load()).hash, 'the answer is the hash of what is there');
    assert.equal(fs.readFileSync(list, 'utf8'), was);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});

test('a save keeps what the app does not know: an unknown key and made', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'packs-shared-'));
  try {
    fs.mkdirSync(path.join(dir, 'apps'));
    fs.writeFileSync(path.join(dir, 'state.json'), JSON.stringify({ v: 1, made: 1766400000000, later: { a: 1 }, shared: { order: ['app.still.base'], packs: {} }, installed: {}, removed: [] }));
    fs.writeFileSync(path.join(dir, 'apps', 'still-music.json'), JSON.stringify({ v: 1, list: { follow: true }, user: { made: 1766400000001, later: 'kept', settings: {}, layout: {} }, extra: true }));
    const music = await open(dir, 'still-music');
    music.packs.setUserSetting('cover.bounce', 50);
    await music.store.idle();
    const s = JSON.parse(fs.readFileSync(path.join(dir, 'state.json'), 'utf8'));
    assert.equal(s.made, 1766400000000);
    assert.deepEqual(s.later, { a: 1 });
    const own = JSON.parse(fs.readFileSync(path.join(dir, 'apps', 'still-music.json'), 'utf8'));
    assert.equal(own.user.made, 1766400000001);
    assert.equal(own.user.later, 'kept');
    assert.equal(own.extra, true, 'a key at the top of the app file goes back as it came');
    assert.equal(typeof own.user.contract, 'object', 'the engine says which contract it wrote with');
    assert.equal(own.user.settings['cover.bounce'], 50);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});
