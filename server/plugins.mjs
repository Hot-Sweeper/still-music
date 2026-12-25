// Plugins for the Still Music home: the one plugin format of every Still app
// (still-ecosystem/plugins/SPEC.md). A plugin is a folder with
// still-plugin.json and an ES module; the home ships none.
//
// Where they live (inside the home's data folder):
//   plugins/plugins.json     which are added, on or off, their order, the sha256
//                            pinned when each was added, their settings
//   plugins/<id>/            its files, exactly as added (checked at every start)
//   plugins/.data/<id>/      the only folder it may keep things in
//   plugins/.tmp/<id>/       its temp folder, emptied at every start
//   plugins/.staging/        what was looked at before adding (30 minutes)
//   plugins/.trash/          removed plugins, for Undo (10 minutes)
//
// Each plugin that is on runs in its own Node process under Node's permission
// model (plugin-runner.mjs): reads only its folder, its data and temp folders
// and files picked in its settings; writes only its data and temp folders;
// starts programs only when its manifest names them. A plugin that crashes is
// started again after 1, 2, 5, 10, 30, then 60 s and never takes the home down.

import fs from 'node:fs';
import fsp from 'node:fs/promises';
import path from 'node:path';
import crypto from 'node:crypto';
import { fork, execFile } from 'node:child_process';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { readZip, writeZip, safeName } from './zip.mjs';
import { palettes, savedSounds } from '../app/plugin-extras.js';
import { pluginIcons, supportsAccount } from '../app/plugin-capabilities.js';
import { askService, ROTATED } from './account-service.mjs';
import { readSafe, writeSafe } from './safe-file.cjs';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const RUNNER = path.join(HERE, 'plugin-runner.mjs');
const MANIFEST = 'still-plugin.json';
const KINDS = { 'still-music': ['music-source', 'music-extension'] };
const CAPABILITIES = ['search', 'album', 'artist', 'faces', 'stream', 'save', 'match', 'lyrics', 'covers', 'context', 'theme'];
const FIELD_TYPES = ['text', 'secret', 'file', 'switch', 'choice'];
// Keys a song already has at home: a source's id prefix can never be one of them.
const RESERVED_PREFIXES = new Set(['id', 'title', 'artist', 'album', 'file', 'size', 'added', 'rev', 'format', 'quality', 'duration', 'explicit', 'web', 'src', 'sid', 'isrc', 'loud', 'eg', 'clap', 'feel', 'peaks', 'edges', 'name', 'adjust', 'art', 'blob', 'path', 'home', 'remote', 'want', 'have']);
const BACKOFF = [1, 2, 5, 10, 30, 60];
const MAX_UPLOAD = 32 * 1024 * 1024;
const STAGE_TTL = 30 * 60e3;
const TRASH_TTL = 10 * 60e3;
// Accounts (SPEC.md, Accounts): asked this long after a new one arrives, then at most every five minutes, and every six hours anyway.
const ACCOUNT_SETTLE = 5000;
const ACCOUNT_SOON = 5 * 60e3;
const ACCOUNT_EVERY = 6 * 3600e3;
const takesAccount = (m) => supportsAccount({ ...m, accountKey: accountKey(m) });

const bad = (msg, status = 400) => Object.assign(new Error(msg), { status });
const exists = (f) => fsp.access(f).then(() => true, () => false);

/* ---------------------------------------------------------------- manifest */

const ID = /^[a-z0-9]+(?:[.-][a-z0-9]+)*$/;
const SEMVER = /^\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?$/;
const HOST = /^(?:\*\.)?(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z][a-z0-9-]{0,62}$|^localhost$/;
const PROGRAM = /^[\w.+-]{1,40}$/;
const words = (v, max) => {
  if (typeof v === 'string') return v.trim().slice(0, max);
  if (v && typeof v === 'object') {
    const o = {};
    for (const [k, s] of Object.entries(v)) if (/^[a-z]{2}$/.test(k) && typeof s === 'string') o[k] = s.trim().slice(0, max);
    return o.en ? o : null;
  }
  return null;
};

