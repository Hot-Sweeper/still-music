// Updates on the computer (still-ecosystem DESIGN.md, Updates: the same group in
// every Still app). Still Music's desktop app runs straight from its git checkout
// (desktop/still-music.sh starts Electron on ~/Projects/still-music/desktop), so a
// build is a commit and the app's own release source is that checkout: whatever
// lands on its branch is the newest build. Nothing goes over the network, so a
// check sends nothing at all and never needs an account.
//
// - Still Music 0.9.24: the version in still-app.json at the running build, the one What's new
//   names too. The build number (the commit count) goes to Still Manager with it, never on screen.
// - Update ready, 0.9.25 (no number while the version is the same): commits since the running one that touch what the app runs
//   (app/ and desktop/); What's new is their first three subjects.
// - Verified before it is applied: git names every file by its hash, and the
//   checkout must be clean (no half-written change in app/ or desktop/). There is
//   no signing key in this source; commits are not signed (see the report in the
//   commit that added this file).
// - Restart to update: the app starts again on the newest code.
// - Update by itself (on by default): restarts only when the window has been
//   hidden or minimized for a quiet while and nothing plays (mayApply), and comes
//   back minimized. On quit there is nothing to do: the next start is the newest.
// - The previous build is kept: the last build that ran is remembered, and Go back
//   puts its app/ (checked out of git into the profile, its sha256 kept and checked
//   at every start) in front of the window from the next start on, until you go to the newest
//   again. Until that start it can be undone, and nothing here starts the app by itself.
'use strict';

const path = require('node:path');
const fs = require('node:fs/promises');
const crypto = require('node:crypto');
const { execFile, spawn } = require('node:child_process');

const CHECKING_MS = 600;
const NOTES = 3;
const QUIET_MS = 10 * 60_000;
const RUNS = ['app', 'desktop'];

/** The one rule for updating by itself: nobody is using the app and the new build is whole. */
function mayApply({ auto, ready, clean, hidden, playing, quietMs }) {
  return !!(auto && ready && clean && hidden && !playing && quietMs >= QUIET_MS);
}

/** What's new: up to three subjects, newest first, without merge noise. */
function notesFrom(log) {
  return String(log || '').split('\n').map((l) => l.trim())
    .filter((l) => l && !/^Merge (branch|remote-tracking branch|main|.* into )/i.test(l))
    .slice(0, NOTES)
    .map((l) => (l.length > 120 ? `${l.slice(0, 119).trimEnd()}…` : l));
}

function git(repo, args) {
  return new Promise((resolve, reject) => {
    execFile('git', ['-C', repo, ...args], { maxBuffer: 8 * 1024 * 1024, windowsHide: true }, (err, out) => (err ? reject(err) : resolve(String(out).trim())));
  });
}

/** sha256 over every file of a folder, by path and content, in a fixed order. */
async function hashTree(dir) {
  const h = crypto.createHash('sha256');
  async function walk(rel) {
    const entries = (await fs.readdir(path.join(dir, rel), { withFileTypes: true })).sort((a, b) => (a.name < b.name ? -1 : 1));
    for (const e of entries) {
      const r = rel ? `${rel}/${e.name}` : e.name;
      if (e.isDirectory()) await walk(r);
      else if (e.isFile()) { h.update(`${r}\0`); h.update(await fs.readFile(path.join(dir, r))); h.update('\0'); }
    }
  }
  await walk('');
  return h.digest('hex');
}

/** git archive <commit> app, unpacked into `into` (a tar stream through tar, on Linux and Windows 10+). */
function extract(repo, commit, into) {
  return new Promise((resolve, reject) => {
    const a = spawn('git', ['-C', repo, 'archive', '--format=tar', commit, 'app'], { windowsHide: true });
    const t = spawn('tar', ['-x', '-C', into], { windowsHide: true });
    a.stdout.pipe(t.stdin);
    let failed = null;
    a.on('close', (code) => { if (code) failed = new Error(`git archive ${code}`); });
    a.on('error', reject);
    t.on('error', reject);
    t.on('close', (code) => (failed || code ? reject(failed || new Error(`tar ${code}`)) : resolve()));
  });
}

