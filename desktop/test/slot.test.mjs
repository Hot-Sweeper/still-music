// Pack modules in the real app (still-ecosystem plans/PACK-FORMAT.md, Modules): the section tabs, the
// player bar, the full player, the now playing panel and the library's head are slots
// (contracts/slots.json, app/slots.js); the tabs stand for all of them here. The kit's slot check (scripts/still/
// slot-check.mjs) starts Still Music headless with temp folders and the ecosystem's Strip pack: the
// guard is declared, Cancel in the review sheet keeps the app's own bar, a module that throws gives
// way to it, Turn on shows the module, and without the guard the own bar comes back.
// Electron: $STILL_ELECTRON, else this app's own. STILL_SLOT_SHOT=<png> keeps a screenshot.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.join(here, '../..');
const app = fs.readFileSync(path.join(root, 'app/app.js'), 'utf8');
const electron = process.env.STILL_ELECTRON || path.join(here, '../node_modules/electron/dist/electron');
const eco = process.env.STILL_ECOSYSTEM || process.env.STILL_ECOSYSTEM_DIR || path.join(os.homedir(), 'Projects/still-ecosystem');
const strip = path.join(eco, 'ui/packs/fixtures/modules');

test('every slot of the contract stands around a part of the app, with its state and actions, and the guard is installed', () => {
  const slots = JSON.parse(fs.readFileSync(path.join(root, 'contracts/slots.json'), 'utf8')).slots;
  assert.deepEqual(slots.map((s) => s.id), ['tabs', 'player', 'full', 'panel', 'library'].map((x) => `still-music.${x}`));
  for (const s of slots) {
    assert.match(app, new RegExp(`SLOTS\\.set\\('${s.id}', `), s.id);
    // Every action the contract offers is done: named in the app's actions for that slot.
    const does = app.match(new RegExp(`'${s.id}': \\{ (.*) \\},`))[1] + (/nowActions/.test(app.match(new RegExp(`'${s.id}': \\{ (.*) \\},`))[1]) ? app.match(/const nowActions = \{([\s\S]*?)\n\};/)[1] : '');
    for (const a of Object.keys(s.actions)) assert.match(does, new RegExp(`\\b${a}\\b`), `${s.id} ${a}`);
  }
  assert.match(app, /window\.stillPacks = PK\.packs;/);
  assert.match(fs.readFileSync(path.join(root, 'desktop/main.js'), 'utf8'), /guardApp\(app, \{ requests: true \}\);/);
});

test('in the app: the module shows only after Turn on, and the own bar on refusal, throw or no guard', {
  skip: !fs.existsSync(electron) ? 'no Electron here' : !fs.existsSync(strip) ? 'no still-ecosystem beside this app' : false,
}, (t) => {
  const args = [path.join(root, 'scripts/still/slot-check.mjs'), '--slot', 'still-music.tabs', '--pack', strip, '--size', '600x900',
    '--before-shot', "for (const b of document.querySelectorAll('.st-whatsnew, .st-sheet, .st-scrim')) b.remove();",
    ...(process.env.STILL_SLOT_SHOT ? ['--shot', process.env.STILL_SLOT_SHOT] : []),
    '--', electron, '--ozone-platform=headless', '--disable-gpu', '--remote-debugging-port={port}', path.join(root, 'desktop')];
  const run = spawnSync(process.execPath, args, { encoding: 'utf8', timeout: 150000, cwd: root });
  const line = (run.stdout || '').split('\n').find((l) => l.startsWith('RESULT '));
  assert.ok(line, `no result: ${(run.stderr || '').slice(-600)}`);
  const r = JSON.parse(line.slice(7));
  if (/the app quit \(null\)|no page/.test(r.error || '') && !process.env.STILL_ELECTRON) {
    // This Electron does not start headless on this machine; STILL_ELECTRON names one that does.
    t.skip(`this Electron does not start headless here (${r.error}); set STILL_ELECTRON`);
    return;
  }
  assert.equal(r.error, undefined, r.log);
  const s = r.steps;
  assert.equal(s.guard.guard.host, 'electron');
  assert.deepEqual([s.refused.mode, s.refused.frames, s.refused.approved], ['default', 0, false]);
  assert.deepEqual([s.throws.mode, s.throws.frames], ['default', 0]);
  assert.match(s.throws.notes.join(), /breaks on purpose/);
  assert.deepEqual([s.approved.mode, s.approved.frames, s.approved.approved], ['module', 1, true]);
  assert.equal(s.refused.seesShown, true, `the sheet says what the slot shows: ${JSON.stringify(s.refused.sees)}`);
  assert.equal(s.approved.file, true, `the approval is in packs/approvals.json: ${JSON.stringify(s.approved.fileSaw)}`);
  assert.deepEqual([s.unguarded.without.mode, s.unguarded.without.frames, s.unguarded.back], ['default', 0, 'module']);
  assert.equal(r.ok, true);
});
