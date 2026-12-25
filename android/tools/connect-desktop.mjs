// A stand-in for the desktop in Still Connect tests (ConnectLiveTest): opens
// a live line to a home as a computer, prints every event it hears as one
// JSON line on stdout, and does what each JSON line on stdin says:
//   {"do":"report","body":{...}}   PUT /api/session as this computer
//   {"do":"command","body":{...}}  POST /api/command from this computer
//   {"do":"library","since":42}   read the library after a live event
//   {"do":"changes","body":{...}} send a playlist change
//   {"do":"loads","mode":"ignore"|"refuse"|"play"}   older desktop or unplayable song
//   {"do":"close"}                 closes the line and exits (a closed app)
// Usage: node connect-desktop.mjs <home base> <token> [id] [name]
import readline from 'node:readline';
import { randomUUID } from 'node:crypto';

const [base, token, id = 'desk-test-0001', name = 'Test Desktop'] = process.argv.slice(2);
const say = (o) => process.stdout.write(JSON.stringify(o) + '\n');
const ctl = new AbortController();
const run = randomUUID();
let mine = false, volume = 0.8, loads = 'play';

// Deterministic second output for ConnectFadeTest. Its clock and output
// delay are independent of Android. Evaluate its gain in presentation time,
// with both ends normalized to the same solo power at their own speakers.
if (base === '--handoff') {
  let input = '';
  for await (const chunk of process.stdin) input += chunk;
  const { incoming, claim, frames, sentAt, start, pos } = JSON.parse(input);
  const t = claim.handoff.at;
  const receipt = sentAt + 113, latency = 127;
  const errors = [], levels = [];
  for (const [time, phoneGain, code] of frames) {
    // When receiving, the desktop starts its output early by its route delay.
    // When sending, its existing playback head runs on from the original sample.
    const deskPos = incoming ? pos + (time - start) : claim.pos * 1000 + (time - claim.posAt);
    const scheduled = time - latency >= receipt;
    const k = scheduled ? Math.max(0, Math.min(1, (time - t) / 1200)) : 0;
    const deskGain = incoming ? Math.cos(k * Math.PI / 2) : Math.sin(k * Math.PI / 2);
    levels.push(10 * Math.log10(phoneGain ** 2 + deskGain ** 2));
    if (time >= t && time < t + 1200) errors.push(Math.abs(code - deskPos));
  }
  say({ low: Math.min(...levels), high: Math.max(...levels), error: Math.max(...errors), overlap: errors.length });
  process.exit(0);
}

let state = {};

async function report(body) {
  if (body.queue && !body.entryIds) body.entryIds = body.queue.map(() => randomUUID());
  // Keep the computer's own queue, including the boundary between the list and autoplay.
  const snapshot = { ...(body.claim ? {} : state), ...body };
  if (body.claim) Object.assign(body, { autoFrom: snapshot.autoFrom ?? null, web: snapshot.web ?? {}, order: snapshot.order ?? null });
  const ok = await call('PUT', '/api/session', { id, run, name, kind: 'computer', ...body });
  if (ok) {
    state = snapshot;
    mine = true;
    if (Number.isFinite(body.volume)) volume = body.volume;
  }
}

// The same splice points as app.js moveInQueue, unqueue, playNext and addToQueue.
// Keep the copy IDs alongside the songs. Never change the current song or its place.
async function editQueue(d) {
  const { queue: songs, entryIds: keys, qi } = state;
  const reject = () => report({ editId: d.editId, queueOk: false });
  if (!keys || !songs[qi] || Date.now() - d.now >= 2500) return reject();
  const queue = songs.slice(), entryIds = keys.slice();
  let autoFrom = state.autoFrom ?? Infinity;
  const web = { ...state.web };
  if (d.op === 'move' || d.op === 'remove') {
    const from = entryIds.indexOf(d.entry);
    if (from <= qi) return reject();
    const [song] = queue.splice(from, 1);
    entryIds.splice(from, 1);
    if (from < autoFrom) autoFrom--;
    if (d.op === 'move') {
      const after = d.after === null ? qi : entryIds.indexOf(d.after);
      if (after < qi) return reject();
      const to = after + 1;
      queue.splice(to, 0, song);
      entryIds.splice(to, 0, d.entry);
      if (to <= autoFrom) autoFrom++;
    }
  } else if (d.op === 'playNext' || d.op === 'add') {
    if (entryIds.includes(d.editId)) return reject();
    const to = d.op === 'playNext' ? qi + 1 : Math.max(qi + 1, Math.min(autoFrom, queue.length));
    queue.splice(to, 0, d.id);
    entryIds.splice(to, 0, d.editId);
    autoFrom++;
    Object.assign(web, d.web);
  } else return reject();
  const next = queue[qi + 1] ?? (state.repeat ? queue[0] : null);
  say({ applied: d.editId, queue, next });
  await report({ queue, entryIds, qi, track: queue[qi], autoFrom: Number.isFinite(autoFrom) ? autoFrom : null,
    web, editId: d.editId, queueOk: true });
}

