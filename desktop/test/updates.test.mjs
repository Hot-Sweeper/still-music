// Updates on the computer (desktop/updates.js), against a throwaway checkout:
// up to date, Checking for at least 600 ms, Update ready with What's new, the
// rule for updating by itself, and going back to the previous build.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const { createUpdates, mayApply, notesFrom, QUIET_MS, CHECKING_MS } = require('../updates.js');

const tmpRoot = (await fs.stat('/dev/shm').then(() => '/dev/shm', () => os.tmpdir()));

async function checkout() {
  const root = await fs.mkdtemp(path.join(tmpRoot, 'still-updates-'));
  const repo = path.join(root, 'repo');
  const profile = path.join(root, 'profile');
  await fs.mkdir(path.join(repo, 'app'), { recursive: true });
  await fs.mkdir(path.join(repo, 'desktop'), { recursive: true });
  await fs.mkdir(path.join(repo, 'android'), { recursive: true });
  const g = (...args) => execFileSync('git', ['-C', repo, ...args], { encoding: 'utf8', env: { ...process.env, GIT_AUTHOR_NAME: 't', GIT_AUTHOR_EMAIL: 't@t', GIT_COMMITTER_NAME: 't', GIT_COMMITTER_EMAIL: 't@t' } }).trim();
  g('init', '-q', '-b', 'main');
  const commit = async (file, text, subject) => {
    await fs.writeFile(path.join(repo, file), text);
    g('add', '-A');
    g('commit', '-q', '--no-gpg-sign', '-m', subject);
    return g('rev-parse', 'HEAD');
  };
  await commit('app/index.html', 'one', 'First build');
  await commit('app/updates-ui.js', '// the Updates group', 'Updates group');
  return { root, repo, profile, g, commit, done: () => fs.rm(root, { recursive: true, force: true }) };
}

test('up to date, and Checking holds at least 600 ms', async () => {
  const c = await checkout();
  try {
    const u = createUpdates({ repo: c.repo, userData: c.profile });
    const l = await u.launch();
    assert.equal(l.appDir, path.join(c.repo, 'app'));
    assert.equal(u.view().build, 2);
    assert.equal(u.view().auto, true, 'Update by itself is on by default');
    const t0 = Date.now();
    const p = u.check();
    assert.equal(u.view().checking, true);
    const v = await p;
    assert.ok(Date.now() - t0 >= CHECKING_MS - 5, 'Checking holds at least 600 ms');
    assert.equal(v.checking, false);
    assert.equal(v.ready, null);
    assert.equal(v.unreachable, false);
  } finally { await c.done(); }
});

test('update ready with What\'s new from what the app runs, three lines at most', async () => {
  const c = await checkout();
  try {
    const u = createUpdates({ repo: c.repo, userData: c.profile, sleep: async () => {} });
    await u.launch();
    await c.commit('android/x.kt', 'a', 'Phone only change');
    assert.equal((await u.check()).ready, null, 'a phone only change is no desktop update');
    await c.commit('app/a.js', 'a', 'Crossfades follow the beat');
    await c.commit('desktop/b.js', 'b', 'One Updates group');
    await c.commit('app/c.js', 'c', 'Search finds live versions');
    await c.commit('app/d.js', 'd', 'A fourth');
    const v = await u.check();
    assert.equal(v.ready.build, 7);
    assert.deepEqual(v.ready.notes, ['A fourth', 'Search finds live versions', 'One Updates group']);
    assert.equal(v.ready.clean, true);
    // New release notes since the running build: their words, not the commits'.
    await fs.mkdir(path.join(c.repo, 'release'), { recursive: true });
    await c.commit('release/whatsnew.json', JSON.stringify({ version: '0.8.0', new: [{ title: 'Covers you can hold' }, { title: 'The equalizer is a curve' }] }), 'Release notes');
    await c.commit('app/e.js', 'e', 'Commit words');
    assert.deepEqual((await u.check()).ready.notes, ['Covers you can hold', 'The equalizer is a curve']);
    // A half written change in app/: not whole, so it never restarts by itself.
    await fs.writeFile(path.join(c.repo, 'app', 'a.js'), 'half');
    assert.equal((await u.check()).ready.clean, false);
  } finally { await c.done(); }
});

test('without a checkout the check says it cannot reach updates', async () => {
  const root = await fs.mkdtemp(path.join(tmpRoot, 'still-updates-'));
  try {
    const u = createUpdates({ repo: path.join(root, 'nothing'), userData: path.join(root, 'p'), sleep: async () => {} });
    const l = await u.launch();
    assert.equal(l.source, false);
    assert.equal((await u.check()).unreachable, true);
  } finally { await fs.rm(root, { recursive: true, force: true }); }
});

test('the rule for updating by itself', () => {
  const quiet = { auto: true, ready: true, clean: true, hidden: true, playing: false, quietMs: QUIET_MS };
  assert.equal(mayApply(quiet), true);
  assert.equal(mayApply({ ...quiet, hidden: false }), false, 'never while the window is in use');
  assert.equal(mayApply({ ...quiet, playing: true }), false, 'never mid playback');
  assert.equal(mayApply({ ...quiet, quietMs: QUIET_MS - 1 }), false, 'only after a quiet while');
  assert.equal(mayApply({ ...quiet, clean: false }), false, 'never onto half written code');
  assert.equal(mayApply({ ...quiet, auto: false }), false);
  assert.equal(mayApply({ ...quiet, ready: false }), false);
});

test('notes drop merges and shorten long lines', () => {
  assert.deepEqual(notesFrom('Merge branch \'x\'\nReal one\n\nMerge main into y\nTwo'), ['Real one', 'Two']);
  assert.equal(notesFrom('x'.repeat(200))[0].length, 120);
});

