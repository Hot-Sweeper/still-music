import test from 'node:test';
import assert from 'node:assert/strict';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { electron, start, hold, place, sleep } from './window.mjs';

test('Home shelves keep real tiles, images, scroll and interrupted motion', { skip: !electron, timeout: 90000 }, async (t) => {
  const dir = await place(t), files = [];
  for (let i = 0; i < 9; i++) {
    const f = path.join(dir, `quiet-${i}.mp3`);
    const r = spawnSync('ffmpeg', ['-v', 'error', '-f', 'lavfi', '-i', 'anullsrc=r=44100:cl=mono', '-t', '30', '-metadata', `title=Quiet ${i}`, '-metadata', `artist=Artist ${i}`, '-metadata', `album=Album ${i}`, f]);
    assert.equal(r.status, 0); files.push(f);
  }
  const app = start(dir, { args: files }); t.after(app.stop);
  await hold(app);
  // The initial file handoff belongs to the first page: let it finish before reloading.
  await app.until('the imported songs', () => { location.hash = '#/songs'; return document.querySelectorAll('.tr[data-id]').length === 9; });
  await app.run(() => { localStorage.setItem('still-music-debug', 'true'); location.reload(); });
  await app.until('debug and songs', () => window.__S?.tracks.length === 9);
  await app.send('Emulation.setDeviceMetricsOverride', { width: 1920, height: 1000, deviceScaleFactor: 1, mobile: false });
  // The actual offscreen window models a visible page, without showing anything on the desktop.
  await app.run(() => {
    Object.defineProperty(document, 'hidden', { configurable: true, get: () => false });
    location.hash = '#/'; __S.history = __S.tracks.slice(0, 8).map(t => t.id); __render();
  });
  await sleep(700);
  const first = await app.run(() => {
    const shelf = document.querySelector('[data-key="shelf:recent"]');
    shelf.scrollIntoView({ block: 'center' });
    window.__tile = shelf.children[4]; window.__art = __tile.querySelector('.cover');
    __S.history = [__tile.dataset.song, ...__S.history.filter(id => id !== __tile.dataset.song)]; __render();
    return { same: shelf.firstElementChild === __tile, art: __tile.querySelector('.cover') === __art, animations: document.getAnimations().filter(a => a.id === 'shelf').length };
  });
  assert.equal(first.same, true); assert.equal(first.art, true); assert.ok(first.animations > 0);
  for (let i = 0; i < 5; i++) {
    await sleep(60);
    const jump = await app.run(() => {
      const shelf = __tile.parentElement;
      const before = new Map([...shelf.children].map(el => [el, el.getBoundingClientRect()]));
      const id = shelf.children[3].dataset.song;
      __S.history = [id, ...__S.history.filter(x => x !== id)]; __render();
      return Math.max(...[...shelf.children].filter(el => before.has(el) && !el.inert).map(el => {
        const a = before.get(el), b = el.getBoundingClientRect(); return Math.hypot(a.x - b.x, a.y - b.y);
      }));
    });
    assert.ok(jump < 2, `a quick change jumped ${jump}px`);
  }
  await sleep(80);
  const jump = await app.run(() => {
    const shelf = __tile.parentElement, before = __tile.getBoundingClientRect();
    const id = shelf.children[3].dataset.song;
    __S.history = [id, ...__S.history.filter(x => x !== id)]; __render();
    const after = __tile.getBoundingClientRect();
    return Math.hypot(before.x - after.x, before.y - after.y);
  });
  assert.ok(jump < 2, `interruption jumped ${jump}px`);
  await sleep(700);
  assert.equal(await app.run(() => !!document.querySelector('[data-shelf-moving]')), false);
  const hidden = await app.run(() => {
    Object.defineProperty(document, 'hidden', { configurable: true, get: () => true });
    __S.history.reverse(); __render();
    return document.getAnimations().filter(a => a.id === 'shelf').length;
  });
  assert.equal(hidden, 0);
  await app.run(() => {
    Object.defineProperty(document, 'hidden', { configurable: true, get: () => false });
    __S.queue = []; __S.qi = 0; __S.ownQueued = false;
    window.__clicked = document.querySelector('[data-key="shelf:recent"]').children[4];
    __clicked.querySelector('.fab').click();
  });
  await app.until('an actual play click moves the same tile to the front', () => document.querySelector('[data-key="shelf:recent"]').firstElementChild === __clicked);
  await sleep(700);
  const corner = await app.run(() => {
    window.__hover = document.querySelector('[data-key="shelf:recent"]').children[2];
    const r = __hover.querySelector('.tile-cov').getBoundingClientRect();
    return { x: r.x, y: r.y, w: r.width, h: r.height, zoom: 1920 / innerWidth };
  });
  const pointer = (x, y) => app.send('Input.dispatchMouseEvent', { type: 'mouseMoved', x, y });
  await pointer(corner.x + 12, corner.y + 12);
  const delays = await app.run(() => {
    const delay = sel => __hover.querySelector(sel).getAnimations().find(a => a.transitionProperty === '--r')?.effect.getTiming().delay;
    return { play: delay('.fab'), gem: delay('.tlike') };
  });
  assert.ok(delays.gem < delays.play, `gem entry used fallback timing: ${JSON.stringify(delays)}`);
  await pointer(1, 1);
  await sleep(150);
  await pointer(corner.x + corner.w - 12, corner.y + corner.h - 12);
  const playFirst = await app.run(() => parseFloat(__hover.style.getPropertyValue('--play-wait')) < parseFloat(__hover.style.getPropertyValue('--gem-wait')));
  assert.equal(playFirst, true);
  await pointer(corner.x + 12, corner.y + 12);
  const waiting = await app.run(() => {
    const a = __hover.querySelector('.tlike').getAnimations().find(a => a.transitionProperty === '--r');
    return { wait: __hover.style.getPropertyValue('--gem-wait'), started: !a || a.currentTime >= a.effect.getTiming().delay };
  });
  assert.equal(waiting.wait, '0ms');
  assert.equal(waiting.started, true);
  await pointer(1, 1);
  await app.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: 'reduce' }] });
  const reduced = await app.run(() => {
    const id = __S.tracks.find(t => !__S.history.includes(t.id)).id;
    __S.history = [id, ...__S.history].slice(0, 8); __render();
    return document.querySelector('[data-key="shelf:recent"]').getAnimations({ subtree: true })
      .filter(a => a.id === 'shelf' || a.id === 'shelf-arrive')
      .map(a => ({ duration: a.effect.getTiming().duration, frames: a.effect.getKeyframes() }));
  });
  assert.ok(reduced.length > 0);
  assert.ok(reduced.every(a => a.duration === 150 && a.frames.every(f => !('transform' in f) && !('filter' in f))), 'reduced motion is a 150 ms fade only');
  await app.send('Emulation.setEmulatedMedia', { features: [] });
  await sleep(200);
  const collisions = await app.run(() => {
    const shelf = document.querySelector('[data-key="shelf:recent"]');
    const id = __S.history[4]; __S.history = [id, ...__S.history.filter(x => x !== id)]; __render();
    const animations = shelf.getAnimations({ subtree: true }).filter(a => ['shelf', 'shelf-words', 'shelf-arrive'].includes(a.id));
    animations.forEach(a => a.pause());
    const bad = [];
    for (let ms = 0; ms <= 660; ms += 20) {
      animations.forEach(a => { a.currentTime = ms; });
      const labels = [...shelf.children].filter(t => !t.inert && !t.classList.contains('swap-ghost')).flatMap(t => {
        return [...t.querySelectorAll(':scope > .t,:scope > .a')].filter(w => +getComputedStyle(w).opacity * +getComputedStyle(t).opacity > .01).map(w => {
          const range = document.createRange(); range.selectNodeContents(w);
          const r = range.getBoundingClientRect(), box = w.getBoundingClientRect();
          return { text: w.textContent, left: Math.max(r.left, box.left), right: Math.min(r.right, box.right), top: r.top, bottom: r.bottom };
        });
      });
      for (let a = 0; a < labels.length; a++) for (let b = a + 1; b < labels.length; b++) {
        const x = labels[a], y = labels[b];
        if (Math.min(x.right, y.right) - Math.max(x.left, y.left) > 1 && Math.min(x.bottom, y.bottom) - Math.max(x.top, y.top) > 1) bad.push({ ms, a: x.text, b: y.text });
      }
    }
    animations.forEach(a => { try { a.finish(); } catch {} });
    return bad;
  });
  assert.deepEqual(collisions, [], 'cover travel never writes one caption over another');



});
