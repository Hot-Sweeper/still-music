// Runs one plugin inside its own Node process (started by plugins.mjs with
// Node's permission model: it may read only its own folder, its data folder,
// its temp folder and files picked in its settings, write only its data and
// temp folders, and start programs only when its manifest names some).
//
// On top of what Node enforces, this runner:
//   - replaces fetch with one that reaches only the hosts the manifest names
//     (redirects included), over http or https;
//   - refuses raw network modules (net, tls, http, https, http2, dgram, dns),
//     workers, the inspector and, without declared programs, child_process;
//   - offers run() and spawn() for the declared programs only.
// Network rules are checked here, not by the operating system: Node 24 has no
// network permission. SPEC.md in still-ecosystem/plugins says so too.
//
// Talks to the home over IPC: { t: 'init' } once, then { t: 'call', id,
// method, args } and { t: 'cancel', id }; answers { t: 'result', id, ok,
// value | error }, { t: 'event', id?, name, data } and { t: 'log', level, msg }.

import module from 'node:module';
import path from 'node:path';
import os from 'node:os';
import { pathToFileURL } from 'node:url';
import { spawn as spawnChild } from 'node:child_process';

const send = (m) => { try { process.send(m); } catch { /* the home is gone; exit follows */ } };
const realFetch = globalThis.fetch;
const calls = new Map(); // call id → AbortController
let impl = null, conf = null;

/** "music.example.com" or "*.example.com" (any subdomain). */
function hostAllowed(host, list) {
  const h = String(host || '').toLowerCase().replace(/\.$/, '');
  return list.some((p) => {
    const q = String(p).toLowerCase();
    return q.startsWith('*.') ? h.endsWith(q.slice(1)) && h.length > q.length - 1 : h === q;
  });
}
function denied(what) {
  return Object.assign(new Error(`This plugin did not ask to ${what}.`), { code: 'ERR_ACCESS_DENIED' });
}

/** fetch for the declared hosts only; redirects are followed by hand so each hop is checked. */
async function guardedFetch(input, init = {}) {
  let url = new URL(typeof input === 'string' || input instanceof URL ? String(input) : input.url);
  let opts = { ...init, redirect: 'manual' };
  for (let hop = 0; hop < 6; hop++) {
    if (!/^https?:$/.test(url.protocol)) throw denied(`use ${url.protocol}`);
    if (!hostAllowed(url.hostname, conf.hosts)) throw denied(`reach ${url.hostname}`);
    const r = await realFetch(url, opts);
    if (![301, 302, 303, 307, 308].includes(r.status) || init.redirect === 'manual') return r;
    const to = r.headers.get('location');
    if (!to) return r;
    url = new URL(to, url);
    if (r.status === 303 || ((r.status === 301 || r.status === 302) && opts.method && opts.method !== 'GET' && opts.method !== 'HEAD')) {
      opts = { ...opts, method: 'GET', body: undefined };
    }
  }
  throw new Error('Too many redirects');
}

const BLOCKED = ['net', 'tls', 'http', 'https', 'http2', 'dgram', 'dns', 'dns/promises', 'worker_threads', 'cluster', 'inspector', 'inspector/promises', 'repl'];
function lockModules(programs) {
  const blocked = new Set(programs ? BLOCKED : [...BLOCKED, 'child_process']);
  const bare = (s) => String(s).replace(/^node:/, '');
  module.registerHooks({
    resolve(specifier, context, next) {
      if (blocked.has(bare(specifier))) throw denied(`use node:${bare(specifier)}`);
      return next(specifier, context);
    },
  });
  const getBuiltin = process.getBuiltinModule?.bind(process);
  if (getBuiltin) process.getBuiltinModule = (id) => { if (blocked.has(bare(id))) throw denied(`use node:${bare(id)}`); return getBuiltin(id); };
  globalThis.fetch = guardedFetch;
  // WebSocket would bypass the fetch check.
  delete globalThis.WebSocket;
  delete globalThis.EventSource;
}

/** The path a declared program runs from: its setting, else its name on PATH. */
function programPath(name) {
  if (!conf.programs.includes(name)) throw denied(`run ${name}`);
  return conf.programPaths[name] || name;
}
const lower = (child, low) => { if (low && child?.pid) try { os.setPriority(child.pid, os.constants.priority.PRIORITY_LOW); } catch { /* gone already */ } };

