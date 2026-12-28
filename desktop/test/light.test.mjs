// The app stays light (December 2026: a computer lagged while it ran). Nothing of it outlives the
// main process (tied.js); a paused or hidden window asks for no frames and few timers; a start
// clears only what an earlier start of its own profile left behind.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import fsp from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { spawn, spawnSync } from 'node:child_process';
import { createRequire } from 'node:module';
import { electron, hold, place, sleep, start, until } from './window.mjs';

const require = createRequire(import.meta.url);
const { leftovers, spawnTied } = require('../tied.js');
const { busy } = require('../busy.js');
const linux = process.platform === 'linux';
const alive = (pid) => { try { process.kill(pid, 0); return fs.readFileSync(`/proc/${pid}/stat`, 'utf8').split(') ')[1][0] !== 'Z'; } catch { return false; } };
function under(root) {
  const kids = new Map();
  for (const p of fs.readdirSync('/proc').filter((n) => /^\d+$/.test(n))) {
    try { const st = fs.readFileSync(`/proc/${p}/stat`, 'utf8'); const pp = +st.slice(st.lastIndexOf(')') + 2).split(' ')[1]; (kids.get(pp) || kids.set(pp, []).get(pp)).push(+p); } catch {}
  }
  const out = [root];
  for (let i = 0; i < out.length; i++) out.push(...(kids.get(out[i]) || []));
  return out.slice(1);
}

test('a program started tied ends when the process that started it is killed', { skip: !linux && 'Linux only' }, async (t) => {
  const tied = JSON.stringify(require.resolve('../tied.js'));
  // As the app does with pactl: a program that never writes and never reads, held only by its tie.
  const parent = spawn(process.execPath, ['-e', `const c = require(${tied}).spawnTied('sleep', ['300'], { stdio: ['pipe', 'pipe', 'ignore'] }); c.stdout.on('data', () => {}); setInterval(() => {}, 1000); console.log('up');`], { stdio: ['ignore', 'pipe', 'inherit'] });
  t.after(() => { try { parent.kill('SIGKILL'); } catch {} });
  await new Promise((ok) => parent.stdout.once('data', ok));
  const sleeper = await until('the tied program', () => under(parent.pid).find((pid) => fs.readFileSync(`/proc/${pid}/cmdline`, 'utf8').startsWith('sleep\0')));
  parent.kill('SIGKILL');
  await until('the tied program ends', () => !alive(sleeper), 5000);
});

test('stop() ends a tied program and its output closes', { skip: !linux && 'Linux only' }, async () => {
  const c = spawnTied('sh', ['-c', 'echo hi; exec sleep 300'], { stdio: ['pipe', 'pipe', 'ignore'] });
  let out = '';
  c.stdout.on('data', (d) => { out += d; });
  await until('its first word', () => out.includes('hi'), 5000);
  c.stop();
  const code = await new Promise((ok) => c.once('close', ok));
  assert.notEqual(code, 0);
});

/** A /proc of its own: { pid: { ppid, args, exe, fds } }. */
async function fakeProc(t, procs) {
  const dir = await fsp.mkdtemp(path.join(os.tmpdir(), 'still-proc-'));
  t.after(() => fsp.rm(dir, { recursive: true, force: true }));
  for (const [pid, p] of Object.entries(procs)) {
    const d = path.join(dir, pid);
    await fsp.mkdir(path.join(d, 'fd'), { recursive: true });
    await fsp.writeFile(path.join(d, 'stat'), `${pid} (x y) S ${p.ppid} 0 0`);
    await fsp.writeFile(path.join(d, 'cmdline'), p.args.join('\0') + '\0');
    await fsp.symlink(p.exe, path.join(d, 'exe'));
    for (const [i, f] of (p.fds || []).entries()) await fsp.symlink(f, path.join(d, 'fd', String(i + 3)));
  }
  return dir;
}