/**
 * The updater for one checkout and one profile. `repo` is the checkout the app
 * runs from, `userData` the profile folder (updates.json and kept builds live there).
 */
function createUpdates({ repo, userData, now = Date.now, sleep = (ms) => new Promise((r) => setTimeout(r, ms)) }) {
  const file = path.join(userData, 'updates.json');
  const buildsDir = path.join(userData, 'builds');
  let state = { auto: true, launched: null, previous: null, pinned: null };
  let ran = null; // the kept build this session runs, gone back to at an earlier start
  let found = null; // the last check's answer
  let checking = null;

  async function load() {
    try { state = { ...state, ...JSON.parse(await fs.readFile(file, 'utf8')) }; } catch {}
    return state;
  }
  async function save() {
    await fs.mkdir(userData, { recursive: true });
    const tmp = `${file}.tmp`;
    await fs.writeFile(tmp, JSON.stringify(state, null, 2));
    await fs.rename(tmp, file);
  }
  /** The version (still-app.json) of a build, as people read it; null when git does not say. */
  const named = new Map();
  async function versionOf(commit) {
    if (!commit) return null;
    if (!named.has(commit)) {
      let v = null;
      try { v = JSON.parse(await git(repo, ['show', `${commit}:still-app.json`])).version; } catch {}
      named.set(commit, /^\d+\.\d+\.\d+$/.test(v || '') ? v : null);
    }
    return named.get(commit);
  }
  const nameThem = () => Promise.all([state.launched, state.previous, state.pinned, found?.next].map((b) => versionOf(b?.commit)));
  const buildOf = async (commit) => ({ commit, build: Number(await git(repo, ['rev-list', '--count', commit])), at: now() });
  /** True when the two commits differ in what the app runs. */
  const differs = async (a, b) => (await git(repo, ['diff', '--name-only', a, b, '--', ...RUNS])) !== '';

  /**
   * At start: which build runs (the kept one when gone back to, else the checkout's
   * newest), and the build that ran before becomes the previous one. Returns the
   * folder whose index.html the window loads.
   */
  async function launch({ newest = false } = {}) {
    await load();
    // Started with --newest: whatever was gone back to, the newest runs (a way out that needs no window).
    if (newest) state.pinned = null;
    let head = null;
    try { head = await git(repo, ['rev-parse', 'HEAD']); } catch { return { appDir: path.join(repo, 'app'), source: false }; }
    if (state.pinned) {
      const dir = path.join(buildsDir, state.pinned.commit);
      const ok = await hashTree(path.join(dir, 'app')).then((h) => h === state.pinned.sha256, () => false);
      if (ok) { ran = state.pinned; await nameThem(); return { appDir: path.join(dir, 'app'), source: true, pinned: true }; }
      // The kept copy changed or went missing: never load it; the newest runs.
      state.pinned = null;
    }
    const running = await buildOf(head);
    const last = state.launched;
    if (last?.commit && last.commit !== head && await differs(last.commit, head).catch(() => false)) {
      // Only a build that has this Updates group itself can be gone back to: from it you come back to the newest.
      const back = await git(repo, ['cat-file', '-e', `${last.commit}:app/updates-ui.js`]).then(() => true, () => false);
      state.previous = back ? last : null;
    }
    if (!last || last.commit !== head) state.launched = running;
    await save();
    await nameThem();
    return { appDir: path.join(repo, 'app'), source: true, pinned: false };
  }

  /** The running build: the kept one when gone back, else the one launched. Going back changes it at the next start. */
  const running = () => ran || state.launched;

  /** Asks the checkout for a newer build. "Checking" lasts at least CHECKING_MS. */
  function check({ hold = true } = {}) {
    if (checking) return checking;
    const started = now();
    checking = (async () => {
      try {
        const run = running();
        if (!run) throw new Error('no build');
        const head = await git(repo, ['rev-parse', 'HEAD']);
        let next = null;
        if (head !== run.commit && await differs(run.commit, head)) {
          const b = await buildOf(head);
          // What's new in words for people: the release's own notes when they are new since the running
          // build (release/whatsnew.json), else the subjects of the commits that changed what the app runs.
          const wn = async (c) => JSON.parse(await git(repo, ['show', `${c}:release/whatsnew.json`]).catch(() => 'null') || 'null');
          const [mine, theirs] = await Promise.all([wn(run.commit).catch(() => null), wn(head).catch(() => null)]);
          const fresh = theirs?.version && theirs.version !== mine?.version ? (theirs.new || []).map((i) => i?.title).filter(Boolean).join('\n') : '';
          const log = fresh || await git(repo, ['log', '--no-merges', '--format=%s', `${run.commit}..${head}`, '--', ...RUNS]).catch(() => '');
          // Whole: nothing half written in what the app runs.
          const clean = (await git(repo, ['status', '--porcelain', '--', ...RUNS])) === '';
          next = { build: b.build, commit: head, notes: notesFrom(log), clean };
        }
        found = { ok: true, next, at: now() };
        await nameThem();
      } catch (e) {
        found = { ok: false, next: null, at: now(), error: String(e.message || e) };
      }
      const wait = CHECKING_MS - (now() - started);
      if (hold && wait > 0) await sleep(wait);
      checking = null;
      return view();
    })();
    return checking;
  }

  /**
   * Update ready (still-ecosystem plans/APP-STRUCTURE.md): the running build and the
   * ready one as versions for Still Manager, x.y.z (still-app.json at that commit)
   * plus the build: { version: '0.9.24+412', ready: '0.9.25+415' | null | undefined }.
   * ready is undefined before a check or when it could not ask the checkout.
   */
  async function versions() {
    const run = running();
    if (!run) return null;
    const tag = async (commit, build) => {
      const v = await versionOf(commit);
      return v && Number.isInteger(build) ? `${v}+${build}` : null;
    };
    const version = await tag(run.commit, run.build);
    if (!found?.ok) return { version, ready: undefined };
    return { version, ready: found.next ? await tag(found.next.commit, found.next.build) : null };
  }

  /** Everything Settings shows. */
  function view() {
    const run = running();
    const prev = ran ? state.launched : state.previous;
    return {
      build: run?.build ?? null,
      version: named.get(run?.commit) ?? null,
      auto: state.auto !== false,
      checking: !!checking,
      unreachable: found ? !found.ok : false,
      // A check has answered since the start: only then may Settings say "up to date".
      checked: !!found?.ok,
      ready: found?.next ? { ...found.next, version: named.get(found.next.commit) ?? null } : null,
      pinned: !!ran,
      // Asked for, and waiting for the next start.
      goingBack: state.pinned && !ran ? { version: named.get(state.pinned.commit) ?? null } : null,
      previous: prev && prev.commit !== run?.commit ? { build: prev.build, version: named.get(prev.commit) ?? null, at: prev.at } : null,
    };
  }

  async function setAuto(on) { state.auto = !!on; await save(); return view(); }

  /** Go back: the previous build's app/, out of git into the profile, hashed; the next start loads it. */
  async function goBack() {
    const prev = state.previous;
    if (!prev || state.pinned) throw new Error('nothing to go back to');
    const dir = path.join(buildsDir, prev.commit);
    await fs.rm(dir, { recursive: true, force: true });
    await fs.mkdir(dir, { recursive: true });
    await extract(repo, prev.commit, dir);
    const sha256 = await hashTree(path.join(dir, 'app'));
    // One kept build at a time: older copies go.
    for (const name of await fs.readdir(buildsDir).catch(() => [])) if (name !== prev.commit) await fs.rm(path.join(buildsDir, name), { recursive: true, force: true });
    state.pinned = { ...prev, sha256 };
    await save();
    return view();
  }

  /** The newest again: at the next start after going back, or at once when going back still waited for it (Undo). */
  async function toNewest() { state.pinned = null; await save(); return view(); }

  return { launch, check, view, versions, setAuto, goBack, toNewest, state: () => state };
}

module.exports = { createUpdates, mayApply, notesFrom, hashTree, CHECKING_MS, QUIET_MS, NOTES };
