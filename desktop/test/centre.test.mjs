import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { controlOffset, directionCue } from '../../app/centre.js';
import { electron, hold, place, sleep, start } from './window.mjs';
import { ICONS } from '../../app/vendor/still/icons/still-icons.js';
import { pixels, discInk, iconInkBoxes } from './centre-pixels.mjs';

test('paint origins share the layout grid, including negative positions and window zoom', () => {
  for (const zoom of [13 / 14, 1, 1.25, 1.5, 2]) for (const origin of [-3.6, 0, 266.03366, 274.02646]) {
    const delta = controlOffset(origin, zoom);
    assert.ok(Math.abs((origin + delta) * zoom - Math.round(origin * zoom)) < 1e-8);
    assert.ok(Math.abs(delta * zoom) <= .5);
  }
});

test('a quick repeated press replaces its cue and leaves no lasting animation', () => {
  const priorDocument = globalThis.document, priorStyle = globalThis.getComputedStyle;
  globalThis.document = { documentElement: {} };
  globalThis.getComputedStyle = () => ({ getPropertyValue: () => 'ease-out' });
  try {
    const made = [];
    const svg = { animate(frames, options) { const cue = { frames, options, cancelled: false, cancel() { this.cancelled = true; } }; made.push(cue); return cue; } };
    const box = { querySelector: () => svg, dataset: { cmd: 'prev' } };
    directionCue(box); directionCue(box);
    assert.ok(made[0].cancelled);
    assert.equal(made[1].options.duration, 240);
    assert.equal(made[1].frames[1].translate, '-1.5px 0px');
    made[1].onfinish(); assert.ok(made[1].cancelled);
    directionCue(box, true); assert.equal(made.length, 2);
  } finally { globalThis.document = priorDocument; globalThis.getComputedStyle = priorStyle; }
});

