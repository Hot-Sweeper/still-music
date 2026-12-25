// What you set yourself (app/packs.js PACKED, moveSettings; app/arrange.js; actionOf): kept by
// the packs engine, yours before a pack's before Still's, moved there once from this window's storage.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import * as P from '../../app/vendor/still/still-packs.js';
import { PACKED, moveSettings } from '../../app/packs.js';
import { actionOf, places, inOrder, HOME, BUTTONS } from '../../app/arrange.js';

const root = fileURLToPath(new URL('../../', import.meta.url));
const json = (p) => JSON.parse(fs.readFileSync(path.join(root, p), 'utf8'));
const CONTRACT = { app: 'still-music', version: 1 };
for (const name of ['layouts', 'settings', 'images', 'slots', 'gestures']) for (const [k, v] of Object.entries(json(`contracts/${name}.json`))) if (!['$comment', 'app', 'version'].includes(k)) CONTRACT[k] = v;
const FIXTURE = path.join(root, 'desktop/test/fixtures/carnival');
const files = (dir, pre = '') => Object.fromEntries(fs.readdirSync(dir, { withFileTypes: true }).flatMap((e) => (e.isDirectory()
  ? Object.entries(files(path.join(dir, e.name), `${pre}${e.name}/`)) : [[pre + e.name, new Uint8Array(fs.readFileSync(path.join(dir, e.name)))]])));
const engine = (form = 'desktop', input = null) => P.createPacks({ app: 'still-music', appName: 'Still Music', form, input, contract: CONTRACT, root: null, store: P.memoryStore() });
const storage = (values) => {
  const m = new Map(Object.entries(values).map(([k, v]) => [`still-music-${k}`, JSON.stringify(v)]));
  return { getItem: (k) => m.get(k) ?? null, setItem: (k, v) => m.set(k, String(v)), m };
};
const values = (packs) => Object.fromEntries(Object.entries(packs.resolved.layout.options).map(([k, v]) => [k, v.value]));
const check = P.ownOf(CONTRACT).check;

test('every setting of the contract has its name in the app, but the width of this window', () => {
  const keys = CONTRACT.settings.map((s) => s.key);
  assert.deepEqual(Object.values(PACKED).sort(), keys.filter((k) => k !== 'library.covers').sort());
  assert.equal(CONTRACT.settings.find((s) => s.key === 'library.covers').local, true);
});

test('settings from before move to the engine once, only values they take', () => {
  const packs = engine();
  packs.setUserSetting('rows.quality', true); // already here, say from another device
  const kept = storage({ 'np-cover': false, 'col-album': true, 'col-quality': false, bounce: 1.5, 'lib-sort': 'custom', 'hits-button': 'junk', autoplay: true, 'eq-on': true });
  const moved = moveSettings(packs, kept, check);
  assert.deepEqual(moved.sort(), ['cover.bounce', 'playback.autoplay', 'player.coverLight', 'rows.album']);
  assert.equal(packs.setting('player.coverLight'), 'off');
  assert.equal(packs.setting('rows.quality'), true, 'what the engine has from you stays');
  assert.equal(packs.resolved.settings['playback.autoplay'].from, 'user', 'a choice equal to the usual one is still yours');
  assert.equal(packs.setting('library.sort'), 'played');
  assert.equal(kept.getItem('still-music-lib-own'), 'true', 'your own order stays in this library');
  assert.equal(kept.getItem('still-music-col-album'), 'true', 'the old entry stays for the previous version');
  packs.setUserSetting('rows.album', undefined);
  assert.deepEqual(moveSettings(packs, kept, check), []);
  assert.equal(packs.setting('rows.album'), false);
});

test('Carnival Music uses everything the contract offers, and yours wins over it', async () => {
  const packs = engine();
  const r = await packs.add(P.writeZip(files(FIXTURE)));
  assert.equal(r.ok, true, r.reason);
  assert.deepEqual(r.left || [], []);
  const m = json('desktop/test/fixtures/carnival/still-pack.json');
  const has = (list, key) => [...new Set((list || []).flatMap((x) => Object.keys(x[key] || {})))];
  assert.deepEqual(CONTRACT.settings.map((s) => s.key).filter((k) => !has(m.settings, 'values').includes(k)), []);
  assert.deepEqual([...new Set(CONTRACT.layouts.flatMap((l) => l.options.map((o) => o.key)))].filter((k) => !has(m.layouts, 'options').includes(k)), []);
  for (const s of CONTRACT.settings) assert.equal(packs.resolved.settings[s.key].from, m.id, `${s.key} comes from the pack`);
  packs.setUserSetting('rows.album', false);
  packs.setUserGesture('key.space', 'none');
  packs.setLayoutOption('player.position', 'top');
  assert.deepEqual([packs.setting('rows.album'), packs.gesture('key.space'), packs.resolved.layout.options['player.position']].map((v) => v?.value ?? v), [false, null, 'top']);
  packs.setOn(m.id, false);
  assert.equal(packs.setting('player.coverLight'), 'glow');
  assert.equal(packs.setting('rows.album'), false);
});

test('without a pack every place is where it always was', () => {
  const o = values(engine());
  assert.deepEqual(places(o), places({}));
  assert.deepEqual(places(o), { libSide: 'left', libView: 'list', playing: 'right', player: 'bottom', tabs: 'bottom', mini: 'floating', playerOpen: 'full' });
  assert.deepEqual(o['home.sections'].filter((k) => !HOME.includes(k)), []);
  assert.deepEqual(o['player.buttons'], Object.keys(BUTTONS));
  assert.deepEqual(places(values(engine('phone')), { phone: true }), places({}, { phone: true }));
});

test('a floating bar joins the open panel in a tall window; parts hidden or empty are skipped', () => {
  assert.equal(places({ 'player.position': 'floating' }, { tall: true, side: true }).player, 'bottom');
  assert.equal(places({ 'player.position': 'floating' }, { tall: true }).player, 'floating');
  assert.deepEqual(inOrder(['b', 'x', 'a'], { a: 1, b: 2, x: '' }), [2, 1]);
});

test('a narrow window keeps its mouse and keys, a phone has none, yours counts in both', () => {
  const narrow = engine('phone', 'desktop'), phone = engine('phone');
  assert.equal(actionOf(narrow, CONTRACT, 'key.space'), 'play');
  assert.equal(actionOf(narrow, CONTRACT, 'mini.swipeUp'), 'open');
  assert.equal(actionOf(phone, CONTRACT, 'key.space'), null);
  narrow.setUserGesture('key.space', 'none');
  assert.equal(actionOf(narrow, CONTRACT, 'key.space'), null, 'nothing is a choice');
  narrow.setForm('desktop');
  assert.equal(actionOf(narrow, CONTRACT, 'key.space'), null);
  assert.equal(actionOf(null, CONTRACT, 'key.l'), 'search', 'without the engine the usual one');
});