/** Checks a manifest against SPEC.md; returns the clean manifest or throws what is wrong in plain words. */
export function checkManifest(raw, app) {
  const m = typeof raw === 'string' ? JSON.parse(raw) : raw;
  if (!m || typeof m !== 'object') throw bad('still-plugin.json is not an object.');
  const need = (cond, msg) => { if (!cond) throw bad(`still-plugin.json: ${msg}`); };
  need(typeof m.id === 'string' && ID.test(m.id) && m.id.length >= 3 && m.id.length <= 64, 'id must be lower case words joined by dots or hyphens ("org.example.radio" or "my-radio")');
  need(typeof m.name === 'string' && m.name.trim() && m.name.length <= 40, 'name is needed (up to 40 letters)');
  need(typeof m.version === 'string' && SEMVER.test(m.version), 'version must look like 1.2.3');
  need(words(m.description, 140), 'description is needed: one line in everyday words');
  need(typeof m.author === 'string' && m.author.trim() && m.author.length <= 60, 'author is needed');
  if (m.homepage != null) need(typeof m.homepage === 'string' && /^https:\/\/[^\s]+$/.test(m.homepage), 'homepage must be an https address');
  need(typeof m.app === 'string', 'app is needed ("still-music")');
  if (app && m.app !== app) throw bad(`This plugin is for ${m.app}, not for this app.`);
  need(typeof m.kind === 'string' && (KINDS[m.app] || []).includes(m.kind), `kind must be one of: ${(KINDS[m.app] || []).join(', ') || 'none for this app yet'}`);
  const staticTheme = m.kind === 'music-extension' && Array.isArray(m.capabilities) && m.capabilities.every(c => c === 'theme');
  if (!staticTheme) need(typeof m.entry === 'string' && safeName(m.entry) && /\.mjs$/.test(m.entry), 'entry must be an .mjs file inside the plugin');
  const caps = Array.isArray(m.capabilities) ? [...new Set(m.capabilities)] : [];
  need(caps.length && caps.every((c) => CAPABILITIES.includes(c)), `capabilities must be some of: ${CAPABILITIES.join(', ')}`);
  if (m.kind === 'music-extension') need(caps.every(c => c === 'context' || c === 'theme') && !m.idPrefix, 'extensions only offer context or theme and have no idPrefix');
  const theme = palettes(m.theme);
  if (caps.includes('theme')) need(theme, 'theme needs legible colors for at least one mode');
  else need(m.theme == null, 'declare the theme capability');
  if (staticTheme) need(!m.entry && !m.permissions?.network?.length && !m.permissions?.programs?.length && !m.settings?.length, 'a theme runs no code and has no permissions or settings');
  if (m.kind === 'music-source') need(typeof m.idPrefix === 'string' && /^[a-z][a-z0-9]{1,7}$/.test(m.idPrefix) && !RESERVED_PREFIXES.has(m.idPrefix), 'idPrefix: 2 to 8 lower case letters or digits, the start of its song ids ("bc")');
  const perm = m.permissions || {};
  need(typeof perm === 'object', 'permissions must be an object');
  const network = [...new Set((perm.network || []).map((h) => String(h).toLowerCase()))];
  need(network.every((h) => HOST.test(h)), 'permissions.network lists host names ("api.example.com" or "*.example.com")');
  const programs = [...new Set(perm.programs || [])];
  need(programs.every((p) => typeof p === 'string' && PROGRAM.test(p)), 'permissions.programs lists program names ("ffmpeg")');
  if (m.icon != null) need(pluginIcons.includes(m.icon), 'choose a local icon: ' + pluginIcons.join(', '));
  const settings = [];
  for (const f of m.settings || []) {
    need(f && typeof f.key === 'string' && /^[a-zA-Z][\w-]{0,30}$/.test(f.key), 'every setting needs a key');
    need(!Object.hasOwn(Object.prototype, f.key), 'setting key is reserved');
    need(FIELD_TYPES.includes(f.type), `setting ${f.key}: type must be one of ${FIELD_TYPES.join(', ')}`);
    const title = words(f.title, 60), note = words(f.note, 160);
    need(title, `setting ${f.key}: title is needed`);
    need(!settings.some((s) => s.key === f.key), `setting ${f.key} is there twice`);
    const s = { key: f.key, type: f.type, title, ...(note ? { note } : {}) };
    if (f.type === 'choice') {
      need(Array.isArray(f.choices) && f.choices.length >= 2, `setting ${f.key}: choices are needed`);
      need(f.choices.every(c => c && ['string', 'number'].includes(typeof c.value) && String(c.value).trim()), 'each choice needs a value');
      const options = new Set(f.choices.map(c => String(c.value)));
      need(options.size === f.choices.length, 'choice values must be unique');
      need(f.default === undefined || options.has(String(f.default)), 'default must be a choice');
      s.choices = f.choices.map((c) => ({ value: String(c.value), title: words(c.title, 40) || String(c.value) }));
    }
    if (f.type === 'switch') need(f.default === undefined || typeof f.default === 'boolean', 'switch default must be true or false');
    if (f.default !== undefined && f.type !== 'secret') s.default = f.type === 'switch' ? !!f.default : String(f.default);
    if (f.program) { need(programs.includes(f.program), `setting ${f.key}: program ${f.program} is not in permissions.programs`); s.program = f.program; }
    if (f.type === 'file' && f.secret) s.secret = true;
    // The account a source signs in with (a cookies.txt): the home may hand it to its owner's phones (SPEC.md, Accounts).
    if (f.type === 'file' && f.account) s.account = true;
    if (typeof f.homeConfig === 'string' && /^\w{1,40}$/.test(f.homeConfig)) s.homeConfig = f.homeConfig;
    settings.push(s);
  }
  if (m.signIn != null) need(takesAccount({ ...m, settings, permissions: { network } }), 'unsupported sign-in provider or account setting');
  return {
    ...(m.icon ? { icon: m.icon } : {}),
    ...(m.signIn ? { signIn: m.signIn } : {}),
    id: m.id, name: m.name.trim(), version: m.version, description: words(m.description, 140), author: m.author.trim(),
    ...(m.homepage ? { homepage: m.homepage } : {}), app: m.app, kind: m.kind, ...(staticTheme ? {} : { entry: safeName(m.entry) }),
    ...(theme ? { theme } : {}),
    ...(m.idPrefix ? { idPrefix: m.idPrefix } : {}),
    capabilities: caps, permissions: { network, programs }, settings,
  };
}

/**
 * The setting that holds a source's account (SPEC.md, Accounts): a `file`
 * setting marked `"account": true`, or, for plugins written before that, the
 * secret file setting called `cookies`. Null when it has none.
 */
export function accountKey(m) {
  const s = m?.settings?.find((f) => f.type === 'file' && f.account) || m?.settings?.find((f) => f.type === 'file' && f.secret && f.key === 'cookies');
  return s ? s.key : null;
}

/** What grew or shrank between two manifests' permissions. */
export function permissionDiff(before, after) {
  const d = (a = [], b = []) => ({ added: b.filter((x) => !a.includes(x)), removed: a.filter((x) => !b.includes(x)) });
  const net = d(before?.permissions?.network, after.permissions.network);
  const prog = d(before?.permissions?.programs, after.permissions.programs);
  const files = d((before?.settings || []).filter((s) => s.type === 'file').map((s) => s.key), after.settings.filter((s) => s.type === 'file').map((s) => s.key));
  const extras = ['context','theme'].filter(c => after.capabilities.includes(c) && !before?.capabilities?.includes(c));
  const account = accountKey(after) && accountKey(before) !== accountKey(after);
  return {
    grew: !!(extras.length || account || net.added.length || prog.added.length || files.added.length),
    added: { ...(extras.length ? { extras } : {}), ...(account ? { account: true } : {}), network: net.added, programs: prog.added, files: files.added },
    removed: { network: net.removed, programs: prog.removed, files: files.removed },
  };
}

/* ------------------------------------------------------------------- files */

async function* walkFiles(dir, rel = '') {
  for (const e of await fsp.readdir(path.join(dir, rel), { withFileTypes: true })) {
    const r = rel ? `${rel}/${e.name}` : e.name;
    if (e.name === '.git') continue;
    if (e.isSymbolicLink()) throw bad(`Plugins cannot contain links (${r}).`);
    if (e.isDirectory()) yield* walkFiles(dir, r);
    else if (e.isFile()) yield r;
  }
}
/** Every file of a plugin folder, sorted: [{ name, data }]. */
async function readTree(dir) {
  const out = [];
  let total = 0;
  for await (const name of walkFiles(dir)) {
    const data = await fsp.readFile(path.join(dir, name));
    total += data.length;
    if (out.length >= 1000 || total > 64 * 1024 * 1024) throw bad('This plugin is too big.');
    out.push({ name, data });
  }
  return out.sort((a, b) => (a.name < b.name ? -1 : a.name > b.name ? 1 : 0));
}
/**
 * The plugin's fingerprint: sha256 over every file's path and its own sha256,
 * in path order. The same for a git clone, a .stillplugin and a dropped file
 * of the same folder, so it can be compared across ways of getting it.
 */
