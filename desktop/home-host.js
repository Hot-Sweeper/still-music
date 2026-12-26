// This computer as the person's own home (Settings, Your devices): server/home.mjs runs beside the
// window for as long as the app is open, and Tailscale carries it to their phone. A computer that is
// always on runs the same home by itself instead (docs/home.md).
//
// Its library and covers are in the app's profile (home/), the songs in Music/Still Music home. Songs
// already on this computer take no room a second time: the home gives the file a second name (a hard
// link, server/home.mjs) and copies only what is on another drive.
const { fork } = require('node:child_process');
const fs = require('node:fs/promises');
const path = require('node:path');
const { pathToFileURL } = require('node:url');

const START_MS = 20000;
const AGAIN_MS = [1000, 5000, 30000]; // a home that ended by itself comes back, three times at most

function createHomeHost({ server, profile, musicDir, name, port = 4747, say = () => {}, log = console }) {
  const file = path.join(profile, 'home-here.json');
  const tailnet = () => import(pathToFileURL(path.join(server, 'tailnet.mjs')).href);
  const base = `http://127.0.0.1:${port}`;
  let conf = null, child = null, starting = null, failed = 0, timer = 0, closing = false;

  const load = async () => (conf ||= await fs.readFile(file, 'utf8').then(JSON.parse).catch(() => ({ on: false })));
  async function keep(on) {
    conf = { ...await load(), on };
    await fs.mkdir(profile, { recursive: true });
    await fs.writeFile(`${file}.part`, JSON.stringify(conf));
    await fs.rename(`${file}.part`, file);
  }
  const hello = () => fetch(`${base}/api/hello`, { signal: AbortSignal.timeout(2500) }).then((r) => r.json()).then((j) => (j?.app === 'still-music-home' ? j : null), () => null);

  function run() {
    return (starting ||= (async () => {
      // One that runs here by itself already (a service of theirs) is this computer's home.
      if (!child && await hello()) return { own: false };
      if (child) return { own: true };
      const music = conf?.music || path.join(musicDir, 'Still Music home');
      await fs.mkdir(music, { recursive: true });
      const p = child = fork(path.join(server, 'home.mjs'), [], {
        stdio: ['ignore', 'pipe', 'pipe', 'ipc'], windowsHide: true,
        env: {
          ...process.env, ELECTRON_RUN_AS_NODE: '1', STILL_MUSIC_HOSTED: '1', STILL_MUSIC_PORT: String(port),
          STILL_MUSIC_DATA: path.join(profile, 'home'), STILL_MUSIC_LIBRARY: music, STILL_MUSIC_NAME: name,
        },
      });
      let heard = '';
      const hear = (b) => { heard = (heard + b).slice(-2000); };
      p.stdout.on('data', hear);
      p.stderr.on('data', (b) => { hear(b); log.warn('home here:', String(b).trim()); });
      const up = await new Promise((res) => {
        const t = setTimeout(() => res(false), START_MS);
        p.once('message', (m) => { clearTimeout(t); res(!!m?.up); });
        p.once('error', () => { clearTimeout(t); res(false); });
        p.once('exit', () => { clearTimeout(t); res(false); });
      });
      p.once('exit', () => { if (child === p) { child = null; again(); } });
      if (!up) {
        if (child === p) child = null;
        p.kill();
        throw Object.assign(new Error(heard.trim().split('\n').pop() || 'the home did not start'), { code: /port \d+ is taken/.test(heard) ? 'taken' : 'start' });
      }
      // It runs well for a while: what went wrong before no longer counts.
      setTimeout(() => { if (child === p) failed = 0; }, 60000).unref();
      say({ on: true, running: true });
      return { own: true };
    })().finally(() => { starting = null; }));
  }
  function again() {
    if (closing || !conf?.on) return;
    say({ on: true, running: false });
    if (failed >= AGAIN_MS.length) return;
    clearTimeout(timer);
    timer = setTimeout(() => run().catch((e) => log.warn('home here:', e.message)), AGAIN_MS[failed++]);
    timer.unref();
  }
  async function halt() {
    clearTimeout(timer);
    const p = child;
    if (!p) return;
    child = null;
    const gone = new Promise((r) => p.once('exit', r));
    try { p.send('leave'); } catch { p.kill(); }
    const late = setTimeout(() => p.kill(), 6000);
    await gone;
    clearTimeout(late);
  }

  return {
    base,
    /** Whether it is on, and running now. */
    async state() { const c = await load(); return { on: !!c.on, running: !!child, base }; },
    /** With the app's start: a home that is on runs again. */
    async resume() { if ((await load()).on) await run().catch((e) => log.warn('home here:', e.message)); },
    /** What the page asks of it while it starts waits for it. */
    ready: () => Promise.resolve(starting).catch(() => {}),
    /** Switches it on. Answers { base, name } or { trouble }. */
    async on() {
      try {
        await load();
        failed = 0;
        const { own } = await run();
        // One that was here anyway is only joined, never started or ended from here.
        if (own) await keep(true);
        return { base, name: (await hello())?.name || name, own };
      } catch (err) { return { trouble: err.code || 'start', said: err.message }; }
    },
    /** Switches it off. The songs in its folder stay, and its library too: on again, it is all there. */
    async off() {
      const was = (await load()).on;
      await keep(false);
      if (was) await (await tailnet()).unshare(port).catch(() => {});
      await halt();
      say({ on: false, running: false });
    },
    /** Its address for the other devices, asked of Tailscale: { url, page } or { trouble, … } (server/tailnet.mjs). */
    async address() {
      const t = await tailnet();
      const got = await t.share(port);
      return got.url && !got.trouble ? { ...got, page: t.joinPage(got.url) } : got;
    },
    close() { closing = true; clearTimeout(timer); try { child?.send('leave'); } catch { /* it ends with the app anyway */ } },
  };
}
module.exports = { createHomeHost };