/** Starts a declared program. `low` runs it at low priority, so the machine stays quick. */
function spawnProgram(name, args = [], { low = false, ...opts } = {}) {
  const child = spawnChild(programPath(name), args.map(String), { windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'], ...opts, env: { ...process.env, ...(opts.env || {}) } });
  lower(child, low);
  return child;
}
/**
 * Runs a declared program to the end: its output, or an error with its last
 * line of complaint. `onLine` hears every output line as it comes.
 */
function runProgram(name, args = [], { low = false, timeout = 300000, onLine = null, signal = null } = {}) {
  return new Promise((ok, fail) => {
    const child = spawnProgram(name, args, { low });
    let out = '', err = '', rest = '';
    const timer = setTimeout(() => child.kill(), timeout);
    const stop = () => child.kill();
    signal?.addEventListener('abort', stop, { once: true });
    child.stdout.on('data', (b) => {
      out += b;
      if (out.length > 32 << 20) child.kill();
      if (!onLine) return;
      const lines = (rest + b).split(/\r?\n|\r/);
      rest = lines.pop();
      for (const l of lines) if (l) try { onLine(l); } catch { /* a listener never breaks the run */ }
    });
    child.stderr.on('data', (b) => { err += b; if (err.length > 1 << 20) err = err.slice(-(1 << 19)); });
    child.on('error', (e) => { clearTimeout(timer); fail(e.code === 'ENOENT' ? new Error(`${name} is not installed here (or its path in the plugin's settings is wrong)`) : e); });
    child.on('close', (code) => {
      clearTimeout(timer);
      signal?.removeEventListener('abort', stop);
      if (code === 0) return ok(out);
      fail(new Error((err || `${name} stopped (${code})`).trim().split('\n').filter((l) => l && !/^WARNING/.test(l)).at(-1) || `${name} failed`));
    });
  });
}

function log(level, ...parts) {
  send({ t: 'log', level, msg: parts.map((p) => (p instanceof Error ? p.message : typeof p === 'string' ? p : JSON.stringify(p))).join(' ').slice(0, 2000) });
}

async function init(m) {
  conf = {
    hosts: m.hosts || [], programs: m.programs || [], programPaths: m.programPaths || {},
    data: m.data, temp: m.temp, settings: m.settings || {}, lang: m.lang || 'en',
  };
  lockModules(conf.programs.length > 0);
  // Programs and libraries that look for a temp folder use the plugin's own.
  process.env.TMPDIR = process.env.TMP = process.env.TEMP = conf.temp;
  const still = Object.freeze({
    fetch: guardedFetch,
    run: runProgram,
    spawn: spawnProgram,
    paths: Object.freeze({ data: conf.data, temp: conf.temp }),
    settings: Object.freeze({ ...conf.settings }),
    lang: conf.lang,
    log: (...p) => log('info', ...p),
    warn: (...p) => log('warn', ...p),
    /** An event for the home, not tied to one call (a stream that finished, say). */
    emit: (name, data) => send({ t: 'event', name: String(name), data }),
  });
  const mod = await import(pathToFileURL(path.resolve(m.dir, m.entry)).href);
  const made = typeof mod.default === 'function' ? await mod.default(still) : mod.default || mod;
  impl = made && typeof made === 'object' ? made : {};
  send({ t: 'ready', methods: Object.keys(impl).filter((k) => typeof impl[k] === 'function') });
}

async function call(m) {
  const fn = impl?.[m.method];
  if (typeof fn !== 'function') return send({ t: 'result', id: m.id, ok: false, error: { message: `This plugin cannot ${m.method}.`, code: 'unsupported' } });
  const ac = new AbortController();
  calls.set(m.id, ac);
  const ctx = {
    signal: ac.signal,
    /** How far this call is, for calls that take a while ('finding', 'downloading', 'saving'; 0 to 1). */
    progress: (phase, p) => send({ t: 'event', id: m.id, name: 'progress', data: { phase: String(phase), p: Math.max(0, Math.min(1, +p || 0)) } }),
  };
  try {
    const value = await fn.call(impl, m.args ?? {}, ctx);
    send({ t: 'result', id: m.id, ok: true, value: value === undefined ? null : value });
  } catch (err) {
    send({ t: 'result', id: m.id, ok: false, error: { message: String(err?.message || err).slice(0, 2000), code: err?.code || '', ...(err?.retryAfter ? { retryAfter: +err.retryAfter } : {}) } });
  } finally { calls.delete(m.id); }
}

process.on('message', (m) => {
  if (!m || typeof m !== 'object') return;
  if (m.t === 'init') init(m).catch((err) => { send({ t: 'fatal', error: String(err?.stack || err).slice(0, 4000) }); setTimeout(() => process.exit(1), 50); });
  else if (m.t === 'call') call(m);
  else if (m.t === 'cancel') calls.get(m.id)?.abort();
  else if (m.t === 'stop') process.exit(0);
});
process.on('disconnect', () => process.exit(0));
process.on('uncaughtException', (err) => { log('error', 'uncaught', err?.stack || err); });
process.on('unhandledRejection', (err) => { log('error', 'unhandled', err?.stack || err); });