export function treeHash(files) {
  const h = crypto.createHash('sha256');
  for (const f of [...files].sort((a, b) => (a.name < b.name ? -1 : a.name > b.name ? 1 : 0))) {
    h.update(`${f.name}\0${crypto.createHash('sha256').update(f.data).digest('hex')}\n`);
  }
  return h.digest('hex');
}
/** Zips often hold one folder with everything in it: that folder is the plugin. */
function unwrap(files) {
  if (files.some((f) => f.name === MANIFEST)) return files;
  const tops = new Set(files.map((f) => f.name.split('/')[0]));
  if (tops.size === 1) {
    const top = [...tops][0] + '/';
    if (files.some((f) => f.name === top + MANIFEST)) return files.map((f) => ({ name: f.name.slice(top.length), data: f.data }));
  }
  return files;
}

const git = (args, opts = {}) => new Promise((ok, fail) => execFile('git', ['-c', 'protocol.ext.allow=never', ...args], {
  timeout: 120000, windowsHide: true, maxBuffer: 4 << 20,
  env: { ...process.env, GIT_TERMINAL_PROMPT: '0', GIT_ASKPASS: '', SSH_ASKPASS: '', GIT_ALLOW_PROTOCOL: 'https:ssh:git:file' },
  ...opts,
}, (err, out, errOut) => (err ? fail(bad(`git: ${(errOut || err.message).trim().split('\n').at(-1)}`, 502)) : ok(out))));