test('a start finds only what an earlier start of this profile left, never anything else', async (t) => {
  const E = '/opt/electron', P = '/home/me/.config/Still Music', mine = `--user-data-dir=${P}`;
  const proc = await fakeProc(t, {
    1: { ppid: 0, args: ['/sbin/init'], exe: '/sbin/init' },
    50: { ppid: 1, args: ['/usr/lib/systemd/systemd', '--user'], exe: '/usr/lib/systemd/systemd' },
    // An earlier start that ended hard: its GPU process, the broker under it, the network service, an old pactl.
    101: { ppid: 50, args: [E, '--type=gpu-process', mine], exe: E },
    102: { ppid: 101, args: [E, '--type=broker'], exe: E },
    103: { ppid: 50, args: [E, '--type=utility', '--utility-sub-type=network.mojom.NetworkService', mine], exe: E },
    104: { ppid: 50, args: ['pactl', 'subscribe'], exe: '/usr/bin/pactl', fds: [`${P}/Local State`] },
    // Someone else's pactl, another profile's orphan and a living app of another profile.
    201: { ppid: 50, args: ['pactl', 'subscribe'], exe: '/usr/bin/pactl', fds: ['/dev/null'] },
    202: { ppid: 50, args: [E, '--type=renderer', '--user-data-dir=/tmp/other'], exe: E },
    300: { ppid: 50, args: [E, '/apps/other'], exe: E },
    301: { ppid: 300, args: [E, '--type=zygote'], exe: E },
    302: { ppid: 301, args: [E, '--type=renderer', mine], exe: E },
    // This start and its own helpers.
    400: { ppid: 50, args: [E, '/apps/still-music'], exe: E },
    401: { ppid: 400, args: [E, '--type=gpu-process', mine], exe: E },
    402: { ppid: 400, args: ['/bin/sh', '-c', 'tie', 'pactl', 'subscribe'], exe: '/bin/sh' },
    403: { ppid: 402, args: ['pactl', 'subscribe'], exe: '/usr/bin/pactl', fds: [`${P}/Local State`] },
  });
  assert.deepEqual(leftovers({ userData: P, self: 400, proc }).sort(), [101, 102, 103, 104]);
});

test('listening waits while the computer is short of memory or busy', () => {
  const read = (free, mem = 0, cpu = 0) => (f) => (f === '/proc/meminfo' ? `MemAvailable:   ${free * 1048576} kB\n` : `some avg10=${f.endsWith('memory') ? mem : cpu} avg60=0.00 avg300=0.00 total=0\n`);
  if (process.platform === 'linux') {
    assert.equal(busy({ read: read(8), cores: 16, load: 2 }), '');
    assert.equal(busy({ read: read(2), cores: 16, load: 2 }), 'memory');
    assert.equal(busy({ read: read(2), running: true, cores: 16, load: 2 }), '');
    assert.equal(busy({ read: read(8, 30), cores: 16, load: 2 }), 'memory');
  }
  assert.equal(busy({ read: read(8, 0, 50), cores: 16, load: 2 }), process.platform === 'linux' ? 'cpu' : '');
  assert.equal(busy({ read: read(8), cores: 4, load: 6 }), 'cpu');
});

