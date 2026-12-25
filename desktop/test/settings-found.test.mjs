// The gear stays in sight until Settings were opened once on this device (app/settings-found.js):
// a fresh profile keeps it through restarts, opening Settings ends it, and anybody who used the
// app before this rule sees no change.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { settingsSeen, markSettingsSeen, usedBefore, SEEN_KEY } from '../../app/settings-found.js';

/** A Storage like the window's localStorage. */
function storage(init = {}) {
  const m = new Map(Object.entries(init));
  return {
    get length() { return m.size; },
    key: (i) => [...m.keys()][i] ?? null,
    getItem: (k) => (m.has(k) ? m.get(k) : null),
    setItem: (k, v) => { m.set(k, String(v)); },
    removeItem: (k) => { m.delete(k); },
    map: m,
  };
}

test('a fresh profile: the gear stays, also after a restart that kept other things meanwhile', () => {
  const s = storage();
  assert.equal(settingsSeen(s), false);
  assert.equal(s.getItem(SEEN_KEY), 'false', 'decided once, kept explicitly');
  // The first start keeps its settings, What's new and theme; the next start still shows the gear.
  s.setItem('still-music-whatsnew', '"0.9.25"');
  s.setItem('still-music-volume', '0.6');
  s.setItem('still-theme', 'oled');
  assert.equal(settingsSeen(s), false);
});

test('opening Settings once: from then on as before, also after a restart', () => {
  const s = storage();
  assert.equal(settingsSeen(s), false);
  markSettingsSeen(s);
  assert.equal(settingsSeen(s), true);
  assert.equal(settingsSeen(s), true);
});

test('used before this rule: any setting, the theme, What\'s new or packs kept here count as found', () => {
  for (const k of ['still-music-volume', 'still-music-whatsnew', 'still-music-language', 'still-music-settings-moved',
    'still-music-packs', 'still-theme', 'still-whatsnew-still-music', 'still-packs-approvals']) {
    const s = storage({ [k]: '1' });
    assert.equal(settingsSeen(s), true, k);
    assert.equal(s.getItem(SEEN_KEY), 'true', `${k}: kept, so it stays found`);
  }
});

test('other origins\' or unrelated keys say nothing; the mark itself is no sign of use', () => {
  assert.equal(usedBefore(storage({ 'something-else': '1', 'still-browser-x': '1' })), false);
  assert.equal(usedBefore(storage({ [SEEN_KEY]: 'false' })), false);
});

test('storage that cannot be read: as before, the gear waits in the corner', () => {
  const broken = { get length() { throw new Error('denied'); }, key() { throw new Error('denied'); }, getItem() { throw new Error('denied'); }, setItem() { throw new Error('denied'); } };
  assert.equal(settingsSeen(broken), true);
  assert.doesNotThrow(() => markSettingsSeen(broken));
});

test('the page wires it: read before packs start, marked when Settings open, the gear kept in the CSS', () => {
  const js = fs.readFileSync(new URL('../../app/app.js', import.meta.url), 'utf8');
  const css = fs.readFileSync(new URL('../../app/app.css', import.meta.url), 'utf8');
  const read = js.indexOf('if (!settingsSeen())');
  assert.ok(read > 0, 'app.js reads it');
  assert.ok(read < js.indexOf('PK = await startPacks('), 'before the packs engine moves old settings');
  assert.match(js, /view === 'settings' && \$\('#app'\)\.classList\.contains\('gear-keep'\)\) \{ markSettingsSeen\(\);/);
  assert.match(css, /\.app\.gear-keep \.top \.top-controls > \.top-control\[data-cmd="settings"\] \{[^}]*opacity: 1;[^}]*pointer-events: auto;/);
});
