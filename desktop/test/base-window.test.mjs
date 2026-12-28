// Base in a window nobody sees (window.mjs): the playing song's name has the room there is, and Home's whole
// pages stay light with a big library.
import './words-setup.mjs';
import test from 'node:test';
import assert from 'node:assert/strict';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { electron, hold, place, sleep, start } from './window.mjs';

const skip = !electron ? 'no Electron near' : spawnSync('ffmpeg', ['-version']).status !== 0 ? 'no ffmpeg here' : false;
const LONG = 'Ember 2 with a very long title that fits into no player bar at all';

test('Base: the player bar and Home\'s whole pages', { skip, timeout: 180000 }, async (t) => {
  const dir = await place(t);
  const files = ['Ember 1', LONG, 'Ember 3'].map((title, i) => {
    const file = path.join(dir, `${i}.mp3`);
    assert.equal(spawnSync('ffmpeg', ['-v', 'error', '-f', 'lavfi', '-i', 'sine=f=440:d=60', '-b:a', '64k', '-metadata', `title=${title}`, '-metadata', 'artist=Ann Lee', file]).status, 0);
    return file;
  });
  const app = start(dir, { args: files });
  t.after(app.stop);
  await hold(app);
  await app.until('the songs', () => { if (location.hash !== '#/songs') location.hash = '#/songs'; return document.querySelectorAll('.tr[data-id]').length === 3; });
  await app.run(() => { window.stillPacks.setOn('app.still.base', true); });
  await app.until('Base', () => document.querySelector('#app').dataset.layout === 'base');
  // The page is in German: its words are the longer ones. Drawn again with the layout kept.
  await app.run(() => { localStorage.setItem('still-music-language', 'de'); location.reload(); });
  await sleep(1000);
  await app.until('Base in German', () => document.querySelector('#app')?.dataset.layout === 'base' && document.documentElement.lang === 'de' && document.querySelectorAll('.tr[data-id]').length === 3);
  const play = async (title) => {
    await app.run((title) => {
      const row = [...document.querySelectorAll('.tr[data-id]')].find((r) => r.querySelector('.t').textContent === title);
      row.focus();
      row.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    }, title);
    // Songs opened from outside stand in the queue: it asks what becomes of them.
    await sleep(300);
    await app.run(() => { [...document.querySelectorAll('.menu:not([hidden]) button')].find((b) => /leeren/.test(b.textContent))?.click(); });
    await app.until(title, (title) => document.querySelector('#pTitle').textContent.includes(title), title);
  };
  const bar = async (width) => {
    await app.send('Emulation.setDeviceMetricsOverride', { width, height: 800, deviceScaleFactor: 1, mobile: false });
    await sleep(300);
    return app.run(() => {
      const box = (s) => document.querySelector(s).getBoundingClientRect(), title = document.querySelector('#pTitle .mq-w') || document.querySelector('#pTitle');
      return { room: title.clientWidth, needs: title.scrollWidth, song: box('.p-now').right, mid: box('.p-mid').left, midEnd: box('.p-mid').right, right: box('.p-right').left, cut: document.querySelector('.p-right').scrollWidth - document.querySelector('.p-right').clientWidth };
    });
  };
  await t.test('a short name is never cut, a long one has the room up to the seek bar', async () => {
    for (const [title, widths] of [['Ember 1', [[1440, 0], [1280, 0], [1100, 0], [1000, 0], [760, 0]]], [LONG, [[1440, 260], [1280, 220], [1100, 170], [1000, 150], [760, 90]]]]) {
      await play(title);
      for (const [width, room] of widths) {
        const b = await bar(width), say = `${title.slice(0, 7)} at ${width}: ${JSON.stringify(b)}`;
        if (room) assert.ok(b.room >= room, say); else assert.ok(b.needs <= b.room, say);
        assert.ok(b.song <= b.mid + 1 && b.midEnd <= b.right + 1 && b.cut <= 1, say);
      }
    }
    await app.send('Emulation.clearDeviceMetricsOverride');
  });

  // December 2026: taking a like back threw halfway, and the row stayed on Liked songs.
  await t.test('a like taken back takes its row off Liked songs', async () => {
    const press = () => app.run(() => { document.querySelector('.p-now .like').click(); return true; });
    await press();
    await app.run(() => { location.hash = '#/liked'; });
    await app.until('the liked song', () => document.querySelectorAll('#view .tr[data-id]').length === 1);
    await press();
    await app.until('the row gone', () => !document.querySelector('#view .tr[data-id]'));
    assert.deepEqual(app.errors.filter((e) => /TypeError/.test(e)), []);
    await app.run(() => { location.hash = '#/'; });
  });

  await t.test('every button of the player bar says what it is', async () => {
    assert.deepEqual(await app.run(() => [...document.querySelectorAll('.player button')].filter((b) => !b.getAttribute('aria-label') && !b.textContent.trim()).map((b) => b.id || b.className)), []);
  });

  await t.test('a shortcut\'s name stays readable beside the open panel', async () => {
    await app.run(() => { location.hash = '#/'; });
    await app.until('the shortcuts', () => document.querySelectorAll('.quick').length >= 2);
    for (const width of [1440, 760]) {
      await app.send('Emulation.setDeviceMetricsOverride', { width, height: 800, deviceScaleFactor: 1, mobile: false });
      await sleep(300);
      const rooms = await app.run(() => [...document.querySelectorAll('.quick .t')].map((n) => n.clientWidth));
      assert.ok(rooms.length >= 2 && rooms.every((w) => w >= 60), `${width}: ${rooms}`);
    }
    await app.send('Emulation.clearDeviceMetricsOverride');
  });

  await t.test('back at a spot down a list, the table\'s head covers the rows under it', async () => {
    await app.send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 300, deviceScaleFactor: 1, mobile: false });
    await app.run(() => { location.hash = '#/songs'; });
    await app.until('scrolled, the head at the top', () => { const v = document.querySelector('#view'); v.scrollTop = v.scrollHeight - v.clientHeight - 30; return v.scrollTop > 0 && document.querySelector('.thead.stuck'); });
    await app.run(() => { location.hash = '#/'; });
    await app.until('Home', () => document.querySelector('.quick'));
    await app.run(() => { location.hash = '#/songs'; });
    await app.until('the songs again', () => document.querySelector('.thead') && document.querySelector('#view').scrollTop > 0);
    await app.until('the head is solid', () => document.querySelector('.thead.stuck'));
    await app.send('Emulation.clearDeviceMetricsOverride');
  });

  await t.test('a whole page of songs names them once, not in every tile, and plays on from the one pressed', async () => {
    await app.run(() => { location.hash = '#/home/added'; });
    await app.until('the tiles', () => document.querySelectorAll('.shelf.whole .tile').length === 3);
    const plays = await app.run(() => [...document.querySelectorAll('.shelf.whole [data-play]')].map((b) => JSON.parse(b.dataset.play)));
    assert.deepEqual(plays.map((p) => [p.ids, p.start]), [[undefined, 0], [undefined, 1], [undefined, 2]]);
    const [name, ids] = await app.run(() => {
      const tile = document.querySelectorAll('.shelf.whole .tile')[1], ids = tile.parentElement.dataset.ids.split(',');
      const was = tile.querySelector('.t').textContent;
      tile.querySelector('[data-play]').click();
      return [was, ids];
    });
    assert.equal(new Set(ids).size, 3);
    await app.until('it plays', (name) => document.querySelector('#pTitle').textContent.includes(name), name);
  });
  assert.deepEqual(app.errors, []);
});