async function apply(event, d) {
  if (event === 'session' || event === 'patch') mine = (d.session ?? d.patch)?.device?.id === id;
  if (!mine || event !== 'command') return;
  if (d.action === 'queue') return editQueue(d);
  if (d.action === 'next' && state.queue) {
    const qi = state.qi + 1 < state.queue.length ? state.qi + 1 : state.repeat ? 0 : -1;
    if (qi >= 0) await report({ qi, track: state.queue[qi], pos: 0, playing: true });
  }
  if (d.action === 'volume') {
    const v = Number.isFinite(d.value) ? d.value : volume + d.step;
    if (Number.isFinite(v)) await report({ volume: Math.round(Math.min(1, Math.max(0, v)) * 100) / 100 });
  }
  if (d.action === 'load') {
    const { qi, ctx, shuffle, web, loadId } = d;
    if (loads === 'ignore') return;
    if (loads === 'refuse') return report({ playing: false, loadId });
    const queue = d.queue.slice();
    const track = queue[qi];
    if (shuffle) {
      queue.splice(qi, 1);
      for (let i = queue.length - 1; i > 0; i--) {
        const j = Math.floor(Math.random() * (i + 1));
        [queue[i], queue[j]] = [queue[j], queue[i]];
      }
      queue.unshift(track);
    }
    await report({ queue, track, qi: shuffle ? 0 : qi, ctx, shuffle, web, order: null, autoFrom: null,
      pos: 0, dur: web[track]?.duration || 200, playing: true, volume, loadId });
  }
}

async function live() {
  const q = new URLSearchParams({ t: token, id, run, name, kind: 'computer' });
  const r = await fetch(`${base}/api/live?${q}`, { signal: ctl.signal });
  say({ open: r.status });
  const dec = new TextDecoder();
  let buf = '';
  for await (const chunk of r.body) {
    buf += dec.decode(chunk, { stream: true });
    let i;
    while ((i = buf.indexOf('\n\n')) >= 0) {
      const block = buf.slice(0, i);
      buf = buf.slice(i + 2);
      let event = 'message', data = '';
      for (const l of block.split('\n')) {
        if (l.startsWith('event:')) event = l.slice(6).trim();
        else if (l.startsWith('data:')) data += l.slice(5).trim();
      }
      if (data) {
        const d = JSON.parse(data);
        say({ event, data: d });
        await apply(event, d);
      }
    }
  }
}

async function call(method, route, body) {
  const r = await fetch(base + route, { method, headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' }, body: JSON.stringify(body) });
  say({ reply: route, status: r.status, body: await r.json().catch(() => null) });
  return r.ok;
}

readline.createInterface({ input: process.stdin }).on('line', (line) => {
  const m = JSON.parse(line);
  if (m.do === 'loads') { loads = m.mode; say({ loads }); }
  if (m.do === 'report') report(m.body);
  if (m.do === 'library') call('GET', '/api/library?since=' + m.since);
  if (m.do === 'changes') call('POST', '/api/changes', m.body);
  if (m.do === 'command') call('POST', '/api/command', { from: id, ...m.body });
  if (m.do === 'close') { ctl.abort(); setTimeout(() => process.exit(0), 100); }
});
live().catch((e) => { if (e.name !== 'AbortError') say({ error: String(e) }); });
