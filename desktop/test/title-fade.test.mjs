import { test } from 'node:test';
import assert from 'node:assert/strict';
import { electron, place, start, hold } from './window.mjs';

test('player names keep their room and fade only when overflowing', { skip: !electron }, async (t) => {
  const dir = await place(t), app = start(dir);
  try {
    await hold(app);
    await app.until('marquee', () => !!document.querySelector('#pTitle'));
    await app.run(async () => {
      window.fadeLines = await import('./marquee.js');
      document.querySelector('.app').classList.add('has-song');
      document.querySelector('#pHit').hidden = false; // the bar at its fullest
    });
    for (const width of [760, 900, 1100, 1280, 1600, 1920, 2560]) {
      await app.send('Emulation.setDeviceMetricsOverride', { width, height: 800, deviceScaleFactor: 1.5, mobile: false });
      for (const player of ['bottom', 'top', 'floating']) {
        for (const panels of [true, false]) {
        const result = await app.run((player, panels) => {
          const shell = document.querySelector('.app');
          shell.dataset.libSide = panels ? 'left' : 'hidden';
          shell.classList.toggle('side-open', panels);
          document.querySelector('.app').dataset.player = player;
          document.querySelector('#pHit').hidden = false;
          const title = document.querySelector('#pTitle');
          fadeLines.setLine(title, 'A very long song title '.repeat(30));
          const long = { width: title.clientWidth, over: title.classList.contains('mq-over'), mask: getComputedStyle(title.firstElementChild).maskImage };
          // A replacement is measured in the same task, before the next paint.
          fadeLines.setLine(title, 'Hi');
          const short = title.classList.contains('mq-over');
          fadeLines.setLine(title, 'Another very long song '.repeat(30));
          return { ...long, short, changed: title.classList.contains('mq-over') };
        }, player, panels);
        assert.ok(result.width >= 140, `${width} ${player}: ${result.width}`);
        assert.ok(result.over && result.changed);
        assert.notEqual(result.mask, 'none');
        assert.equal(result.short, false);
      }
      }
    }
    await app.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: 'reduce' }] });
    const reduced = await app.run(() => {
      const title = document.querySelector('#pTitle');
      title.parentElement.style.transform = 'scale(0)';
      fadeLines.setLine(title, 'A long incoming title '.repeat(30));
      const value = { over: title.classList.contains('mq-over'), run: title.classList.contains('mq-run'), mask: getComputedStyle(title.firstElementChild).maskImage };
      title.parentElement.style.transform = '';
      return value;
    });
    assert.ok(reduced.over);
    assert.equal(reduced.run, false);
    assert.notEqual(reduced.mask, 'none');
  } finally { await app.stop(); }
});