test('the previous build is kept, going back loads it verified, and back to the newest', async () => {
  const c = await checkout();
  try {
    const first = c.g('rev-parse', 'HEAD');
    let u = createUpdates({ repo: c.repo, userData: c.profile, sleep: async () => {} });
    await u.launch();
    assert.equal(u.view().previous, null);
    await c.commit('app/index.html', 'two', 'Second build');
    // The app starts again on the newest: the build that ran before is the previous one.
    u = createUpdates({ repo: c.repo, userData: c.profile, sleep: async () => {} });
    await u.launch();
    assert.equal(u.view().build, 3);
    assert.equal(u.view().previous.build, 2);
    await u.goBack();
    u = createUpdates({ repo: c.repo, userData: c.profile, sleep: async () => {} });
    const l = await u.launch();
    assert.equal(l.pinned, true);
    assert.equal(await fs.readFile(path.join(l.appDir, 'index.html'), 'utf8'), 'one');
    assert.ok(l.appDir.includes(first));
    let v = await u.check();
    assert.equal(v.build, 2);
    assert.equal(v.pinned, true);
    assert.equal(v.ready.build, 3, 'the newest is offered again');
    // A kept copy that changed is never loaded.
    await fs.writeFile(path.join(l.appDir, 'index.html'), 'tampered');
    u = createUpdates({ repo: c.repo, userData: c.profile, sleep: async () => {} });
    const again = await u.launch();
    assert.equal(again.pinned, false);
    assert.equal(again.appDir, path.join(c.repo, 'app'));
    // Back to the newest.
    await u.toNewest();
    v = await u.check();
    assert.equal(v.build, 3);
    assert.equal(v.ready, null);
    // --newest leaves a kept build without any window.
    await u.goBack();
    u = createUpdates({ repo: c.repo, userData: c.profile, sleep: async () => {} });
    assert.equal((await u.launch({ newest: true })).pinned, false);
  } finally { await c.done(); }
});

test('going back waits for the next start: the running build stays, nothing restarts by itself, and Undo leaves no trace', async () => {
  const c = await checkout();
  try {
    let u = createUpdates({ repo: c.repo, userData: c.profile, sleep: async () => {} });
    await u.launch();
    await c.commit('app/index.html', 'two', 'Second build');
    u = createUpdates({ repo: c.repo, userData: c.profile, sleep: async () => {} });
    await u.launch();
    let v = await u.goBack();
    assert.ok(v.goingBack);
    assert.equal(v.pinned, false);
    assert.equal(v.build, 3, 'the build that runs is still the newest');
    // A newer build meanwhile: seen from the build that runs, and Undo has it on offer as before.
    await c.commit('app/index.html', 'three', 'Third build');
    v = await u.check();
    assert.equal(v.ready.build, 4);
    assert.ok(v.goingBack);
    v = await u.toNewest();
    assert.equal(v.goingBack, null);
    assert.equal(v.previous.build, 2, 'and it can be gone back to again');
    u = createUpdates({ repo: c.repo, userData: c.profile, sleep: async () => {} });
    assert.equal((await u.launch()).pinned, false);
  } finally { await c.done(); }
  // main.js: going back pins and tells the page, only the newest starts the app again; quietly() leaves both alone.
  const main = await fs.readFile(new URL('../main.js', import.meta.url), 'utf8');
  const on = (name) => main.match(new RegExp(`ipcMain\\.handle\\('upd:${name}'.*`))[0];
  assert.doesNotMatch(on('back'), /restart/);
  assert.doesNotMatch(on('stay'), /restart/);
  assert.match(on('newest'), /restart\(\)/);
  assert.match(main, /!v\.pinned && !v\.goingBack && mayApply\(/);
});

test('a build without the Updates group is never offered to go back to', async () => {
  const c = await checkout();
  try {
    c.g('rm', '-q', 'app/updates-ui.js'); c.g('commit', '-q', '--no-gpg-sign', '-m', 'Before the Updates group');
    let u = createUpdates({ repo: c.repo, userData: c.profile, sleep: async () => {} });
    await u.launch();
    await c.commit('app/updates-ui.js', '// back', 'Updates group again');
    u = createUpdates({ repo: c.repo, userData: c.profile, sleep: async () => {} });
    await u.launch();
    assert.equal(u.view().previous, null);
  } finally { await c.done(); }
});

test('Update ready for Still Manager: versions with builds, written to a temp state folder', async () => {
  const c = await checkout();
  try {
    await c.commit('still-app.json', JSON.stringify({ id: 'still-music', version: '0.9.24' }), 'Version');
    const u = createUpdates({ repo: c.repo, userData: c.profile, sleep: async () => {} });
    await u.launch();
    assert.deepEqual(await u.versions(), { version: '0.9.24+3', ready: undefined }, 'no check yet');
    await u.check();
    assert.deepEqual(await u.versions(), { version: '0.9.24+3', ready: null });
    await c.commit('still-app.json', JSON.stringify({ id: 'still-music', version: '0.9.25' }), 'Version');
    await c.commit('app/index.html', 'two', 'Second build');
    await u.check();
    const v = await u.versions();
    assert.deepEqual(v, { version: '0.9.24+3', ready: '0.9.25+5' });
    // On screen one number, the version; the build stays with Still Manager.
    assert.equal(u.view().version, '0.9.24');
    assert.equal(u.view().ready.version, '0.9.25');
    const { noteCheck, readUpdateState } = await import('../../app/vendor/still/updates/state.mjs');
    const env = { XDG_STATE_HOME: path.join(c.root, 'state'), HOME: c.root };
    noteCheck('still-music', v.version, v.ready, { env });
    assert.equal(readUpdateState('still-music', { env }).ready, '0.9.25+5');
  } finally { await c.done(); }
});
