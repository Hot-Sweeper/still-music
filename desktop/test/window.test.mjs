// The app as it is started, in a window nobody sees (window.mjs), beside a home of its own: what plays,
// what the content policy lets through and what it stops. A player that is silent is worse than anything
// the policy could keep out, so songs from the disk, from home and from a copy whose drive went are played.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { startHome, pairWith } from '../../server/test/home-fixture.mjs';
import { electron, hold, place, sleep, start, until } from './window.mjs';

const skip = !electron ? 'no Electron near' : spawnSync('ffmpeg', ['-version']).status !== 0 ? 'no ffmpeg here' : false;

/** A song of `seconds` with a title and, when asked for, a cover in it. */
function song(file, title, { tone = 440, seconds = 60, cover = true } = {}) {
  const args = ['-v', 'error', '-f', 'lavfi', '-i', `sine=f=${tone}:d=${seconds}`];
  if (cover) args.push('-f', 'lavfi', '-i', 'color=red:s=320x320:r=1:d=1', '-map', '0', '-map', '1', '-c:v', 'mjpeg', '-disposition:v', 'attached_pic', '-id3v2_version', '3');
  const r = spawnSync('ffmpeg', [...args, '-b:a', '64k', '-metadata', `title=${title}`, '-metadata', 'artist=Ann', file], { encoding: 'utf8' });
  assert.equal(r.status, 0, r.stderr);
}
/** Waits until the deck that is heard moves on in `title`, from an address like `from`. */
const plays = (app, title, from) => app.until(`${title} from ${from}`, async (title, from) => {
  const deck = window.__decks?.find((d) => !d.paused), at = deck?.currentTime;
  await new Promise((r) => setTimeout(r, 400));
  return deck?.currentTime > at && document.title.startsWith(title) && new RegExp(from).test(deck.src);
}, title, from.source);
const press = (app, title) => app.run((t) => {
  location.hash = '#/songs';
  return new Promise((ok) => setTimeout(() => {
    const row = [...document.querySelectorAll('.tr[data-id]')].find((r) => r.querySelector('.t')?.textContent === t);
    row?.querySelector('.n').click();
    // The folder's other songs may still wait in the queue: then the app asks first.
    setTimeout(() => {
      [...document.querySelectorAll('.menu:not([hidden]) button')].find((b) => b.textContent.trim() === 'Clear queue')?.click();
      ok(!!row);
    }, 100);
  }, 600));
}, title);

