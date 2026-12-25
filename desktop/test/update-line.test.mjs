// Settings, Updates: "up to date" only after a check said so (friend test, ACCEPTANCE-FINAL.md,
// Later). The updater keeps checked, the page hands it to the kit, which words the row (still-ui.js).
import './words-setup.mjs';
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { createRequire } from 'node:module';
import { StillUI } from '../../app/vendor/still/still-ui.js';
import { createUpdatesUI } from '../../app/updates-ui.js';

const require = createRequire(import.meta.url);
const { createUpdates } = require('../updates.js');
const tmpRoot = await fs.stat('/dev/shm').then(() => '/dev/shm', () => os.tmpdir());

async function checkout({ git = true } = {}) {
  const root = await fs.mkdtemp(path.join(tmpRoot, 'still-update-line-'));
  const repo = path.join(root, 'repo');
  await fs.mkdir(path.join(repo, 'app'), { recursive: true });
  await fs.writeFile(path.join(repo, 'app', 'index.html'), 'one');
  await fs.writeFile(path.join(repo, 'still-app.json'), JSON.stringify({ version: '1.2.3' }));
  if (git) {
    const g = (...a) => execFileSync('git', ['-C', repo, ...a], { env: { ...process.env, GIT_AUTHOR_NAME: 't', GIT_AUTHOR_EMAIL: 't@t', GIT_COMMITTER_NAME: 't', GIT_COMMITTER_EMAIL: 't@t' } });
    g('init', '-q', '-b', 'main'); g('add', '-A'); g('commit', '-q', '--no-gpg-sign', '-m', 'First build');
  }
  return { repo, profile: path.join(root, 'profile'), done: () => fs.rm(root, { recursive: true, force: true }) };
}

test('the updater says checked only after a check that answered', async () => {
  const c = await checkout();
  try {
    const u = createUpdates({ repo: c.repo, userData: c.profile, sleep: async () => {} });
    await u.launch();
    assert.equal(u.view().checked, false, 'nothing checked at start');
    assert.equal(u.view().version, '1.2.3');
    const v = await u.check();
    assert.equal(v.checked, true);
    assert.equal(v.unreachable, false);
  } finally { await c.done(); }
});

test('a copy without Git: never checked, the check could not ask', async () => {
  const c = await checkout({ git: false });
  try {
    const u = createUpdates({ repo: c.repo, userData: c.profile, sleep: async () => {} });
    await u.launch();
    assert.equal(u.view().checked, false);
    const v = await u.check();
    assert.equal(v.checked, false);
    assert.equal(v.unreachable, true);
  } finally { await c.done(); }
});

/** What the kit makes of the row (StillUI.updateState), as its settings page does. */
const worded = (row, lang = 'en') => (row.title && !row.state ? row : StillUI.updateState(row, { lang, app: { name: 'Still Music', version: '0.9.25' } }));

/** The Updates row the page shows for a sequence of updater states, in English and German. */
async function rows(states, lang = 'en') {
  globalThis.window = { StillUI: { whatsNew: { after: () => false } } };
  let push = null;
  let i = 0;
  const desk = { updates: {
    state: async () => states[0],
    check: async () => states[++i] ?? states.at(-1),
    onState: (fn) => { push = fn; },
    whatsNew: async () => null,
  } };
  const store = { get: (_k, d) => d, set() {} };
  const ui = createUpdatesUI({ desk, store, lang });
  await ui.init();
  return { row: () => worded(ui.page().row, lang), push: (s) => push(s) };
}

const base = { version: '0.9.25', auto: true, checking: false, unreachable: false, ready: null, pinned: false, previous: null };

test('before any check the row is not checked; after a check that worked, checked', async () => {
  const r = await rows([{ ...base, checked: false }, { ...base, checked: true }]);
  assert.ok(!r.row().checked, 'no tick');
  assert.equal(r.row().title, 'Still Music 0.9.25', 'the version alone');
  assert.equal(typeof r.row().onCheck, 'function', 'the version is still what you tap to check');
  await r.row().onCheck();
  assert.equal(r.row().checked, true, 'the kit says up to date, with the tick');
  assert.equal(r.row().title, 'Still Music 0.9.25, up to date');
});

test('a check that failed is never checked; an older main process without checked neither', async () => {
  const r = await rows([{ ...base }, { ...base, checked: false, unreachable: true }]);
  assert.ok(!r.row().checked, 'no checked from an older main process');
  await r.row().onCheck();
  assert.ok(!r.row().checked);
  assert.deepEqual([r.row().note, r.row().label], ['Couldn\'t check for updates', 'Try again']);
  assert.equal(typeof r.row().onAction, 'function');
});

