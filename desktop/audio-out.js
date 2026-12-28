// What this computer is and what it plays through right now, for Still Connect's Play on menu
// (December 2026: each device and output shown as exactly as it can be: AirPods, AirPods Max,
// wired headphones, a Bluetooth speaker, a laptop, a desktop). server/connect.mjs OUT_KINDS.
const fs = require('node:fs');
const { execFile } = require('node:child_process');
const { spawnTied } = require('./tied.js');

/** laptop or desktop (tablet for a tablet's chassis), from the firmware and the battery. */
function machineKind(platform = process.platform, run = execFile) {
  if (platform === 'linux') {
    try {
      const type = +fs.readFileSync('/sys/class/dmi/id/chassis_type', 'utf8').trim();
      if (type === 30) return Promise.resolve('tablet');
      if ([8, 9, 10, 14, 31, 32].includes(type)) return Promise.resolve('laptop');
    } catch {}
    try { if (fs.readdirSync('/sys/class/power_supply').some((n) => /^BAT/i.test(n))) return Promise.resolve('laptop'); } catch {}
    return Promise.resolve('desktop');
  }
  const ask = (cmd, args, laptop) => new Promise((ok) => run(cmd, args, { timeout: 8000, windowsHide: true }, (err, out) => ok(!err && laptop(String(out)) ? 'laptop' : 'desktop')));
  if (platform === 'win32') return ask('powershell.exe', ['-NoProfile', '-Command', '(Get-CimInstance Win32_Battery | Measure-Object).Count'], (o) => +o.trim() > 0);
  if (platform === 'darwin') return ask('pmset', ['-g', 'batt'], (o) => /InternalBattery/.test(o));
  return Promise.resolve('desktop');
}

const HEADPHONE_WORDS = /head ?phones?|headset|kopfh[öo]rer|earphones?/i;
/**
 * The output from PipeWire's (or PulseAudio's) view: `sinks` and `inputs` as `pactl -f json list sinks`
 * and `list sink-inputs` give them, `name` the default sink. A virtual sink (a remap or loopback) is
 * followed to the device it feeds; the names on the way count as hints, so a sink called Headphones
 * on a line out says wired headphones. Returns { kind, name } or null.
 */
function classify(sinks, inputs, name) {
  const byName = new Map(sinks.map((s) => [s.name, s]));
  const byIndex = new Map(sinks.map((s) => [s.index, s]));
  let sink = byName.get(name);
  const hints = [];
  for (let hop = 0; sink && hop < 5; hop++) {
    const pr = sink.properties || {};
    if (pr['node.virtual'] !== 'true' && pr['device.class'] !== 'filter') break;
    hints.push(sink.description || '');
    const group = pr['node.group'];
    const feed = group && inputs.find((i) => i.properties?.['node.group'] === group);
    const next = feed && byIndex.get(feed.sink);
    if (!next || next === sink) return HEADPHONE_WORDS.test(hints.join(' ')) ? { kind: 'headphones-wired', name: hints[0] } : null;
    sink = next;
  }
  if (!sink) return null;
  const pr = sink.properties || {};
  const desc = sink.description || pr['device.description'] || '';
  const ff = String(pr['device.form_factor'] || '').toLowerCase();
  const port = (sink.ports || []).find((p) => p.name === sink.active_port);
  const bluetooth = pr['device.bus'] === 'bluetooth' || pr['device.api'] === 'bluez5' || /^bluez_/.test(sink.name || '');
  if (bluetooth) {
    const label = pr['device.alias'] || desc;
    if (/airpods max/i.test(label)) return { kind: 'airpods-max', name: label };
    if (/airpods/i.test(label)) return { kind: 'airpods', name: label };
    if (ff === 'car') return { kind: 'car', name: label };
    if (ff === 'speaker' || /speaker|boom|soundlink|\bflip\b|charge|jbl go|lautsprecher/i.test(label)) return { kind: 'speaker-bluetooth', name: label };
    if (/buds|earbuds|pods|\bwf-|in-ear/i.test(label)) return { kind: 'earbuds', name: label };
    return { kind: 'headphones', name: label };
  }
  if (/hdmi|displayport/i.test(`${sink.name} ${port?.type || ''} ${port?.name || ''}`)) {
    const tv = /\[([^\]]+)\]/.exec(desc)?.[1];
    return { kind: 'tv', name: tv || desc };
  }
  if (port?.type === 'Headphones' || /headphones/i.test(port?.name || '') || ff === 'headphone' || ff === 'headset' || HEADPHONE_WORDS.test(hints.join(' '))) {
    return { kind: 'headphones-wired', name: hints[0] || desc };
  }
  return { kind: 'speaker', name: desc };
}

/** The default output now, or null where it cannot be read (no pactl, Windows, macOS). */
function readOut(run = execFile) {
  if (process.platform !== 'linux') return Promise.resolve(null);
  const pactl = (args) => new Promise((ok) => run('pactl', args, { timeout: 5000, maxBuffer: 8 * 1024 * 1024 }, (err, out) => ok(err ? null : String(out))));
  return Promise.all([pactl(['-f', 'json', 'list', 'sinks']), pactl(['-f', 'json', 'list', 'sink-inputs']), pactl(['get-default-sink'])]).then(([s, i, d]) => {
    try { return s && d ? classify(JSON.parse(s), i ? JSON.parse(i) : [], d.trim()) : null; } catch { return null; }
  });
}

/** Calls `tell(out)` now and whenever the output changes (a sink added, removed or chosen). Returns stop(). */
function watchOut(tell) {
  let last = '', timer = 0, child = null, stopped = false;
  const look = () => readOut().then((o) => { const k = JSON.stringify(o); if (k !== last) { last = k; tell(o); } });
  const soon = () => { clearTimeout(timer); timer = setTimeout(look, 400); };
  look();
  if (process.platform === 'linux') {
    const start = () => {
      if (stopped) return;
      // Tied to this process (tied.js): it ends with the app, however the app ends.
      try { child = spawnTied('pactl', ['subscribe'], { stdio: ['pipe', 'pipe', 'ignore'] }); } catch { return; }
      child.on('error', () => {});
      child.stdout.on('data', (d) => { if (/'(change|new|remove)' on (sink|server|card)/.test(String(d))) soon(); });
      child.on('close', () => { child = null; if (!stopped) setTimeout(start, 5000); });
    };
    start();
  }
  return () => { stopped = true; clearTimeout(timer); child?.stop(); };
}

module.exports = { machineKind, classify, readOut, watchOut };