/** A git address this home will clone: https, ssh, git@host:path, file:// or a folder on this machine. */
export function gitAddress(text) {
  const s = String(text || '').trim();
  if (/^(https|ssh|git):\/\/[^\s]+$/i.test(s) || /^file:\/\/\/[^\s]*$/i.test(s) || /^[\w.-]+@[\w.-]+:[^\s]+$/.test(s)) return s;
  if (path.isAbsolute(s) && !/[\s]$/.test(s)) return pathToFileURL(s).href;
  return null;
}
const isZipUrl = (s) => /^https:\/\/[^\s]+\.stillplugin(?:[?#][^\s]*)?$/i.test(String(s || '').trim());

async function download(url) {
  let at = new URL(url);
  for (let hop = 0; hop < 5; hop++) {
    if (at.protocol !== 'https:') throw bad('Plugin files are only fetched over https.');
    const r = await fetch(at, { redirect: 'manual', signal: AbortSignal.timeout(60000), headers: { accept: 'application/zip, application/octet-stream' } });
    if ([301, 302, 303, 307, 308].includes(r.status) && r.headers.get('location')) { at = new URL(r.headers.get('location'), at); continue; }
    if (!r.ok) throw bad(`${at.host} said ${r.status}`, 502);
    if (+r.headers.get('content-length') > MAX_UPLOAD) throw bad('This plugin is too big.');
    const parts = [];
    let size = 0;
    for await (const c of r.body) { size += c.length; if (size > MAX_UPLOAD) throw bad('This plugin is too big.'); parts.push(c); }
    return Buffer.concat(parts);
  }
  throw bad('Too many redirects.');
}

/* -------------------------------------------------------------------- host */

/**
 * The plugin host. `app` names this app in manifests ("still-music"),
 * `homeConfig` is the home's own config (for settings a plugin may take over
 * from it, `homeConfig` in a setting), `lang` the plugins' language.
 */
export async function createPlugins({ data, app = 'still-music', homeConfig = {}, nodePath = process.execPath, log = console, checkAccount = null } = {}) {
  const ROOT = path.join(data, 'plugins');
  const REG = path.join(ROOT, 'plugins.json');
  const DATA = path.join(ROOT, '.data'), TMP = path.join(ROOT, '.tmp'), STAGE = path.join(ROOT, '.staging'), TRASH = path.join(ROOT, '.trash');
  for (const d of [ROOT, DATA, TMP, STAGE, TRASH]) await fsp.mkdir(d, { recursive: true });
  await fsp.rm(STAGE, { recursive: true, force: true }).then(() => fsp.mkdir(STAGE, { recursive: true }));
  await fsp.rm(TRASH, { recursive: true, force: true }).then(() => fsp.mkdir(TRASH, { recursive: true }));

  const reg = { order: [], plugins: {}, ...await readSafe(REG) };
  const manifests = new Map(); // id → checked manifest
  const procs = new Map(); // id → process state
  const staged = new Map(); // token → { dir, manifest, sha256, source, at }
  const trashed = new Map(); // id → { at, entry, manifest, dir }
  const updates = new Map(); // id → staged token of a newer version
  const listeners = new Set(); // (id, name, data) for plugin events
  const changeListeners = new Set();
  const logs = new Map(); // id → last lines

  const codeDir = (id) => path.join(ROOT, id);
  const dataDir = (id) => path.join(DATA, id);
  const tempDir = (id) => path.join(TMP, id);
  const persist = () => writeSafe(REG, JSON.stringify(reg, null, 1), { copy: true }).catch((e) => log.error('plugins: saving failed', e));
  const changed = () => { for (const f of changeListeners) try { f(); } catch { /* a listener never breaks the host */ } };
  // Whether each account still works, as its service says (SPEC.md, Accounts): id → { state, premium, checked, rev, last, busy }.
  const acct = new Map();
  // Who can tell: `checkAccount(manifest, cookiesText)` for tests, else the account service, for a source it supports.
  const askAccount = checkAccount || ((m, text) => (takesAccount(m) ? askService(text) : null));

  for (const id of Object.keys(reg.plugins)) {
    try { manifests.set(id, checkManifest(await fsp.readFile(path.join(codeDir(id), MANIFEST), 'utf8'), app)); } catch (err) {
      log.warn(`plugins: ${id} cannot be read: ${err.message}`);
    }
  }
  reg.order = reg.order.filter((id) => reg.plugins[id]);
  for (const id of Object.keys(reg.plugins)) if (!reg.order.includes(id)) reg.order.push(id);

  function remember(id, level, msg) {
    // The source says its sign-in was rotated away: ask whether it still works.
    if (level !== 'info' && ROTATED.test(msg)) setImmediate(() => checkAccountNow(id, 'the source said so'));
    const l = logs.get(id) || [];
    l.push(`${new Date().toISOString().slice(11, 19)} ${level === 'info' ? '' : `${level}: `}${msg}`);
    if (l.length > 200) l.splice(0, l.length - 200);
    logs.set(id, l);
    (level === 'error' ? log.error : level === 'warn' ? log.warn : log.log)(`plugin ${id}: ${msg}`);
  }

  /* ------------------------------------------------------------ processes */

  /** The settings a plugin gets: defaults, then what was set. */
  function valuesOf(id) {
    const m = manifests.get(id);
    const set = reg.plugins[id]?.values || {};
    const out = {};
    for (const s of m?.settings || []) out[s.key] = set[s.key] ?? s.default ?? (s.type === 'switch' ? false : '');
    return out;
  }

  async function start(id) {
    const m = manifests.get(id), entry = reg.plugins[id];
    if (!m || !entry?.enabled) return;
    let st = procs.get(id);
    if (st?.child || st?.starting) return;
    st ||= { id, tries: 0, pending: new Map(), seq: 0, waiters: [] };
    procs.set(id, st);
    st.starting = true;
    st.state = 'starting';
    try {
      // Its files must still be what was added.
      const hash = treeHash(await readTree(codeDir(id)));
      if (hash !== entry.sha256) {
        st.starting = false;
        st.state = 'changed';
        st.error = 'Its files changed since it was added';
        remember(id, 'warn', 'files changed on disk since it was added: not started');
        flushWaiters(st, new Error('This plugin\'s files changed since it was added. Add it again.'));
        return changed();
      }
      if (!m.entry) {
        st.starting = false;
        st.state = 'running';
        st.methods = [];
        flushWaiters(st);
        return changed();
      }
      await fsp.rm(tempDir(id), { recursive: true, force: true });
      await fsp.mkdir(tempDir(id), { recursive: true });
      await fsp.mkdir(dataDir(id), { recursive: true });
      const values = valuesOf(id);
      const reads = [RUNNER, codeDir(id), dataDir(id), tempDir(id)];
      // Files picked in its settings may be read (a cookies file, say), nothing else.
      for (const s of m.settings) if (s.type === 'file' && values[s.key] && path.isAbsolute(values[s.key])) reads.push(path.resolve(values[s.key]));
      const programPaths = {};
      for (const s of m.settings) if (s.program && values[s.key]) programPaths[s.program] = values[s.key];
      const execArgv = ['--permission', ...reads.map((r) => `--allow-fs-read=${r}`), `--allow-fs-write=${dataDir(id)}`, `--allow-fs-write=${tempDir(id)}`,
        ...(m.permissions.programs.length ? ['--allow-child-process'] : []), '--disable-proto=delete', '--no-addons'];
      const env = { PATH: process.env.PATH || '', LANG: process.env.LANG || 'C.UTF-8', HOME: dataDir(id), XDG_CACHE_HOME: path.join(dataDir(id), 'cache'), XDG_CONFIG_HOME: path.join(dataDir(id), 'config') };
      for (const k of ['SystemRoot', 'windir', 'ComSpec', 'PATHEXT', 'TZ', 'LC_ALL', 'SSL_CERT_FILE', 'SSL_CERT_DIR']) if (process.env[k]) env[k] = process.env[k];
      if (process.platform === 'win32') { env.USERPROFILE = dataDir(id); env.APPDATA = path.join(dataDir(id), 'config'); env.LOCALAPPDATA = path.join(dataDir(id), 'cache'); }
      const child = fork(RUNNER, [], { execPath: nodePath, execArgv, env, cwd: dataDir(id), stdio: ['ignore', 'pipe', 'pipe', 'ipc'], windowsHide: true });
      st.child = child;
      st.started = Date.now();
      // Node's own note about --allow-child-process is known (SPEC.md says what it means); the rest is kept.
      const lines = (level) => (b) => { for (const l of String(b).split(/\r?\n/)) if (l.trim() && !/PERM0002|--allow-child-process must be used|--trace-warnings/.test(l)) remember(id, level, l.slice(0, 1000)); };
      child.stdout.on('data', lines('info'));
      child.stderr.on('data', lines('warn'));
      child.on('message', (msg) => onMessage(st, msg));
      child.on('error', (err) => remember(id, 'error', err.message));
      child.on('exit', (code, sig) => onExit(st, child, code, sig));
      child.send({
        t: 'init', dir: codeDir(id), entry: m.entry, data: dataDir(id), temp: tempDir(id),
        hosts: m.permissions.network, programs: m.permissions.programs, programPaths, settings: values, lang: 'en',
      });
    } catch (err) {
      st.starting = false;
      st.state = 'crashed';
      st.error = err.message;
      remember(id, 'error', `could not start: ${err.message}`);
      later(st);
    }
  }
  function flushWaiters(st, err) {
    const w = st.waiters.splice(0);
    for (const x of w) err ? x.fail(err) : x.ok();
  }
  function onMessage(st, msg) {
    if (!msg || typeof msg !== 'object') return;
    if (msg.t === 'ready') {
      st.starting = false;
      st.state = 'running';
      st.error = '';
      st.methods = msg.methods || [];
      remember(st.id, 'info', `running (${st.methods.join(', ') || 'nothing offered'})`);
      flushWaiters(st);
      changed();
    } else if (msg.t === 'result') {
      const c = st.pending.get(msg.id);
      if (!c) return;
      st.pending.delete(msg.id);
      clearTimeout(c.timer);
      if (msg.ok) c.ok(msg.value);
      else {
        // A song that needs an account failed while one is set: perhaps the account stopped working.
        if (msg.error?.code === 'needs-account') checkAccountNow(st.id, 'needs-account');
        c.fail(Object.assign(new Error(msg.error?.message || 'The plugin failed'), { code: msg.error?.code || '', retryAfter: msg.error?.retryAfter, plugin: st.id }));
      }
    } else if (msg.t === 'event') {
      if (msg.id != null) { try { st.pending.get(msg.id)?.onEvent?.(msg.name, msg.data); } catch { /* only a listener */ } return; }
      for (const f of listeners) try { f(st.id, msg.name, msg.data); } catch { /* only a listener */ }
    } else if (msg.t === 'log') remember(st.id, msg.level || 'info', String(msg.msg));
    else if (msg.t === 'fatal') { st.error = String(msg.error).split('\n')[0]; remember(st.id, 'error', msg.error); }
  }
  function onExit(st, child, code, sig) {
    if (st.child !== child) return;
    st.child = null;
    st.starting = false;
    for (const [, c] of st.pending) { clearTimeout(c.timer); c.fail(Object.assign(new Error('The plugin stopped'), { code: 'stopped', plugin: st.id })); }
    st.pending.clear();
    if (st.stopping) { st.stopping = false; st.state = 'off'; flushWaiters(st, new Error('The plugin is off')); return changed(); }
    remember(st.id, 'warn', `stopped (${sig || code})`);
    st.state = 'crashed';
    if (Date.now() - (st.started || 0) > 60000) st.tries = 0;
    later(st);
    changed();
  }
  function later(st) {
    const wait = BACKOFF[Math.min(st.tries, BACKOFF.length - 1)] * 1000;
    st.tries++;
    clearTimeout(st.again);
    st.again = setTimeout(() => { if (reg.plugins[st.id]?.enabled && !st.child) start(st.id); }, wait);
    st.again.unref?.();
  }
  async function stop(id) {
    const st = procs.get(id);
    if (!st) return;
    clearTimeout(st.again);
    if (st.child) {
      const child = st.child;
      st.stopping = true;
      try { child.send({ t: 'stop' }); } catch { /* gone */ }
      await new Promise((r) => { const t = setTimeout(() => { try { child.kill('SIGKILL'); } catch {} r(); }, 3000); child.once('exit', () => { clearTimeout(t); r(); }); });
    }
    st.state = 'off';
    procs.delete(id);
    flushWaiters(st, new Error('The plugin is off'));
  }
  const restart = async (id) => { await stop(id); if (reg.plugins[id]?.enabled) await start(id); };

  /** Waits until the plugin runs (it may be starting or coming back from a crash). */
  function ready(id, wait = 15000) {
    const st = procs.get(id);
    if (!st || !reg.plugins[id]?.enabled) return Promise.reject(bad('This plugin is off.', 503));
    if (st.state === 'running' && (st.child || !manifests.get(id)?.entry)) return Promise.resolve(st);
    if (st.state === 'changed') return Promise.reject(bad('This plugin\'s files changed since it was added. Add it again.', 503));
    return new Promise((ok, fail) => {
      const timer = setTimeout(() => fail(bad('The plugin is not answering.', 503)), wait);
      st.waiters.push({ ok: () => { clearTimeout(timer); ok(st); }, fail: (e) => { clearTimeout(timer); fail(e); } });
    });
  }

  /**
   * Asks a plugin to do something. `timeout` in ms; `onEvent(name, data)`
   * hears its progress; `signal` cancels it (the plugin's call is aborted).
   */
  async function call(id, method, args = {}, { timeout = 30000, onEvent = null, signal = null } = {}) {
    const st = await ready(id);
    if (!st.child) throw bad('This plugin has no executable entry.');
    const cid = ++st.seq;
    return new Promise((ok, fail) => {
      const cancel = (why) => {
        if (!st.pending.has(cid)) return;
        st.pending.delete(cid);
        try { st.child?.send({ t: 'cancel', id: cid }); } catch { /* gone */ }
        fail(Object.assign(new Error(why), { code: 'timeout', plugin: id }));
      };
      const timer = setTimeout(() => cancel(`The plugin took too long to ${method}`), timeout);
      st.pending.set(cid, { ok, fail, timer, onEvent });
      signal?.addEventListener('abort', () => { clearTimeout(timer); cancel('Cancelled'); }, { once: true });
      try { st.child.send({ t: 'call', id: cid, method, args }); } catch (err) { clearTimeout(timer); st.pending.delete(cid); fail(err); }
    });
  }

  /* -------------------------------------------------------------- staging */

  async function stageFiles(files, source) {
    files = unwrap(files);
    const mf = files.find((f) => f.name === MANIFEST);
    if (!mf) throw bad('There is no still-plugin.json in it: this is not a Still plugin.');
    let manifest;
    try { manifest = checkManifest(mf.data.toString('utf8'), app); } catch (err) { throw err.status ? err : bad(`still-plugin.json cannot be read: ${err.message}`); }
    if (manifest.entry && !files.some((f) => f.name === manifest.entry)) throw bad(`The plugin's entry file ${manifest.entry} is missing.`);
    const token = crypto.randomBytes(12).toString('base64url');
    const dir = path.join(STAGE, token);
    for (const f of files) {
      const to = path.join(dir, f.name);
      await fsp.mkdir(path.dirname(to), { recursive: true });
      await fsp.writeFile(to, f.data);
    }
    const sha256 = treeHash(files);
    const size = files.reduce((a, f) => a + f.data.length, 0);
    staged.set(token, { dir, manifest, sha256, source, size, at: Date.now() });
    setTimeout(() => dropStage(token), STAGE_TTL).unref?.();
    return token;
  }
  async function dropStage(token) {
    const s = staged.get(token);
    if (!s) return;
    staged.delete(token);
    await fsp.rm(s.dir, { recursive: true, force: true });
  }
  /** Fetches a plugin from an address (git or https .stillplugin) or a dropped file, without adding it. */
  async function fetchInto(input) {
    if (Buffer.isBuffer(input)) return stageFiles(readZip(input), { type: 'file' });
    const text = String(input || '').trim();
    if (isZipUrl(text)) return stageFiles(readZip(await download(text)), { type: 'url', url: text });
    const addr = gitAddress(text);
    if (!addr) throw bad('Paste a git address or an https link to a .stillplugin file.');
    const tmp = path.join(STAGE, `git-${crypto.randomBytes(6).toString('hex')}`);
    try {
      await git(['clone', '--depth', '1', '--no-tags', '--single-branch', '--', addr, tmp]);
      const commit = (await git(['-C', tmp, 'rev-parse', 'HEAD'])).trim();
      const files = await readTree(tmp);
      return await stageFiles(files, { type: 'git', url: text, commit });
    } finally { await fsp.rm(tmp, { recursive: true, force: true }); }
  }
  function previewOf(token) {
    const s = staged.get(token);
    if (!s) throw bad('That look is over: add the plugin again.', 410);
    const had = manifests.get(s.manifest.id);
    return {
      token, sha256: s.sha256, size: s.size, source: { type: s.source.type, ...(s.source.url ? { url: s.source.url } : {}) },
      manifest: s.manifest,
      ...(had ? { installed: { version: had.version, sha256: reg.plugins[had.id]?.sha256, same: reg.plugins[had.id]?.sha256 === s.sha256 }, diff: permissionDiff(had, s.manifest) } : {}),
    };
  }

  /** Adds (or updates) a plugin from what was staged. */
  async function install(token, { enable = true } = {}) {
    const s = staged.get(token);
    if (!s) throw bad('That look is over: add the plugin again.', 410);
    const { manifest } = s;
    const id = manifest.id;
    const old = reg.plugins[id];
    if (trashed.has(id)) await purgeTrash(id);
    await stop(id);
    const dest = codeDir(id);
    if (await exists(dest)) {
      const away = path.join(TRASH, `${id}-old-${Date.now()}`);
      await fsp.rename(dest, away);
      fsp.rm(away, { recursive: true, force: true }).catch(() => {});
    }
    await fsp.rename(s.dir, dest);
    staged.delete(token);
    const now = Date.now();
    const values = { ...(old?.values || {}) };
    // Settings it may take over from the home's own config (a path set there before plugins existed).
    if (!old) for (const f of manifest.settings) if (f.homeConfig && homeConfig[f.homeConfig] != null && homeConfig[f.homeConfig] !== '') values[f.key] = f.type === 'switch' ? !!homeConfig[f.homeConfig] : String(homeConfig[f.homeConfig]);
    reg.plugins[id] = {
      enabled: old ? old.enabled : !!enable, sha256: s.sha256, version: manifest.version,
      source: s.source, installed: old?.installed || now, updated: now, values,
      ...(old?.accountRev ? { accountRev: old.accountRev } : {}),
    };
    const ak = accountKey(manifest);
    if (ak && values[ak] && (!old || old.values?.[ak] !== values[ak] || accountKey(manifests.get(id)) !== ak)) bumpAccount(id);
    if (!reg.order.includes(id)) reg.order.push(id);
    manifests.set(id, manifest);
    updates.delete(id);
    await persist();
    remember(id, 'info', `${old ? 'updated to' : 'added'} ${manifest.version} (${s.sha256.slice(0, 12)})`);
    if (reg.plugins[id].enabled) await start(id);
    changed();
    return entryOf(id);
  }

  async function setEnabled(id, on) {
    if (!reg.plugins[id]) throw bad('No such plugin.', 404);
    reg.plugins[id].enabled = !!on;
    await persist();
    if (on) { const st = procs.get(id); if (st) st.tries = 0; await start(id); } else await stop(id);
    changed();
    return entryOf(id);
  }
  async function setOrder(ids) {
    const known = ids.filter((id) => reg.plugins[id]);
    reg.order = [...new Set([...known, ...reg.order])];
    await persist();
    changed();
    return reg.order;
  }
  /** The account changed (set, replaced or cleared): its revision moves on, so devices fetch it again (or forget it). */
  function bumpAccount(id) {
    reg.accountRev = (reg.accountRev || 0) + 1;
    reg.plugins[id].accountRev = reg.accountRev;
    // A new account is not known to work or not yet: asked shortly (after its file is in place).
    const a = acct.get(id);
    if (a) { a.state = null; a.premium = null; a.checked = 0; a.last = 0; }
    clearTimeout(a?.timer);
    acct.set(id, { ...(a || {}), timer: setTimeout(() => checkAccountNow(id, 'new'), ACCOUNT_SETTLE) });
    acct.get(id).timer.unref?.();
  }
  /**
   * Asks the source's service whether the account the home keeps still works
   * (a copied browser sign-in stops when the browser rotates it). At most once
   * in five minutes for the same account; a new account is asked again at
   * once. The answer goes into /api/library `accounts`, so the desktop and the
   * phones can say it needs a new sign-in. Nothing is known when the service
   * could not be asked: the last answer stays.
   */
  function checkAccountNow(id, why = 'asked') {
    const m = manifests.get(id), ak = accountKey(m), file = ak && reg.plugins[id]?.values?.[ak];
    if (!reg.plugins[id]?.enabled || !file) { acct.delete(id); return Promise.resolve(null); }
    const a = acct.get(id) || {};
    acct.set(id, a);
    const rev = reg.plugins[id].accountRev || 0;
    if (a.busy) return a.busy;
    if (a.last && Date.now() - a.last < ACCOUNT_SOON && a.rev === rev) return Promise.resolve(a);
    a.last = Date.now();
    a.busy = (async () => {
      try {
        const text = await fsp.readFile(file, 'utf8');
        const r = await askAccount(m, text);
        // Nobody can tell for this source, or the account changed meanwhile (that one is asked next).
        if (!r || (reg.plugins[id]?.accountRev || 0) !== rev) return a;
        const was = a.state;
        a.state = r.account ? 'signed-in' : 'signed-out';
        a.premium = r.account && typeof r.premium === 'boolean' ? r.premium : null;
        a.checked = Date.now();
        a.rev = rev;
        if (was !== a.state) {
          remember(id, a.state === 'signed-out' ? 'warn' : 'info', a.state === 'signed-out' ? `account: signed out at its service (${why}); it needs a new sign-in` : 'account: signed in');
          changed();
        }
      } catch (err) { remember(id, 'warn', `account: could not ask its service (${String(err.message).slice(0, 120)})`); }
      return a;
    })().finally(() => { a.busy = null; });
    return a.busy;
  }
  const sentFile = (id, key) => path.join(dataDir(id), 'files', key);
  async function setValues(id, values) {
    const m = manifests.get(id);
    if (!m || !reg.plugins[id]) throw bad('No such plugin.', 404);
    // Validate the entire edit before changing any value or clearing an uploaded file.
    for (const [k, v] of Object.entries(values || {})) {
      const field = m.settings.find(s => s.key === k);
      if (!field) throw bad('Unknown setting.');
      if (v === null || v === '') continue;
      if (field.type === 'switch' && typeof v !== 'boolean') throw bad('A switch needs true or false.');
      if (field.type === 'choice' && !field.choices.some(c => c.value === v)) throw bad('Choose one of the listed options.');
    }
    const cur = reg.plugins[id].values || {};
    const ak = accountKey(m);
    const hadAccount = ak ? cur[ak] : undefined;
    for (const [k, v] of Object.entries(values || {})) {
      const f = m.settings.find((s) => s.key === k);
      if (!f) continue;
      if (v === null || v === '') {
        // A file sent from a device goes with its setting.
        if (f.type === 'file' && cur[k] === sentFile(id, k)) await fsp.rm(cur[k], { force: true });
        delete cur[k];
        continue;
      }
      if (f.type === 'switch') cur[k] = !!v;
      else cur[k] = String(v).slice(0, 4000);
    }
    reg.plugins[id].values = cur;
    if (ak && cur[ak] !== hadAccount) bumpAccount(id);
    await persist();
    await restart(id);
    changed();
    return entryOf(id);
  }
  /**
   * A file for a `file` setting, sent from a device: kept in the plugin's data
   * folder (owner only), written whole or not at all. Sent again to the same
   * place (an account refreshed every few hours) the plugin keeps running: it
   * reads the file at each use, so nothing it is doing is cut off.
   */
  async function putFile(id, key, buf) {
    const m = manifests.get(id);
    const f = m?.settings.find((s) => s.key === key && s.type === 'file');
    if (!f || !reg.plugins[id]) throw bad('No such setting.', 404);
    const dir = path.join(dataDir(id), 'files');
    await fsp.mkdir(dir, { recursive: true });
    const to = sentFile(id, key);
    const tmp = `${to}.${process.pid}.part`;
    await fsp.writeFile(tmp, buf, { mode: 0o600 });
    await fsp.rename(tmp, to);
    const cur = reg.plugins[id].values ||= {};
    if (cur[key] !== to) return setValues(id, { [key]: to });
    if (accountKey(m) === key) bumpAccount(id);
    await persist();
    changed();
    return entryOf(id);
  }

  /**
   * Accounts the home keeps for its sources (SPEC.md, Accounts): { [id]: { rev,
   * prefix } } for every plugin whose account setting is set. Devices read it
   * in /api/library and fetch an account again when its rev moves; one that is
   * gone from here is forgotten on the devices too.
   */
  function accounts() {
    const out = {};
    for (const id of reg.order) {
      const m = manifests.get(id), ak = accountKey(m);
      if (!reg.plugins[id]?.enabled || !ak || !reg.plugins[id]?.values?.[ak]) continue;
      out[id] = { rev: reg.plugins[id].accountRev || 0, ...(m.idPrefix ? { prefix: m.idPrefix } : {}), ...accountState(id) };
    }
    return out;
  }
  /** What is known of an account's state for the current rev: { state, premium, checked }, or nothing. */
  function accountState(id) {
    const a = acct.get(id);
    if (!a?.state || a.rev !== (reg.plugins[id]?.accountRev || 0)) return {};
    return { state: a.state, ...(a.premium != null ? { premium: a.premium } : {}), checked: a.checked };
  }
  /** The account file itself, for the owner's own devices: { id, key, rev, prefix, cookies }. */
  async function readAccount(id) {
    const m = manifests.get(id), ak = accountKey(m);
    const file = ak && reg.plugins[id]?.values?.[ak];
    if (!reg.plugins[id]?.enabled || !file) throw bad('This plugin has no account at home.', 404);
    const st = await fsp.stat(file).catch(() => null);
    if (!st?.isFile()) throw bad('The account file is not there any more.', 404);
    if (st.size > 4 * 1024 * 1024) throw bad('The account file is too big.', 413);
    return { id, key: ak, rev: reg.plugins[id].accountRev || 0, ...(m.idPrefix ? { prefix: m.idPrefix } : {}), cookies: await fsp.readFile(file, 'utf8') };
  }

  async function remove(id) {
    if (!reg.plugins[id]) throw bad('No such plugin.', 404);
    await stop(id);
    const dir = path.join(TRASH, `${id}-${Date.now()}`);
    await fsp.mkdir(dir, { recursive: true });
    await fsp.rename(codeDir(id), path.join(dir, 'code')).catch(() => {});
    await fsp.rename(dataDir(id), path.join(dir, 'data')).catch(() => {});
    trashed.set(id, { at: Date.now(), entry: reg.plugins[id], manifest: manifests.get(id), dir, place: reg.order.indexOf(id) });
    delete reg.plugins[id];
    reg.order = reg.order.filter((x) => x !== id);
    manifests.delete(id);
    updates.delete(id);
    await persist();
    setTimeout(() => purgeTrash(id), TRASH_TTL).unref?.();
    remember(id, 'info', 'removed (Undo for 10 minutes)');
    changed();
    return { id, undo: true };
  }
  async function purgeTrash(id) {
    const t = trashed.get(id);
    if (!t) return;
    trashed.delete(id);
    await fsp.rm(t.dir, { recursive: true, force: true });
  }
  async function restore(id) {
    const t = trashed.get(id);
    if (!t) throw bad('It is gone for good: add it again.', 410);
    if (reg.plugins[id]) throw bad('It is there already.', 409);
    trashed.delete(id);
    await fsp.rename(path.join(t.dir, 'code'), codeDir(id));
    await fsp.rename(path.join(t.dir, 'data'), dataDir(id)).catch(() => {});
    await fsp.rm(t.dir, { recursive: true, force: true });
    reg.plugins[id] = t.entry;
    reg.order.splice(Math.max(0, Math.min(t.place, reg.order.length)), 0, id);
    manifests.set(id, t.manifest);
    await persist();
    if (t.entry.enabled) await start(id);
    changed();
    return entryOf(id);
  }

  /** Looks for a newer version where it came from; stages it so the person can look before updating. */
  async function checkUpdate(id) {
    const e = reg.plugins[id];
    if (!e) throw bad('No such plugin.', 404);
    const src = e.source || {};
    if (src.type === 'git') {
      const head = (await git(['ls-remote', '--', gitAddress(src.url), 'HEAD'])).split(/\s/)[0];
      if (!head || head === src.commit) { updates.delete(id); changed(); return null; }
    } else if (src.type !== 'url') return null; // a dropped file has nowhere to look
    const token = await fetchInto(src.url);
    const p = previewOf(token);
    if (p.manifest.id !== id || p.sha256 === e.sha256) { await dropStage(token); updates.delete(id); changed(); return null; }
    const prev = updates.get(id);
    if (prev) dropStage(prev);
    updates.set(id, token);
    changed();
    return p;
  }
  async function update(id, token) {
    const t = token || updates.get(id);
    const s = staged.get(t);
    if (!s || s.manifest.id !== id) throw bad('Look for the update again.', 410);
    return install(t);
  }

  async function exportZip(id) {
    if (!reg.plugins[id]) throw bad('No such plugin.', 404);
    const files = await readTree(codeDir(id));
    return { name: `${id}-${manifests.get(id)?.version || '0'}.stillplugin`, data: writeZip(files) };
  }

  /* ----------------------------------------------------------------- views */

  /** What the app shows about a plugin. Secrets never leave the home: they say only whether they are set. */
  function entryOf(id) {
    const m = manifests.get(id), e = reg.plugins[id];
    if (!e) return null;
    const st = procs.get(id);
    const values = {};
    const all = m ? valuesOf(id) : {};
    for (const s of m?.settings || []) {
      const v = all[s.key];
      values[s.key] = s.type === 'secret' || s.secret ? { set: !!v } : v;
    }
    const upd = updates.get(id) && staged.get(updates.get(id));
    return {
      id, ...(m || { name: id, version: e.version, description: '', settings: [], capabilities: [], permissions: { network: [], programs: [] } }),
      values, enabled: !!e.enabled, sha256: e.sha256, source: { type: e.source?.type || 'file', ...(e.source?.url ? { url: e.source.url } : {}) },
      installed: e.installed, updated: e.updated, ...(accountKey(m) ? { accountKey: accountKey(m), account: values[accountKey(m)]?.set ? { rev: e.accountRev || 0, ...accountState(id) } : null } : {}),
      state: !m ? 'broken' : !e.enabled ? 'off' : st?.state || 'starting', ...(st?.error ? { error: st.error } : {}),
      ...(upd ? { update: { version: upd.manifest.version, sha256: upd.sha256, token: updates.get(id), diff: permissionDiff(m, upd.manifest) } } : {}),
    };
  }
  const list = () => reg.order.map(entryOf).filter(Boolean);
  /** Plugins that are on, in order, with what they offer: [{ id, manifest, running }]. */
  const active = (kind) => reg.order.filter((id) => reg.plugins[id]?.enabled && manifests.get(id) && (!kind || manifests.get(id).kind === kind))
    .map((id) => ({ id, manifest: manifests.get(id), running: procs.get(id)?.state === 'running' }));

  /* ------------------------------------------------------------------ http */

  async function readRaw(req, limit = MAX_UPLOAD) {
    const parts = [];
    let size = 0;
    for await (const c of req) { size += c.length; if (size > limit) throw bad('This file is too big.', 413); parts.push(c); }
    return Buffer.concat(parts);
  }
  const isJson = (req) => /json/i.test(req.headers['content-type'] || '');
  /** /api/plugins/*: true when it answered. Same login and device token as every other call. */
  async function handle(req, res, p, url, cors, send) {
    if (p !== '/api/plugins' && !p.startsWith('/api/plugins/')) return false;
    const reply = (code, body, extra = {}) => { send(res, code, body, { ...cors, 'cache-control': 'no-store', ...extra }); return true; };
    try {
      if (p === '/api/plugins' && req.method === 'GET') return reply(200, { plugins: list(), app });
      if (p === '/api/plugins/preview' && req.method === 'POST') {
        const body = await readRaw(req);
        const token = await fetchInto(isJson(req) ? String(JSON.parse(body.toString() || '{}').url || '') : body);
        return reply(200, previewOf(token));
      }
      if (p === '/api/plugins/install' && req.method === 'POST') {
        const body = await readRaw(req);
        let opts = {};
        let token;
        if (isJson(req)) {
          opts = JSON.parse(body.toString() || '{}');
          token = opts.token || await fetchInto(String(opts.url || ''));
        } else token = await fetchInto(body);
        return reply(201, { plugin: await install(token, { enable: opts.enable !== false }) });
      }
      if (p === '/api/plugins/order' && req.method === 'PUT') {
        const { ids = [] } = JSON.parse((await readRaw(req, 64 * 1024)).toString() || '{}');
        return reply(200, { order: await setOrder(Array.isArray(ids) ? ids.map(String) : []) });
      }
      const m = /^\/api\/plugins\/([a-z0-9.-]{3,64})(?:\/(context|settings|files\/[\w-]{1,31}|account|check|update|restore|export|log))?$/.exec(p);
      if (!m) return reply(404, 'nothing here');
      const [, id, sub = ''] = m;
      if (sub === 'context' && req.method === 'POST') {
        const p = entryOf(id);
        if (!p?.enabled || !p.capabilities.includes('context')) return reply(404, 'No active context provider.');
        const request = JSON.parse((await readRaw(req, 1024)).toString() || '{}');
        if (request.sha256 !== p.sha256) return reply(409, 'Review the updated plugin first.');
        const data = await call(id, 'context', { limit: 200 }, { timeout: 8000 });
        const current = entryOf(id);
        if (!current?.enabled || current.sha256 !== p.sha256) return reply(409, 'The plugin changed.');
        return reply(200, { sounds: savedSounds(data) });
      }
      if (!sub && req.method === 'GET') { const e = entryOf(id); return e ? reply(200, { plugin: e }) : reply(404, 'No such plugin.'); }
      if (!sub && req.method === 'PUT') {
        const body = JSON.parse((await readRaw(req, 64 * 1024)).toString() || '{}');
        if ('enabled' in body) return reply(200, { plugin: await setEnabled(id, body.enabled) });
        return reply(400, 'What should change?');
      }
      if (!sub && req.method === 'DELETE') return reply(200, await remove(id));
      if (sub === 'restore' && req.method === 'POST') return reply(200, { plugin: await restore(id) });
      if (sub === 'settings' && req.method === 'GET') { const e = entryOf(id); return e ? reply(200, { settings: e.settings, values: e.values }) : reply(404, 'No such plugin.'); }
      if (sub === 'settings' && req.method === 'PUT') {
        const { values = {} } = JSON.parse((await readRaw(req, 64 * 1024)).toString() || '{}');
        return reply(200, { plugin: await setValues(id, values) });
      }
      if (sub.startsWith('files/') && req.method === 'PUT') return reply(200, { plugin: await putFile(id, sub.slice(6), await readRaw(req, 4 * 1024 * 1024)) });
      // The account, for the owner's own devices (the same login and device token as every call here), and only
      // over the TLS of `tailscale serve` (or from this machine itself): never over plain http on the tailnet.
      if (sub === 'account' && req.method === 'GET') {
        if (String(req.headers['x-forwarded-proto'] || '').toLowerCase() === 'http') return reply(403, 'Only over https.');
        return reply(200, await readAccount(id));
      }
      if (sub === 'check' && req.method === 'POST') return reply(200, { update: await checkUpdate(id) });
      if (sub === 'update' && req.method === 'POST') {
        const { token } = JSON.parse((await readRaw(req, 4096)).toString() || '{}');
        return reply(200, { plugin: await update(id, token) });
      }
      if (sub === 'export' && req.method === 'GET') {
        const z = await exportZip(id);
        return reply(200, z.data, { 'content-type': 'application/zip', 'content-disposition': `attachment; filename="${z.name}"`, 'access-control-expose-headers': 'content-disposition' });
      }
      if (sub === 'log' && req.method === 'GET') return reply(200, { lines: logs.get(id) || [] });
      return reply(405, 'not like this');
    } catch (err) {
      if (!err.status) log.warn('plugins:', err.message);
      return reply(err.status || 500, err.message || 'something went wrong');
    }
  }

  // Start what is on; the ones that fail come back by themselves.
  for (const id of reg.order) if (reg.plugins[id]?.enabled) start(id);
  await persist();
  // Accounts are asked about shortly after the home starts and every six hours.
  const askAll = () => { for (const id of Object.keys(accounts())) checkAccountNow(id, 'regular'); };
  const firstAsk = setTimeout(askAll, ACCOUNT_SETTLE * 6);
  const askTimer = setInterval(askAll, ACCOUNT_EVERY);
  firstAsk.unref?.(); askTimer.unref?.();

  return {
    handle, list, entryOf, active, call, accounts, readAccount, checkAccount: checkAccountNow, putFile, ready, start, stop, restart,
    fetchInto, previewOf, install, setEnabled, setOrder, setValues, remove, restore, checkUpdate, update, exportZip,
    /** Hears plugin events: fn(id, name, data). */
    on: (fn) => { listeners.add(fn); return () => listeners.delete(fn); },
    /** Hears any change in which plugins there are or how they run. */
    onChange: (fn) => { changeListeners.add(fn); return () => changeListeners.delete(fn); },
    manifest: (id) => manifests.get(id),
    paths: { root: ROOT, data: dataDir, temp: tempDir, code: codeDir },
    async close() {
      clearTimeout(firstAsk); clearInterval(askTimer);
      for (const a of acct.values()) clearTimeout(a.timer);
      for (const id of [...procs.keys()]) await stop(id);
    },
  };
}
