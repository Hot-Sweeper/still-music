import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

// Without a graphics card (and on some X11 setups) Electron never sends ready-to-show:
// the window stayed hidden and the app seemed not to start at all. It now also shows
// shortly after its page loaded, once, never white (its background is the saved canvas).
const main = readFileSync(new URL('../main.js', import.meta.url), 'utf8');

test('the window shows after its page loaded, not only on ready-to-show', () => {
  assert.match(main, /win\.once\('ready-to-show', reveal\)/);
  assert.match(main, /win\.webContents\.once\('did-finish-load', \(\) => setTimeout\(reveal, REVEAL_AFTER_LOAD_MS\)\)/);
  const ms = Number(main.match(/const REVEAL_AFTER_LOAD_MS = (\d+);/)?.[1]);
  assert.ok(ms > 0 && ms <= 1000, `shows within a second of loading, not ${ms} ms`);
});

test('it shows once, and a quiet start still comes back put away', () => {
  const body = main.slice(main.indexOf('const reveal = () =>'), main.indexOf("win.once('ready-to-show', reveal)"));
  assert.match(body, /if \(revealed \|\| win\.isDestroyed\(\)\) return;/);
  assert.match(body, /if \(!quietStart\) return kept\.show\(win\);\s*win\.showInactive\(\);\s*win\.minimize\(\);/);
  assert.match(body, /win\.once\('focus', \(\) => kept\.show\(win\)\)/, 'and maximized again once somebody looks');
  const create = main.slice(main.indexOf('function createWindow()'), main.indexOf('const fromEvent ='));
  assert.equal((create.match(/win\.show\(\)/g) || []).length, 0, 'only reveal shows the main window');
});

test('the window is never white before the page paints: its background is the saved canvas', () => {
  assert.match(main, /backgroundColor: Shell\.canvas\(savedTheme\(\)\)/);
  assert.match(main, /show: false/);
  assert.match(main, /Shell\.keepWindow\(\{ width: 1320, height: 860, minWidth: 380, minHeight: 560 \}\);\s*const win = new BrowserWindow\(\{\s*\.\.\.kept\.options/, 'as big as it was left');
});