test('real discs and ink stay concentric at normal and fractional scale, including held transport', { skip: !electron && 'no Electron', timeout: process.env.STILL_CENTRE_ALL ? 80000 : 40000 }, async (t) => {
  const dir = await place(t), files = [];
  for (let i = 0; i < 4; i++) {
    const file = path.join(dir, `Song ${i}.mp3`);
    const made = spawnSync('ffmpeg', ['-v', 'error', '-f', 'lavfi', '-i', 'anullsrc', '-t', '1', '-metadata', `title=Song ${i}`, '-metadata', 'artist=Ann', '-metadata', 'album=One', file]);
    assert.equal(made.status, 0, made.stderr?.toString()); files.push(file);
  }
  const app = start(dir, { args: [...files, ...(process.env.STILL_CENTRE_NATIVE ? ['--force-device-scale-factor=1.5'] : [])] }); t.after(app.stop); await hold(app);
  await app.until('songs', () => document.querySelectorAll('#lib .li').length >= 3);
  const boxes = await app.run(iconInkBoxes, ICONS);
  for (const name of ['skip-next', 'skip-previous', 'queue', 'playlist', 'devices', 'chevrons-up-down', 'artist', 'folder', 'copy', 'lock', 'calendar', 'earbuds', 'headphones-wired', 'car']) {
    const b = boxes.find((b) => b.name === name);
    assert.ok(b.offset.every((v) => Math.abs(v) <= .05), `${name}: ${b.offset}`);
  }
  if (process.env.STILL_CENTRE_SHOTS) fs.writeFileSync(path.join(process.env.STILL_CENTRE_SHOTS, 'icon-ink-boxes.json'), JSON.stringify(boxes, null, 2));
  await app.send('DOM.enable'); await app.send('CSS.enable');
  const settle = () => app.run(() => new Promise((r) => requestAnimationFrame(() => requestAnimationFrame(r))));
  const force = async (selector, pseudoClasses) => {
    const { root } = await app.send('DOM.getDocument');
    const { nodeId } = await app.send('DOM.querySelector', { nodeId: root.nodeId, selector });
    assert.ok(nodeId, selector); await app.send('CSS.forcePseudoState', { nodeId, forcedPseudoClasses: pseudoClasses });
  };
  const measurements = [];
  const check = async (selector, state, dpr) => {
    await force(selector, state === 'held' ? ['hover', 'active'] : state === 'hover' ? ['hover'] : state === 'focus' ? ['focus-visible'] : []);
    await sleep(300); await settle();
    const info = await app.run((selector) => {
      const b = document.querySelector(selector), r = b.getBoundingClientRect(), g = b.querySelector('svg').getBoundingClientRect();
      const fill = getComputedStyle(b).backgroundColor.match(/[\d.]+/g).map(Number);
      return { rect: { x: r.x, y: r.y, width: r.width, height: r.height }, viewport: innerWidth, glyph: { x: g.x, y: g.y, width: g.width, height: g.height }, dpr: devicePixelRatio,
        fill: fill.length === 4 ? Math.round(fill[0] * fill[3]) : fill[0], transform: getComputedStyle(b.querySelector('svg')).translate };
    }, selector);
    const shot = await app.send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: false });
    if (process.env.STILL_CENTRE_SHOTS) fs.writeFileSync(path.join(process.env.STILL_CENTRE_SHOTS, `${Math.round(info.viewport * 13 / 14)}-${dpr}-${selector.includes('sort') ? 'sort' : selector.includes('prev') ? 'previous' : 'next'}-${state}.png`), Buffer.from(shot.data, 'base64'));
    if (info.fill > 0) {
      const [disc, ink] = discInk(pixels(shot.data), info.rect, info.dpr, info.fill, !selector.includes('sort'), info.glyph);
      const delta = ink.map((v, k) => v - disc[k]);
      measurements.push({ selector, state, dpr, viewport: info.viewport, delta });
      assert.ok(delta.every((v) => Math.abs(v) <= .5), `${selector} ${state} at ${dpr}: ${delta.join(', ')} device px`);
    }
    if (state === 'held') assert.ok(info.transform === 'none' || /^0px(?: 0px)?$/.test(info.transform), info.transform);
    await force(selector, []);
  };
  for (const [width, dpr] of (process.env.STILL_CENTRE_NATIVE ? [[1280, 1.5]] : process.env.STILL_CENTRE_ALL ? [[1280, 1], [1280, 1.25], [1280, 1.5], [1280, 2], [1920, 1.5]] : [[1280, 1], [1280, 1.5]])) {
    await app.send('Emulation.setDeviceMetricsOverride', { width, height: 800, deviceScaleFactor: process.env.STILL_CENTRE_NATIVE ? 0 : dpr, mobile: false });
    await settle();
    for (const state of ['rest', 'hover', 'held', 'focus']) for (const selector of ['.lib-sort', '#player [data-cmd="prev"]', '#player [data-cmd="next"]']) await check(selector, state, dpr);
    if (process.env.STILL_CENTRE_ALL) {
      await app.run(() => { document.querySelector('#app').style.setProperty('--lib-w', '341.375px'); document.querySelector('#app').style.setProperty('--side-open-w', '333.375px'); });
      await settle(); await check('.lib-sort', 'rest', dpr);
      await app.run(() => { document.querySelector('#app').style.removeProperty('--lib-w'); document.querySelector('#app').style.removeProperty('--side-open-w'); });
      await settle();
    }
    await app.run(() => { location.hash = '#/songs'; });
    await app.until('four imported songs', () => document.querySelectorAll('.tr[data-id]').length === 4);
    await app.run(() => document.querySelector('.tr[data-id]').dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true })));
    await app.run(() => document.querySelector('[data-cmd="big"]').click());
    await app.until('full player', () => document.querySelector('#np').classList.contains('open'));
    await sleep(600);
    for (const state of ['rest', 'hover', 'held']) for (const selector of ['#np [data-cmd="prev"]', '#np [data-cmd="next"]']) await check(selector, state, dpr);
    await app.run(() => document.querySelector('[data-cmd="big-close"]').click()); await sleep(500);
    await app.run(() => document.querySelector('[data-cmd="panel-np"]').click()); await settle();
    await app.run(() => document.querySelector('.lib-sort').click()); await settle();
    assert.ok(await app.run(() => !document.querySelector('.menu').hidden));
    await app.send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Escape' });
    await app.send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Escape' });
    for (const route of ['#/songs', '#/liked', '#/albums', '#/artists', '#/wanted', '#/search', '#/settings', '#/']) {
      await app.run((route) => { location.hash = route; }, route); await settle();
      // A settled control's SVG origin must still be on the same grid after navigation.
      assert.ok(await app.run(() => [...document.querySelectorAll('[data-centred]')].every((b) => Number.isFinite(parseFloat(b.style.getPropertyValue('--centre-x'))))));
    }
  }
  await app.send('Emulation.setDeviceMetricsOverride', { width: 650, height: 900, deviceScaleFactor: 1.5, mobile: false });
  for (const route of ['#/library', '#/songs', '#/settings', '#/']) {
    await app.run((route) => { location.hash = route; }, route); await settle();
    assert.ok(await app.run(() => innerWidth < 760));
    await app.send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: false });
  }
  if (process.env.STILL_CENTRE_SHOTS) fs.writeFileSync(path.join(process.env.STILL_CENTRE_SHOTS, process.env.STILL_CENTRE_NATIVE ? 'measurements-native.json' : 'measurements.json'), JSON.stringify(measurements, null, 2));
});
