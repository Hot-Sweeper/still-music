// Whether the computer is busy, for the work that can wait: listening to songs (the models, about
// 1.6 GB and two cores) and measuring them. A game, an export or a build comes first, and so does
// memory: a computer short of it waits, and the models leave until there is room again.
const fs = require('node:fs');
const os = require('node:os');

const GB = 1024 ** 3;
// Room the models need before they start, and the least they leave the computer while they run.
const ROOM_TO_START = 3 * GB, ROOM_TO_STAY = 1.5 * GB;

/** Linux pressure stall information: the share of the last 10 seconds some task waited, 0 to 100. */
function pressure(kind, read = fs.readFileSync) {
  try { return +(/^some avg10=([\d.]+)/m.exec(read(`/proc/pressure/${kind}`, 'utf8'))?.[1] ?? 0); } catch { return 0; }
}
/** Memory the computer can give without swapping, in bytes. */
function available(read = fs.readFileSync) {
  if (process.platform === 'linux') {
    try { return +/^MemAvailable:\s+(\d+) kB/m.exec(read('/proc/meminfo', 'utf8'))[1] * 1024; } catch {}
  }
  return os.freemem();
}

/**
 * 'memory', 'cpu' or '' (free to work). `running`: the models are loaded already, so they need
 * less room to go on than to start. Read from the system each time, nothing kept.
 */
function busy({ running = false, read = fs.readFileSync, cores = os.availableParallelism(), load = os.loadavg()[0] } = {}) {
  if (available(read) < (running ? ROOM_TO_STAY : ROOM_TO_START) || pressure('memory', read) > 10) return 'memory';
  // Others waited for a core a fifth of the time, or more is running than there are cores.
  if (pressure('cpu', read) > 20 || load > cores * 0.75) return 'cpu';
  return '';
}

module.exports = { busy, pressure, available, ROOM_TO_START, ROOM_TO_STAY };
