import test from 'node:test';
import assert from 'node:assert/strict';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { electron, hold, place, sleep, start } from './window.mjs';

// The actual long-list window, with the same callback timing used by the manual cost probe.
test('alignment leaves playback and row hover alone, and a full pass ignores 2,000 rows', { skip: !electron && 'no Electron', timeout: 40000 }, async t => {
  const dir = await place(t), song = path.join(dir, 'Silent.mp3');
  const made = spawnSync('ffmpeg', ['-v','error','-f','lavfi','-i','anullsrc','-t','300','-b:a','32k','-metadata','title=Silent','-metadata','artist=Ann',song]);
  assert.equal(made.status, 0, made.stderr?.toString());
  const app = start(dir, { args: [song] }); t.after(app.stop); await hold(app);
  await app.until('the song', () => document.title.startsWith('Silent'));
  await app.run(() => { localStorage.setItem('still-music-debug', 'true'); location.reload(); });
  await app.until('debug library', () => window.__S?.tracks.length >= 1);
  await app.run(() => {
    const base = __S.tracks[0];
    for (let i = 0; i < 2000; i++) {
      const song = { ...base, id: 'centre-cost-' + i, title: 'Song ' + i, artist: 'Artist ' + i % 90, album: 'Album ' + i % 200, cover: null, added: Date.now() - i * 1e6 };
      __S.every.push(song); __S.tracks.push(song); __S.byId.set(song.id, song);
    }
    const data = window.__centreCost = { times: [], rowStyles: 0 };
    const raf = requestAnimationFrame.bind(window), style = getComputedStyle.bind(window);
    let measuring = false;
    window.getComputedStyle = (el, ...args) => { if (measuring) {
      const row = el.closest('.tr,.li,.mrow,.mrow-w');
      if (row && !row.matches('.li[href="#/liked"],.li[href="#/songs"],.li[href="#/wanted"],.li-add')) data.rowStyles++;
    } return style(el, ...args); };
    window.requestAnimationFrame = fn => raf(time => {
      if (fn.name !== 'measure') return fn(time);
      const start = performance.now(); measuring = true;
      try { return fn(time); } finally { measuring = false; data.times.push(performance.now() - start); }
    });
  });
  const clear = () => app.run(() => { __centreCost.times.length = 0; __centreCost.rowStyles = 0; });
  const result = () => app.run(() => ({ times: [...__centreCost.times], rowStyles: __centreCost.rowStyles }));
  const settle = () => app.run(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(() => requestAnimationFrame(resolve)))));
  for (const route of ['#/songs', '#/']) {
    await clear();
    await app.run(route => { location.hash = route; }, route);
    await sleep(2200); await settle();
    const page = await result();
    assert.equal(page.rowStyles, 0, 'page changes never read repeated row styles');
    assert.ok(page.times.every(ms => ms < 12), `${route}: page-change passes ${page.times.join(', ')} ms`);
    t.diagnostic(`${route} page-change passes: ${page.times.join(', ')} ms`);
    if (route === '#/songs') assert.equal(await app.run(() => document.querySelectorAll('#view .tr').length), 2001);
    await app.run(() => { if (__deck().paused) document.querySelector('#player [data-cmd=play]').click(); });
    await sleep(500); await clear(); await sleep(3000);
    assert.deepEqual((await result()).times, [], `${route}: only playback must never align controls`);
    await clear();
    for (let i = 0; i < 20; i++) {
      await app.send('Input.dispatchMouseEvent', { type: 'mouseMoved', x: 400 + i * 8, y: 300 + i % 10 * 30 });
      await sleep(20);
    }
    await sleep(500);
    assert.deepEqual((await result()).times, [], `${route}: hover with no position change must never align controls`);
    if (route === '#/songs') {
      await app.send('DOM.enable'); await app.send('CSS.enable');
      const { root } = await app.send('DOM.getDocument');
      const { nodeId } = await app.send('DOM.querySelector', { nodeId: root.nodeId, selector: '#player [data-cmd="prev"]' });
      await clear();
      const disabled = await app.run(() => { const b = document.querySelector('#player [data-cmd="prev"]'); const was = b.disabled; b.disabled = false; return was; });
      await app.send('CSS.forcePseudoState', { nodeId, forcedPseudoClasses: ['hover','active'] });
      assert.ok(await app.run(() => {
        const b = document.querySelector('#player [data-cmd="prev"]');
        b.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, button: 0 }));
        return b.querySelector('svg').getAnimations().some(a => a.playState === 'running');
      }), 'the press cue really started');
      await sleep(400);
      await app.send('CSS.forcePseudoState', { nodeId, forcedPseudoClasses: [] });
      await sleep(400);
      assert.deepEqual((await result()).times, [], 'held press and its returning cue do not align unchanged controls');
      await app.run(disabled => { document.querySelector('#player [data-cmd="prev"]').disabled = disabled; }, disabled);
      await clear();
      await app.run(() => {
        const svg = document.querySelector('#player [data-cmd="shuffle"] svg');
        const paint = document.createElementNS(svg.namespaceURI, 'g'); svg.append(paint); paint.remove();
      });
      await settle();
      assert.deepEqual((await result()).times, [], 'changing glyph paths does not change the viewport or schedule alignment');
      const times = [];
      for (let i = 0; i < 3; i++) {
        await clear(); await app.run(() => dispatchEvent(new Event('resize'))); await settle();
        const sample = await result();
        assert.equal(sample.times.length, 1, 'one coalesced full pass for a resize');
        assert.equal(sample.rowStyles, 0, 'a full pass never reads the style of any repeated row');
        times.push(...sample.times);
      }
      // Production target is 4 ms. Allow a busy shared computer three times that budget.
      assert.ok(Math.max(...times) < 12, `full passes: ${times.join(', ')} ms`);
      t.diagnostic(`2,001 rows: full passes ${times.join(', ')} ms; playback, hover and press zero runs`);
    }
  }
});
