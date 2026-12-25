// The web app's switches are the shared one (ecosystem DESIGN.md, Switches you can grab). Settings' rows
// come from the kit whole; the plugins' rows (plugins.js) are markup of the app: they draw Still's
// .st-switch, app.js wires each knob to StillUI.grabSwitch, and plugins.js flips them on 'still-flip'
// (the click after a slide is swallowed, so that event is how a slide flips).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';

const read = (p) => fs.readFileSync(new URL(`../../app/${p}`, import.meta.url), 'utf8');

test('every switch row draws the shared switch, no local copy left', () => {
  const src = read('plugins.js');
  const rows = src.match(/role="switch"[^`]*?<\/button>/gs) || [];
  assert.ok(rows.length > 0, 'plugins.js has switch rows');
  for (const row of rows) assert.match(row, /<span class="st-switch" aria-hidden="true"><span class="st-switch-knob"><\/span><\/span><\/button>/, row.slice(0, 80));
  for (const file of ['app.js', 'updates-ui.js', 'settings-page.js']) assert.doesNotMatch(read(file), /role="switch"/, `${file} draws a switch of its own`);
  assert.doesNotMatch(read('app.css'), /\.set-(row|switch|knob|copy)\b/);
});

test('each knob is wired to StillUI.grabSwitch and a slide flips through the row owner', () => {
  const app = read('app.js');
  assert.match(app, /window\.StillUI\.grabSwitch\(sw, \{/);
  assert.match(app, /'\.plug-section \[role=switch\] > \.st-switch'/);
  assert.match(app, /new CustomEvent\('still-flip', \{ bubbles: true \}\)/);
  assert.match(read('plugins.js'), /document\.addEventListener\('still-flip', onAct\)/);
  // The app's haptics setting reaches the shared library's tick too.
  assert.match(app, /window\.StillUI\?\.setHaptics\(store\.get\('haptics', true\)\)/);
});

test('the vendored library has grabSwitch and the grab styles', () => {
  const window = {};
  vm.runInNewContext(read('vendor/still/still-ui.global.js'), { window, globalThis: window, console });
  assert.equal(typeof window.StillUI.grabSwitch, 'function');
  assert.equal(typeof window.StillUI.switchRow, 'function');
  const css = read('vendor/still/still-ui.css');
  assert.match(css, /\.st-switch\.st-held/);
  assert.match(css, /--st-grow: 6px/);
});