test('while checking the row says so', async () => {
  const r = await rows([{ ...base, checked: false, checking: true }]);
  assert.equal(r.row().checking, true);
  assert.ok(!r.row().checked);
});

test('a quiet check in the background tells the page, which then is checked', async () => {
  const r = await rows([{ ...base, checked: false }]);
  assert.ok(!r.row().checked);
  r.push({ ...base, checked: true });
  assert.equal(r.row().checked, true);
});

test('main.js sends the state of a quiet check to the page', async () => {
  const main = await fs.readFile(new URL('../main.js', import.meta.url), 'utf8');
  const quiet = main.slice(main.indexOf('async function quietly()'), main.indexOf('function restart('));
  assert.match(quiet, /if \(v\) pushUpdates\(v\);/);
});

test('going back asks nothing and stops nothing: a line with Undo, the row waits for the next start', async () => {
  const back = { ...base, checked: true, previous: { version: '0.9.24' }, ready: { version: '0.9.26', notes: [], clean: true } };
  for (const [lang, title, note, said, undo] of [
    ['en', 'Going back to Still Music 0.9.24', 'At the next start', 'Still Music 0.9.24 comes back at the next start', 'Undo'],
    ['de', 'Zurück zu Still Music 0.9.24', 'Beim nächsten Start', 'Still Music 0.9.24 kommt beim nächsten Start zurück', 'Rückgängig'],
  ]) {
    globalThis.window = { StillUI: { whatsNew: { after: () => false } } };
    const did = [], toasts = [];
    const desk = { updates: {
      state: async () => back, whatsNew: async () => null, restart: () => did.push('restart'), toNewest: () => did.push('newest'),
      goBack: async () => { did.push('back'); return { ...back, goingBack: { version: '0.9.24' } }; },
      stay: async () => { did.push('stay'); return back; },
    } };
    const ui = createUpdatesUI({ desk, store: { get: (_k, d) => d, set() {} }, lang, toast: (msg, action) => toasts.push([msg, action]) });
    await ui.init();
    await ui.page().back.run();
    assert.equal(toasts[0][0], said);
    assert.equal(toasts[0][1].label, undo);
    const row = worded(ui.page().row, lang);
    assert.deepEqual([row.title, row.note, row.label], [title, note, lang === 'de' ? 'Neu starten' : 'Restart now'], 'before Update ready');
    assert.equal(ui.page().back, undefined);
    await toasts[0][1].run();
    assert.equal(worded(ui.page().row, lang).icon, 'download', 'Update ready again');
    assert.equal(ui.page().back.version, '0.9.24');
    assert.deepEqual(did, ['back', 'stay']);
  }
});

test('what is ready, on its way or still being written is said in the kit\'s words', async () => {
  const ready = { version: '0.9.26', notes: ['One', 'Two', 'Three', 'Four'], clean: true };
  const at = async (s, lang) => (await rows([{ ...base, ...s }], lang)).row();
  let row = await at({ ready });
  assert.deepEqual([row.title, row.note, row.label], ['Update ready, 0.9.26', 'One\nTwo\nThree\nInstalls when you close Still Music', 'Restart to update']);
  row = await at({ ready: { ...ready, notes: [], clean: false } });
  assert.equal(row.note, 'A change is still being written; it updates once that is done');
  row = await at({ ready: { ...ready, notes: [] }, progress: .38 });
  assert.deepEqual([row.note, row.progress], ['Downloading, 38 %', .38]);
  row = await at({ ready: { ...ready, version: '0.9.25', notes: [] }, auto: false }, 'de');
  assert.deepEqual([row.title, row.note], ['Update bereit', ''], 'two builds of one version: no number');
  row = await at({ goingBack: { version: '0.9.25' } });
  assert.equal(row.title, 'Going back to the previous version');
});

test('going back that does not work says so', async () => {
  globalThis.window = { StillUI: { whatsNew: { after: () => false } } };
  const toasts = [];
  const desk = { updates: { state: async () => ({ ...base, previous: { version: '0.9.24' } }), whatsNew: async () => null, goBack: async () => { throw new Error('tar 1'); } } };
  const ui = createUpdatesUI({ desk, store: { get: (_k, d) => d, set() {} }, toast: (msg) => toasts.push(msg) });
  await ui.init();
  await ui.page().back.run();
  assert.deepEqual(toasts, ['Going back did not work. Nothing has changed']);
  assert.equal(ui.page().back.version, '0.9.24');
});
