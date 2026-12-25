#!/usr/bin/env node
// The slot check every Still app runs against itself (plans/PACK-FORMAT.md, Modules).
//
//   node scripts/still/slot-check.mjs --slot <slot id> --pack <pack folder> [--shot out.png]
//        [--size 1280x800] [--page <regex>] [--prepare <js>] [--before-shot <js>] [--log 1]
//        -- <command that starts the app>
//
// Starts the real app headless and drives its page over the DevTools protocol:
// no window on any display (DISPLAY and WAYLAND_DISPLAY are unset; Qt runs
// offscreen, Electron with --ozone-platform=headless), and HOME, the XDG
// folders, TMPDIR and the runtime folder are new temp folders, so the app
// never sees the person's packs, settings or running copies (STILL_PACKS_DIR
// names the temp packs folder too). In the command,
// {port} stands for the debugging port; Qt WebEngine gets it through
// QTWEBENGINE_REMOTE_DEBUGGING by itself.
//
// The page must hold its packs engine as window.stillPacks and show the slot
// (an element with data-slot="<slot id>", made by StillUI.slot), after
// --prepare when given (JavaScript run in the page, e.g. to open a view).
// Then, in order:
//   1. guard: the host declared its guard (StillUI.slotGuard());
//   2. refused: the pack is added, Modules turned on, the review sheet opens
//      and says what the slot shows the module (its sees line), Cancel: the
//      slot keeps the app's own part, no frame;
//   3. throws: a module that throws (approved; the pack above not yet): the
//      app's own part shows, and the pack says why;
//   4. approved: Turn on in the sheet: the module fills the slot (the
//      screenshot is taken here), and the approval is in the computer's one
//      file, packs/approvals.json, written by the shell (not in the page);
//   5. unguarded: the guard taken back (StillUI.slotGuard(false)): the app's
//      own part; declared again: the module comes back.
// With --slot none (an app that declares no slots) only step 1 runs.
// Prints RESULT <json> and exits 1 when a step failed.
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import net from 'node:net';
import { spawn } from 'node:child_process';

const argv = process.argv.slice(2);
const cut = argv.indexOf('--');
const opts = {};
for (let i = 0; i < (cut < 0 ? argv.length : cut); i += 2) opts[argv[i].replace(/^--/, '')] = argv[i + 1];
const command = cut < 0 ? [] : argv.slice(cut + 1);
// --slot none: an app without slots, where only the guard is checked (and that no frame appears).
const guardOnly = opts.slot === 'none';
if (!opts.slot || (!opts.pack && !guardOnly) || !command.length) {
  console.error('usage: slot-check.mjs --slot <id> --pack <folder> [--shot out.png] [--size WxH] [--page regex] -- <command>');
  process.exit(2);
}
const [W, H] = (opts.size || '1280x800').split('x').map(Number);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** The pack's files as { path: base64 }. */
function packFiles(dir) {
  const out = {};
  const walk = (d, pre = '') => {
    for (const f of fs.readdirSync(d).sort()) {
      const p = path.join(d, f);
      if (fs.statSync(p).isDirectory()) walk(p, `${pre}${f}/`);
      else if (f !== 'expected.json') out[pre + f] = fs.readFileSync(p).toString('base64');
    }
  };
  walk(dir);
  return out;
}

const freePort = () => new Promise((res) => { const s = net.createServer(); s.listen(0, '127.0.0.1', () => { const p = s.address().port; s.close(() => res(p)); }); });

