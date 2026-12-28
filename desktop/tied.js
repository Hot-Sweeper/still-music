// Nothing of the app outlives it (Linux). Seen in December 2026: after the main process ended
// hard, its GPU process, network service, a renderer and `pactl subscribe` ran on for days,
// together over a gigabyte of video memory.
//
// Why: a program started from the main process with Node's spawn() gets a copy of every file
// the main process holds open, and Chromium's channels to its helpers are among them. The
// helpers end when their channel closes; with `pactl subscribe` holding a copy, it never did.
// And pactl itself never noticed: it writes only when a sound device changes, and it ignores a
// closed pipe.
//
// So a program that runs as long as the app does is started tied (spawnTied): a small shell
// starts it and waits on a pipe only the main process writes to. When the main process ends,
// however it ends, the pipe closes and the shell ends the program, and the copies go with it.
// A start also clears what an earlier start of this same profile left behind (leftovers).
const fs = require('node:fs');
const path = require('node:path');
const { spawn } = require('node:child_process');

// "$@" is the program and its arguments. Its input is the tie; the program gets none of it.
const TIE = [
  'exec 3<&0 </dev/null',
  '"$@" 3<&- &',
  'p=$!',
  '{ read -r _ <&3; kill $p; } >/dev/null 2>&1 &',
  'r=$!',
  'exec 3<&-',
  'wait $p; s=$?',
  'kill $r 2>/dev/null',
  'exit $s',
].join('\n');

/**
 * Starts `cmd args` so that it ends with this process. Like spawn(), with the program's output
 * on `child.stdout`; `child.stop()` ends it (child.kill() would end only the shell).
 * Elsewhere than Linux a plain spawn, where no such copies are made.
 */
function spawnTied(cmd, args = [], opts = {}, run = spawn) {
  if (process.platform !== 'linux') {
    const child = run(cmd, args, opts);
    child.stop = () => child.kill();
    return child;
  }
  const out = opts.stdio?.[1] ?? 'pipe', err = opts.stdio?.[2] ?? 'ignore';
  const child = run('/bin/sh', ['-c', TIE, 'still-tie', cmd, ...args], { ...opts, stdio: ['pipe', out, err] });
  child.stdin?.on('error', () => {});
  child.stop = () => { child.stdin?.destroy(); };
  return child;
}

function readProcs(proc = '/proc') {
  const all = new Map();
  for (const name of fs.readdirSync(proc)) {
    if (!/^\d+$/.test(name)) continue;
    try {
      const stat = fs.readFileSync(path.join(proc, name, 'stat'), 'utf8');
      const ppid = +stat.slice(stat.lastIndexOf(')') + 2).split(' ')[1];
      const args = fs.readFileSync(path.join(proc, name, 'cmdline'), 'utf8').split('\0').filter(Boolean);
      let exe = '';
      try { exe = fs.readlinkSync(path.join(proc, name, 'exe')); } catch {}
      all.set(+name, { pid: +name, ppid, args, exe: exe.replace(/ \(deleted\)$/, '') });
    } catch {} // gone meanwhile, or not ours to read
  }
  return all;
}

/** Whether one of the process's open files lies in `dir`. */
function holdsIn(pid, dir, proc = '/proc') {
  try {
    const fds = path.join(proc, String(pid), 'fd');
    return fs.readdirSync(fds).some((fd) => { try { return fs.readlinkSync(path.join(fds, fd)).startsWith(dir + path.sep); } catch { return false; } });
  } catch { return false; }
}

/**
 * What an earlier start of this profile left running after its main process ended: Chromium's
 * helpers that name this very profile (--user-data-dir), what they started (the broker), and a
 * `pactl subscribe` of an older version that holds files of this profile open. Only processes
 * with no living main process above them, and never this start's own. Pids, from /proc.
 */
function leftovers({ userData, self = process.pid, proc = '/proc' }) {
  const all = readProcs(proc);
  const flag = `--user-data-dir=${userData}`;
  const kids = new Map();
  for (const p of all.values()) (kids.get(p.ppid) || kids.set(p.ppid, []).get(p.ppid)).push(p.pid);
  const under = (root) => { const out = [root]; for (let i = 0; i < out.length; i++) out.push(...(kids.get(out[i]) || [])); return out; };
  const ours = new Set(under(self));
  const helper = (p) => p.args.includes(flag) && p.args.some((a) => a.startsWith('--type='));
  // A main process: Electron's binary with no --type (its helpers always have one).
  const isMain = (p, exe) => !!p && !p.args.some((a) => a.startsWith('--type=')) && !!exe && p.exe === exe;
  const mainAbove = (p, exe) => {
    for (let q = all.get(p.ppid), n = 0; q && n < 64; q = all.get(q.ppid), n++) if (isMain(q, exe)) return true;
    return false;
  };
  const found = new Set();
  for (const p of all.values()) {
    if (ours.has(p.pid)) continue;
    if (helper(p)) {
      if (mainAbove(p, p.exe)) continue;
      for (const pid of under(p.pid)) if (!ours.has(pid)) found.add(pid);
    } else if (path.basename(p.args[0] || '') === 'pactl' && p.args[1] === 'subscribe' && !p.args[2]) {
      const parent = all.get(p.ppid);
      if (parent && !parent.args.some((a) => a.startsWith('--type=')) && parent.exe === process.execPath) continue;
      if (holdsIn(p.pid, userData, proc)) found.add(p.pid);
    }
  }
  return [...found];
}

/** Ends what leftovers() finds: asked first, made after 2 seconds. Returns the pids. */
function clearLeftovers({ userData, log = console, kill = process.kill.bind(process), wait = 2000, ...more }) {
  if (process.platform !== 'linux') return [];
  let pids = [];
  try { pids = leftovers({ userData, ...more }); } catch { return []; }
  if (!pids.length) return [];
  log.warn?.(`still music: ending ${pids.length} process(es) an earlier start left behind`);
  for (const pid of pids) { try { kill(pid, 'SIGTERM'); } catch {} }
  setTimeout(() => { for (const pid of pids) { try { kill(pid, 0); kill(pid, 'SIGKILL'); } catch {} } }, wait).unref?.();
  return pids;
}

module.exports = { spawnTied, leftovers, clearLeftovers, TIE };
