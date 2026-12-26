// Updates of the installed app (desktop/release-updates.js), with a stand-in for electron-updater.
import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { createRequire } from 'node:module';
const { createReleaseUpdates, linesOf, EVERY_MS } = createRequire(import.meta.url)('../release-updates.js');

async function setup(t, { offered = '1.1.0', fail = false, breaks = false } = {}) {
  const userData = await fs.mkdtemp(path.join(os.tmpdir(), 'still-release-updates-'));
  t.after(() => fs.rm(userData, { recursive: true, force: true }));
  const calls = { checks: 0, installs: 0 }, seen = [];
  let clock = 1e12;
  const updater = Object.assign(new EventEmitter(), {
    async checkForUpdates() { calls.checks++; if (fail) throw new Error('offline'); return { isUpdateAvailable: offered !== '1.0.0', updateInfo: { version: offered, releaseNotes: '<h2>New</h2><p>One</p><p>Two</p><p>Three</p>' } }; },
    async downloadUpdate() { updater.emit('download-progress', { percent: 50 }); if (breaks) throw new Error('sha512 mismatch'); },
    quitAndInstall() { calls.installs++; },
  });
  const u = createReleaseUpdates({ version: '1.0.0', appDir: '/app', userData, updater, onChange: (v) => seen.push(v), now: () => clock });
  await u.launch();
  return { u, updater, calls, seen, userData, later: (ms) => { clock += ms; } };
}
const settled = () => new Promise((r) => setTimeout(r, 20));

test('a newer release is downloaded, then ready; restarting installs it', async (t) => {
  const { u, calls, seen } = await setup(t);
  assert.equal(u.install(), false);
  await u.check();
  await settled();
  assert.ok(seen.some((v) => v.progress === 0.5 && v.ready?.version === '1.1.0'));
  const v = u.view();
  assert.deepEqual([v.ready.version, v.ready.clean, v.ready.notes, v.progress], ['1.1.0', true, ['New', 'One', 'Two'], undefined]);
  assert.equal(u.install(), true);
  assert.equal(calls.installs, 1);
});

test('the newest version says so, and offline or a broken download never looks ready', async (t) => {
  const same = await setup(t, { offered: '1.0.0' });
  assert.deepEqual([(await same.u.check()).checked, same.u.view().ready], [true, null]);
  const away = await setup(t, { fail: true });
  assert.deepEqual([(await away.u.check()).unreachable, away.u.view().checked], [true, false]);
  const broken = await setup(t, { breaks: true });
  await broken.u.check();
  await settled();
  assert.deepEqual([broken.u.view().ready, broken.u.view().unreachable, broken.u.install()], [null, true, false]);
});

test('a copy that cannot update itself never says it is up to date', async (t) => {
  const { u, updater } = await setup(t);
  updater.checkForUpdates = async () => null;
  const v = await u.check();
  assert.deepEqual([v.checked, v.unreachable, v.ready], [false, true, null]);
});

test('by itself it looks every six hours, and never while switched off', async (t) => {
  const { u, updater, calls, later, userData } = await setup(t, { offered: '1.0.0' });
  await u.check({ hold: false });
  await u.check({ hold: false });
  assert.equal(calls.checks, 1);
  later(EVERY_MS);
  await u.check({ hold: false });
  assert.equal(calls.checks, 2);
  await u.setAuto(false);
  later(EVERY_MS);
  await u.check({ hold: false });
  assert.equal(calls.checks, 2);
  assert.equal(updater.autoInstallOnAppQuit, false);
  assert.equal(JSON.parse(await fs.readFile(path.join(userData, 'release-updates.json'), 'utf8')).auto, false);
  await u.check();
  assert.equal(calls.checks, 3);
});

test("notes are plain short lines", () => {
  assert.deepEqual(linesOf('## New\n- **One** thing\n\n* Two'), ['New', 'One thing', 'Two']);
  // GitHub's HTML: a bold title stays with its words.
  assert.deepEqual(linesOf('<ul>\n<li><strong>One</strong>: thing</li>\n<li>Two</li>\n</ul>'), ['One: thing', 'Two']);
});