async function main() {
  const port = Number(opts.port) || await freePort();
  const tmp = fs.mkdtempSync(path.join(opts.tmp || os.tmpdir(), 'still-slot-check-'));
  const dirs = {};
  for (const k of ['home', 'data', 'config', 'cache', 'state', 'tmp', 'run']) { dirs[k] = path.join(tmp, k); fs.mkdirSync(dirs[k], { mode: 0o700 }); }
  const env = {
    ...process.env,
    HOME: dirs.home, XDG_DATA_HOME: dirs.data, XDG_CONFIG_HOME: dirs.config, XDG_CACHE_HOME: dirs.cache, XDG_STATE_HOME: dirs.state,
    TMPDIR: dirs.tmp, XDG_RUNTIME_DIR: dirs.run,
    QT_QPA_PLATFORM: 'offscreen', QTWEBENGINE_REMOTE_DEBUGGING: `127.0.0.1:${port}`,
    QTWEBENGINE_CHROMIUM_FLAGS: `${process.env.QTWEBENGINE_CHROMIUM_FLAGS || ''} --disable-gpu --js-flags=--max-old-space-size=512`.trim(),
    ELECTRON_DISABLE_SECURITY_WARNINGS: '1', STILL_SLOT_CHECK: '1',
    // The packs folder, named for apps whose fixtures keep one elsewhere: approvals.json is looked for here.
    STILL_PACKS_DIR: path.join(dirs.data, 'still', 'packs'),
  };
  delete env.DISPLAY;
  delete env.WAYLAND_DISPLAY;
  delete env.DBUS_SESSION_BUS_ADDRESS;
  const cmd = command.map((a) => a.replaceAll('{port}', String(port)));
  const child = spawn(cmd[0], cmd.slice(1), { env, stdio: ['ignore', 'pipe', 'pipe'], cwd: opts.cwd || process.cwd() });
  let log = '';
  child.stdout.on('data', (d) => { log = (log + d).slice(-4000); });
  child.stderr.on('data', (d) => { log = (log + d).slice(-4000); });
  const out = { slot: opts.slot, steps: {} };
  const done = (code) => {
    // Its folder goes once the app has ended: it still writes on its way out.
    const tidy = () => { if (!opts.keep) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 5, retryDelay: 100 }); };
    if (child.exitCode != null || child.signalCode != null || child.pid == null) tidy();
    else {
      const late = setTimeout(() => { try { child.kill('SIGKILL'); } catch {} }, 3000);
      child.once('exit', () => { clearTimeout(late); tidy(); });
      try { child.kill('SIGTERM'); } catch {}
    }
    process.stdout.write(`RESULT ${JSON.stringify(out)}\n`);
    process.exitCode = code;
  };
  try {
    // The page, over the DevTools protocol.
    const pageRe = new RegExp(opts.page || '\\.html');
    let target = null;
    for (let t0 = Date.now(); !target && Date.now() - t0 < 45000; await sleep(250)) {
      if (child.exitCode != null) throw new Error(`the app quit (${child.exitCode})`);
      try { target = (await (await fetch(`http://127.0.0.1:${port}/json/list`)).json()).find((t) => t.type === 'page' && pageRe.test(t.url)); } catch { /* not up yet */ }
    }
    if (!target) throw new Error('no page');
    const ws = new WebSocket(target.webSocketDebuggerUrl);
    await new Promise((res, rej) => { ws.onopen = res; ws.onerror = () => rej(new Error('no DevTools connection')); });
    let seq = 0;
    const waiting = new Map();
    ws.onmessage = (m) => { const d = JSON.parse(m.data); if (d.id && waiting.has(d.id)) { waiting.get(d.id)(d); waiting.delete(d.id); } };
    const call = (method, params = {}) => new Promise((res, rej) => { const id = ++seq; waiting.set(id, (d) => (d.error ? rej(new Error(`${method}: ${d.error.message}`)) : res(d.result))); ws.send(JSON.stringify({ id, method, params })); });
    // /json/list may name the page while it is still about:blank behind it, and its load ends whatever waits
    // there ("Execution context was destroyed"): short questions until the page is really the one looked for.
    for (let t0 = Date.now(); ; await sleep(50)) {
      const at = await Promise.race([call('Runtime.evaluate', { expression: 'document.readyState === "loading" ? "" : location.href', returnByValue: true }).then((r) => r.result?.value, () => ''), sleep(2000)]);
      if (at && pageRe.test(at)) break;
      if (Date.now() - t0 > 30000) throw new Error('the page did not load');
    }
    const js = async (expr) => {
      const r = await call('Runtime.evaluate', { expression: `(async () => { ${expr} })()`, awaitPromise: true, returnByValue: true });
      if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description || r.exceptionDetails.text);
      return r.result.value;
    };
    await call('Emulation.setDeviceMetricsOverride', { width: W, height: H, deviceScaleFactor: 1, mobile: false }).catch(() => {});
    const SLOT = JSON.stringify(opts.slot);
    const helpers = `
      const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
      const until = async (fn, ms = 6000) => { const t0 = Date.now(); while (Date.now() - t0 < ms) { const v = await fn(); if (v) return v; await sleep(50); } return null; };
      const el = () => document.querySelector('[data-slot=' + JSON.stringify(${SLOT}) + ']');
      const view = () => ({ mode: el()?.dataset.mode || null, frames: el()?.querySelectorAll('iframe.st-slot-frame').length || 0 });
      const packs = window.stillPacks;
      const files = (b64) => new Map(Object.entries(b64).map(([p, b]) => [p, Uint8Array.from(atob(b), (c) => c.charCodeAt(0))]));
      const sheet = async (act) => {
        const btn = await until(() => [...document.querySelectorAll('.st-review [data-act="' + act + '"]')].pop(), 3000);
        if (!btn) return 'no sheet';
        btn.click();
        return 'clicked';
      };`;
    // Wait for the app: its engine, its slot and its guard.
    const ready = await js(`${helpers}
      if (!await until(() => window.StillUI && (${guardOnly} || window.stillPacks), 30000)) return { error: 'the page has no StillUI or no stillPacks' };
      ${opts.prepare || ''}
      if (${guardOnly}) return { guard: await until(() => window.StillUI.slotGuard(), 8000), frames: document.querySelectorAll('iframe.st-slot-frame').length };
      if (!await until(() => el(), 15000)) return { error: 'no slot ' + ${SLOT} + ' on the page' };
      return { guard: await until(() => window.StillUI.slotGuard(), 8000), ...view() };`);
    out.steps.guard = ready;
    if (ready.error) throw new Error(ready.error);
    if (guardOnly) {
      out.ok = !!ready.guard && ready.frames === 0;
      if (opts.shot) { const shot = await call('Page.captureScreenshot', { format: 'png' }); fs.mkdirSync(path.dirname(opts.shot), { recursive: true }); fs.writeFileSync(opts.shot, Buffer.from(shot.data, 'base64')); out.shot = opts.shot; }
      ws.close();
      done(out.ok ? 0 : 1);
      return;
    }
    // 2. Refused in the review sheet.
    const pack = packFiles(opts.pack);
    out.steps.refused = await js(`${helpers}
      const r = await packs.add(files(${JSON.stringify(pack)}));
      if (!r.ok) return { error: r.reason };
      window.__slotPack = r.id;
      const asked = packs.setPart(r.id, 'modules', true);
      if (!asked?.review) return { error: 'Modules did not ask for the review sheet', asked };
      window.StillUI.moduleReview(packs, r.id);
      // The sheet says what the slot shows the module, in the app's words (contracts/slots.json, sees).
      const sees = (packs.review(r.id)?.modules || []).map((m) => m.sees);
      const shown = (await until(() => document.querySelector('.st-review .st-perms'), 3000))?.textContent || '';
      const how = await sheet('cancel');
      await sleep(600);
      return { how, approved: packs.approved(r.id), sees, seesShown: sees.length > 0 && sees.every((x) => x && shown.includes(x)), ...view() };`);
    // 3. A module that throws (approved, the pack above not yet): the app's own part.
    const thrower = {
      'still-pack.json': Buffer.from(JSON.stringify({ format: 1, id: 'org.still-check.throws', name: 'Throws', version: '1.0.0', author: 'Slot check', modules: [{ slot: opts.slot, contract: Number(opts.version || 1), web: 'modules/throws.mjs' }] })).toString('base64'),
      'modules/throws.mjs': Buffer.from("still.mount(() => { throw new Error('this module breaks on purpose'); });\n").toString('base64'),
    };
    out.steps.throws = await js(`${helpers}
      const r = await packs.add(files(${JSON.stringify(thrower)}));
      if (!r.ok) return { error: r.reason };
      packs.approve(r.id, packs.review(r.id)?.fingerprint);
      await until(() => (packs.list().find((p) => p.id === r.id)?.notes || []).length, 6000);
      const seen = { ...view(), notes: packs.list().find((p) => p.id === r.id)?.notes || [] };
      packs.remove(r.id);
      await sleep(300);
      return { ...seen, after: view().mode };`);
    // 4. Approved in the review sheet.
    out.steps.approved = await js(`${helpers}
      const id = window.__slotPack;
      packs.setPart(id, 'modules', true);
      window.StillUI.moduleReview(packs, id);
      const how = await sheet('on');
      const mode = await until(() => el()?.dataset.mode === 'module' && 'module', 6000);
      await sleep(500);
      let page = null;
      try { page = localStorage.getItem('still-packs-approvals'); } catch {}
      return { how, approved: packs.approved(id), fingerprint: packs.review(id)?.fingerprint || null, inPage: page, ...view(), notes: packs.list().find((p) => p.id === id)?.notes || [] };`);
    // The approval is in this computer's one file (packs/approvals.json, written by the shell), never in the page.
    {
      const a = out.steps.approved;
      const file = path.join(env.STILL_PACKS_DIR, 'approvals.json');
      const id = await js('return window.__slotPack;');
      let rec = null;
      for (let t0 = Date.now(); Date.now() - t0 < 4000 && !rec; await sleep(100)) {
        try { rec = JSON.parse(fs.readFileSync(file, 'utf8')).packs?.[id] || null; } catch {}
      }
      a.file = !!rec && rec.code === a.fingerprint && a.inPage == null;
      if (!a.file) a.fileSaw = rec;
    }
    if (opts.shot && out.steps.approved.mode === 'module') {
      // Toasts and sheets of the run go first; --before-shot can tidy more (a What's new sheet).
      await js(`${helpers}
        ${opts['before-shot'] || ''}
        for (const t of document.querySelectorAll('.st-toast, .toast')) t.remove();
        await new Promise((r) => setTimeout(r, 400));`);
      // A see-through page shows on black, as over a film (Chromium; Qt ignores it, --before-shot can paint the page).
      await call('Emulation.setDefaultBackgroundColorOverride', { color: { r: 0, g: 0, b: 0, a: 1 } }).catch(() => {});
      const shot = await call('Page.captureScreenshot', { format: 'png' });
      fs.mkdirSync(path.dirname(opts.shot), { recursive: true });
      fs.writeFileSync(opts.shot, Buffer.from(shot.data, 'base64'));
      out.shot = opts.shot;
    }
    // 5. Without a declared guard: the app's own part; declared again: the module.
    out.steps.unguarded = await js(`${helpers}
      const g = window.StillUI.slotGuard();
      window.StillUI.slotGuard(false);
      await sleep(400);
      const without = view();
      window.StillUI.slotGuard(g);
      const back = await until(() => el()?.dataset.mode === 'module' && 'module', 6000);
      return { without, back };`);
    ws.close();
    const s = out.steps;
    const ok = s.guard.guard && s.refused.mode === 'default' && s.refused.frames === 0 && s.refused.approved === false && s.refused.seesShown
      && s.approved.mode === 'module' && s.approved.approved === true && s.approved.file
      && s.throws.mode === 'default' && s.throws.frames === 0 && /breaks on purpose|threw|stopped/.test(s.throws.notes.join()) && s.throws.after === 'default'
      && s.unguarded.without.mode === 'default' && s.unguarded.without.frames === 0 && s.unguarded.back === 'module';
    out.ok = !!ok;
    if (!ok || opts.log) out.log = log.slice(-3000);
    done(ok ? 0 : 1);
  } catch (e) {
    out.error = String(e?.message || e);
    out.log = log.slice(-1500);
    done(1);
  }
}
main();
