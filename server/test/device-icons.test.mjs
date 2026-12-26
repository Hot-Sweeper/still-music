// The icon picked for a device (app/device-icons.js): the home keeps it, the newest pick wins, every device hears.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { HOME, ICONS, iconDevices, iconKey, mergeIcons, pickedIcon } from '../../app/device-icons.js';
import { pairWith, startHome } from './home-fixture.mjs';

test('a device is the same one however its name is written, and never the home', () => {
  for (const n of ['space-station', 'Space Station', 'SPACE_STATION.local', ' space  station ']) assert.equal(iconKey(n), 'space station', n);
  assert.equal(iconKey('*home'), 'home');
  assert.notEqual(iconKey(HOME), HOME);
  assert.equal(iconKey(null), '');
});

test('the newest pick wins, and nothing odd gets in', () => {
  const have = { laptop: { icon: 'car', at: 100 } };
  assert.deepEqual(mergeIcons(have, { laptop: { icon: 'bike', at: 50 } }, 1000), []);
  assert.deepEqual(mergeIcons(have, { laptop: { icon: '', at: 200 }, [HOME]: { icon: 'castle', at: 5000 } }, 1000), ['laptop', HOME]);
  assert.deepEqual(have, { laptop: { icon: '', at: 200 }, [HOME]: { icon: 'castle', at: 1000 } });
  const odd = JSON.parse('{"__proto__":{"icon":"car","at":9},"Big Name":{"icon":"car","at":9},"a":{"icon":"<svg>","at":9},"b":{"icon":"car"},"c":null}');
  assert.deepEqual(mergeIcons(have, odd, 1000), []);
  assert.deepEqual(mergeIcons(have, 'x'), []);
  assert.deepEqual(mergeIcons(have, [1]), []);
});

test('an icon this app cannot draw is as if none was picked', () => {
  const icons = { laptop: { icon: 'rocket', at: 1 }, phone: { icon: '', at: 1 } };
  assert.equal(pickedIcon(icons, 'laptop', (i) => i === 'car'), '');
  assert.equal(pickedIcon(icons, 'laptop'), 'rocket');
  assert.equal(pickedIcon(icons, 'phone'), '');
  assert.equal(pickedIcon(icons, 'constructor'), '');
});

test('every icon to pick is in the app, with a word in both languages', () => {
  const page = fs.readFileSync(new URL('../../app/index.html', import.meta.url), 'utf8');
  for (const lang of ['en', 'de']) {
    const words = JSON.parse(fs.readFileSync(new URL(`../../strings/${lang}.json`, import.meta.url), 'utf8'));
    for (const id of ICONS) assert.ok(page.includes(`id="i-${id}"`) && words[`icons.${id}`], `${lang} ${id}`);
  }
});

test('each device is there once: the home, this one, the others by name', () => {
  const rows = iconDevices({ home: 'Attic', me: { id: 'me', name: 'Space Station' },
    paired: [{ device: 'space-station', you: true }, { device: 'Pixel 9', kind: 'phone' }, { device: 'Pixel 9' }, { device: 'Laptop' }],
    open: [{ id: 'me', name: 'Space Station' }, { id: 'p', name: 'Pixel 9', kind: 'phone', out: { kind: 'airpods' } }] });
  assert.deepEqual(rows.map((r) => [r.key, r.what]), [[HOME, 'home'], ['space station', 'this'], ['laptop', 'other'], ['pixel 9', 'other']]);
  assert.equal(rows[3].device.id, 'p');
});

test('a phone that connected by its model is known by its own name once it is open, a watch on its key is not it', { timeout: 60000 }, async (t) => {
  const home = await startHome(t);
  const phone = await pairWith(home.base, 'SM-S931B');
  const open = async (q) => { const stop = new AbortController(); const r = await fetch(`${home.base}/api/live?${new URLSearchParams(q)}`, { headers: phone.headers, signal: stop.signal }); assert.equal(r.status, 200); stop.abort(); };
  await open({ id: 'phone-one', name: 'Pocket', kind: 'phone' });
  await open({ id: 'watch-one', name: 'Still Watch · Remote', kind: 'watch' });
  const [d] = (await phone.ask('/api/devices')).devices;
  assert.deepEqual([d.device, d.name, d.kind], ['SM-S931B', 'Pocket', 'phone']);
});

test('a real home keeps the picks, tells the others, and still has them after a restart', { timeout: 60000 }, async (t) => {
  const home = await startHome(t);
  const a = await pairWith(home.base, 'desk'), b = await pairWith(home.base, 'Pixel 9');
  const before = await b.library();
  assert.deepEqual(before.icons, {});
  await a.ask('/api/changes', { icons: { [HOME]: { icon: 'castle', at: 10 }, 'pixel 9': { icon: 'star', at: 10 } } });
  const after = await b.library();
  assert.ok(after.rev > before.rev, 'a new revision, so the others fetch it');
  assert.deepEqual(after.icons, { [HOME]: { icon: 'castle', at: 10 }, 'pixel 9': { icon: 'star', at: 10 } });
  await b.ask('/api/changes', { icons: { [HOME]: { icon: 'car', at: 5 } } });
  assert.equal((await a.library()).rev, after.rev, 'an older pick changes nothing');
  await home.stop();
  const again = await startHome(t, null, { again: home.dir });
  const icons = await (await fetch(`${again.base}/api/library`, { headers: a.headers })).json().then((l) => l.icons);
  assert.deepEqual(icons, after.icons);
});