// The real window, hidden: paused and minimized it asks for nothing per frame, and killing its main
// process leaves no helper behind (a stand-in pactl that never ends by itself holds what it got).
const skip = !electron ? 'no Electron near' : spawnSync('ffmpeg', ['-version']).status !== 0 ? 'no ffmpeg here' : !linux ? 'Linux only' : false;
test('a paused or hidden window rests, and nothing outlives a killed app', { skip, timeout: 180000 }, async (t) => {
  const dir = await place(t);
  const bin = path.join(dir, 'bin');
  await fsp.mkdir(bin);
  await fsp.writeFile(path.join(bin, 'pactl'), '#!/bin/sh\n[ "$1" = subscribe ] || exit 1\ntrap "" PIPE\nwhile :; do sleep 1; done\n', { mode: 0o755 });
  const song = path.join(dir, 'Eins.mp3');
  const ff = spawnSync('ffmpeg', ['-v', 'error', '-f', 'lavfi', '-i', 'sine=f=330:d=120', '-f', 'lavfi', '-i', 'color=red:s=320x320:r=1:d=1', '-map', '0', '-map', '1', '-c:v', 'mjpeg', '-disposition:v', 'attached_pic', '-id3v2_version', '3', '-b:a', '64k', '-metadata', 'title=Eins', song], { encoding: 'utf8' });
  assert.equal(ff.status, 0, ff.stderr);
  // --inspect: the window is put away the way the window system does it, from the main process.
  const app = start(dir, { args: [song, '--inspect=0'], env: { PATH: `${bin}:${process.env.PATH}` } });
  const inMain = async (expression) => {
    const ws = new WebSocket(await until('the main inspector', () => app.out.match(/Debugger listening on (ws:\/\/\S+)/)?.[1]));
    await new Promise((ok, no) => { ws.onopen = ok; ws.onerror = no; });
    const r = await new Promise((ok) => { ws.onmessage = (e) => { const m = JSON.parse(e.data); if (m.id === 1) ok(m.result); }; ws.send(JSON.stringify({ id: 1, method: 'Runtime.evaluate', params: { expression, returnByValue: true } })); });
    ws.close();
    return r?.result?.value;
  };
  t.after(() => { try { app.p.kill('SIGKILL'); } catch {} });
  await hold(app);
  await app.until('it plays', () => document.title.startsWith('Eins') && document.querySelector('#player [data-cmd=play]')?.getAttribute('aria-label') === 'Pause');

  // The line that follows a song waits on a slow timer; a skip does not wait for it.
  await t.test('a skip glides from the first frames on', async () => {
    const runs = [];
    for (let i = 0; i < 4; i++) {
      await sleep(700 + i * 37);
      runs.push(await app.run(() => new Promise((done) => {
        const line = document.querySelector('#player .seek'), at = () => parseFloat(line.style.getPropertyValue('--p'));
        const from = at(), t0 = performance.now(), seen = [];
        const other = [...document.querySelectorAll('.seek')].find((r) => r !== line); // the full view's, closed: only the song moves
        other.value = from * 10 + 100;
        other.dispatchEvent(new Event('input', { bubbles: true }));
        const look = () => { const now = performance.now() - t0; seen.push([now, at() - from]); if (now < 700) requestAnimationFrame(look); else done(seen); };
        requestAnimationFrame(look);
      })));
    }
    for (const seen of runs) {
      const end = seen.at(-1)[1];
      assert.ok(end > 1, `the line moved on (${end})`);
      // Waiting for the timer (up to 200 ms) it stood still and then leapt most of the way.
      const leap = Math.max(...seen.slice(1).map(([, p], k) => p - seen[k][1])) / end;
      assert.ok(leap < .45, `one frame went ${Math.round(leap * 100)} % of the way: ${JSON.stringify(seen.slice(0, 20))}`);
    }
  });

  // Counts frames and timers from now on.
  await app.run(() => {
    const c = window.__light = { raf: 0, timers: 0, by: {} };
    const R = window.requestAnimationFrame.bind(window), T = window.setTimeout.bind(window), I = window.setInterval.bind(window);
    window.requestAnimationFrame = (f) => R((x) => { c.raf++; c.by[f.name || 'a frame'] = (c.by[f.name || 'a frame'] || 0) + 1; f(x); });
    window.setTimeout = (f, ms, ...a) => (typeof f === 'function' ? T((...x) => { c.timers++; f(...x); }, ms, ...a) : T(f, ms, ...a));
    window.setInterval = (f, ms, ...a) => I((...x) => { c.timers++; f(...x); }, ms, ...a);
  });
  const count = async (ms) => { await app.run(() => { window.__light.raf = window.__light.timers = 0; window.__light.by = {}; }); await sleep(ms); return app.run(() => ({ ...window.__light, by: JSON.stringify(window.__light.by) })); };

  await t.test('paused on Home: no frames, few timers', async () => {
    await app.run(() => { location.hash = '#/'; document.querySelector('#player [data-cmd=play]').click(); });
    await app.until('paused', () => document.querySelector('#player [data-cmd=play]').getAttribute('aria-label') === 'Play');
    await sleep(2500); // the cover settles
    const n = await count(5000);
    assert.equal(n.raf, 0, `frames asked for while paused: ${n.by}`);
    assert.ok(n.timers <= 20, `${n.timers} timers in 5 s while paused`);
  });

  await t.test('playing in a minimized window: no frames', async () => {
    await app.run(() => document.querySelector('#player [data-cmd=play]').click());
    await app.until('playing again', () => document.querySelector('#player [data-cmd=play]').getAttribute('aria-label') === 'Pause');
    const away = await inMain("(() => { const w = process.mainModule.require('electron').BrowserWindow.getAllWindows()[0]; w.minimize(); if (!w.isMinimized()) w.hide(); return !w.isVisible() || w.isMinimized(); })()");
    assert.ok(away, 'the window went away');
    await sleep(1000);
    const n = await count(4000);
    assert.equal(n.raf, 0, `frames asked for while minimized: ${n.by}`);
  });

  await t.test('killing the main process ends every helper, the tied pactl too', async () => {
    const profile = path.join(dir, 'profile');
    const helpers = () => fs.readdirSync('/proc').filter((n) => /^\d+$/.test(n)).filter((n) => {
      try { const c = fs.readFileSync(`/proc/${n}/cmdline`, 'utf8'); return c.includes(`--user-data-dir=${profile}`) || c.includes(`${bin}/pactl`); } catch { return false; }
    });
    // The output watch (Connect's Play on menu) runs from the start.
    await until('the stand-in pactl', () => helpers().some((n) => fs.readFileSync(`/proc/${n}/cmdline`, 'utf8').includes(`${bin}/pactl`)), 20000);
    assert.ok(helpers().length >= 2);
    process.kill(app.p.pid, 'SIGKILL');
    await until('every helper ended', () => helpers().length === 0, 15000).catch(() => assert.fail(`still running: ${helpers().map((n) => fs.readFileSync(`/proc/${n}/cmdline`, 'utf8').split('\0')[0]).join(', ')}`));
  });
});