test('the real window plays from the disk, from home and past a copy that went, and runs nothing it did not bring', { skip, timeout: 240000 }, async (t) => {
  const dir = await place(t);
  const folder = path.join(dir, 'Songs ä #1');
  await fs.mkdir(folder);
  song(path.join(folder, '10 Zwei?.mp3'), 'Zwei', { tone: 330, cover: false });
  song(path.join(folder, '2 Eins 50%.mp3'), 'Eins');
  await fs.writeFile(path.join(folder, 'notes.txt'), 'no song');
  const home = await startHome(t, async (music) => { song(path.join(music, 'Vier.mp3'), 'Vier', { tone: 550 }); });
  await (await pairWith(home.base)).scan();

  // A folder on the icon at the very first start: its first song by name plays, the other one follows.
  const app = start(dir, { args: [folder], homes: home.base });
  t.after(app.stop);
  await hold(app);
  await app.until('the opened folder plays', () => document.title.startsWith('Eins'));
  await app.until('the other song of it', () => { location.hash = '#/songs'; return [...document.querySelectorAll('.tr[data-id] .t')].some((el) => el.textContent === 'Zwei'); });
  await app.run(() => { localStorage.setItem('still-music-debug', 'true'); location.reload(); });
  await app.until('the page came back', () => !!window.__decks);
  await app.until('three songs, the one at home too', () => { location.hash = '#/songs'; return document.querySelectorAll('.tr[data-id]').length === 3; });

  await t.test('a song from the disk, whatever its file is called', async () => {
    assert.ok(await press(app, 'Eins'));
    await plays(app, 'Eins', /^file:.*50%25\.mp3$/);
    assert.ok(await press(app, 'Zwei'));
    await plays(app, 'Zwei', /^file:.*%3F\.mp3$/);
  });

  await t.test('a song that streams from home, with sound and its cover', async () => {
    assert.ok(await press(app, 'Vier'));
    await plays(app, 'Vier', /^http:\/\/127\.0\.0\.1/);
    const cover = await app.until('its cover', () => { const i = document.querySelector('#pCover img'); return i?.complete && i.naturalWidth ? i.currentSrc : null; });
    assert.ok(cover);
  });

  await t.test('its cover opens big from the full view', async () => {
    await app.run(() => { document.querySelector('#pCoverBtn').click(); });
    await app.until('the full view', () => { const i = document.querySelector('.np.open #npCover img'); if (i?.naturalWidth) i.click(); return !document.querySelector('.viewer').hidden; });
    assert.ok(await app.until('the big picture', () => document.querySelector('.viewer img').naturalWidth));
    await app.run(() => { for (let i = 0; i < 2; i++) document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })); });
  });

  await t.test('a second start hands its file to this window', async () => {
    song(path.join(dir, 'Neu.mp3'), 'Neu');
    const again = start(dir, { args: ['Neu.mp3'], homes: home.base });
    t.after(again.stop);
    await again.gone;
    await plays(app, 'Neu', /^file:.*\/Neu\.mp3$/);
  });

  await t.test('kept on this computer, then its folder goes: it plays from home', async () => {
    await app.run(() => { location.hash = '#/songs'; });
    await app.until('the offer to keep all', () => { const b = document.querySelector('[data-keep="all"]'); b?.click(); return !!b; });
    const kept = path.join(dir, 'home', 'Music', 'Still Music');
    await until('the copy', async () => (await fs.readdir(kept, { recursive: true }).catch(() => [])).some((f) => f.endsWith('Vier.mp3')));
    await sleep(1500);
    assert.ok(await press(app, 'Vier'));
    await plays(app, 'Vier', /^file:.*Still%20Music/);
    await press(app, 'Eins');
    await plays(app, 'Eins', /^file:/);
    await fs.rename(kept, `${kept} away`);
    await press(app, 'Vier');
    await plays(app, 'Vier', /^http:\/\/127\.0\.0\.1/);
  });

  await t.test('every worker starts, a module\'s frame and its font load', async () => {
    const r = await app.run(async () => {
      const out = {};
      for (const f of ['soundart', 'mix', 'impacts', 'backdrop', 'measure']) {
        out[f] = await new Promise((ok) => {
          try {
            const w = new Worker(new URL(`${f}-worker.js`, location.href), { type: 'module' });
            w.onerror = (e) => ok(`stopped: ${e.message || 'blocked'}`);
            setTimeout(() => { w.terminate(); ok('runs'); }, 1500);
          } catch (e) { ok(String(e)); }
        });
      }
      const frame = Object.assign(document.createElement('iframe'), { src: 'vendor/still/slot-frame.html#still=0011223344&hosts=' });
      frame.setAttribute('sandbox', 'allow-scripts');
      out.frame = await new Promise((ok) => { frame.onload = () => ok('loads'); setTimeout(() => ok('no'), 5000); document.body.append(frame); });
      frame.remove();
      out.font = await new Promise((ok) => { const s = document.createElement('script'); s.onload = () => ok(typeof StillInterData); s.onerror = () => ok('stopped'); s.src = 'vendor/still/fonts/inter-data.js'; document.head.append(s); });
      out.face = await document.fonts.load('16px "Still Inter"').then((l) => l.length > 0, String);
      return out;
    });
    assert.deepEqual(r, { soundart: 'runs', mix: 'runs', impacts: 'runs', backdrop: 'runs', measure: 'runs', frame: 'loads', font: 'string', face: true });
    assert.deepEqual(app.blocked, [], 'nothing of the app\'s own was stopped');
  });

  await t.test('markup from a name runs nothing, fetch and the bridge reach no other file, and the window stays', async () => {
    await fs.writeFile(path.join(dir, 'secret.json'), '{"key":1}');
    await fs.writeFile(path.join(dir, 'other.html'), '<title>other</title>');
    const r = await app.run(async (secret, other) => {
      const out = {};
      const box = document.body.appendChild(document.createElement('div'));
      box.innerHTML = '<img src="x" onerror="window.__ran = 1"><iframe srcdoc="<script>parent.__ran = 2</script>"></iframe><a href="javascript:window.__ran = 3">x</a>';
      box.querySelector('a').click();
      await new Promise((ok) => setTimeout(ok, 800));
      out.ran = window.__ran ?? 'nothing';
      box.remove();
      out.fetch = await fetch(`file://${secret}`).then(() => 'read', () => 'stopped');
      out.bridge = await window.stillDesktop.readFile(secret).then(() => 'read', () => 'stopped');
      out.song = await window.stillDesktop.homeUpload('http://127.0.0.1:9', '', 'x', secret, {}).then(() => 'sent', (e) => (/not a song/.test(e.message) ? 'stopped' : e.message));
      location.href = `file://${other}`;
      await new Promise((ok) => setTimeout(ok, 800));
      out.page = document.title === 'other' ? 'left' : 'stays';
      return out;
    }, path.join(dir, 'secret.json'), path.join(dir, 'other.html'));
    assert.deepEqual(r, { ran: 'nothing', fetch: 'stopped', bridge: 'stopped', song: 'stopped', page: 'stays' });
    assert.ok(app.blocked.length, 'the policy stopped them');
  });
});

test('the app in a browser, as the home serves it, plays under the same policy', { skip, timeout: 120000 }, async (t) => {
  const dir = await place(t);
  const home = await startHome(t, async (music) => { song(path.join(music, 'Vier.mp3'), 'Vier', { tone: 550 }); });
  const { scan, token } = await pairWith(home.base);
  await scan();
  const app = start(dir, { page: `${home.base}/index.html` });
  t.after(app.stop);
  await hold(app);
  await app.run((base, token) => {
    localStorage.setItem('still-music-debug', 'true');
    localStorage.setItem('still-music-home', JSON.stringify({ base, token, name: 'Test home' }));
    location.reload();
  }, home.base, token);
  await app.until('the page came back', () => !!window.__decks && !window.stillDesktop);
  await app.until('the song at home', () => { location.hash = '#/songs'; return document.querySelectorAll('.tr[data-id]').length === 1; });
  assert.ok(await press(app, 'Vier'));
  await plays(app, 'Vier', /^http:\/\/127\.0\.0\.1/);
  assert.deepEqual(app.blocked, []);
});
