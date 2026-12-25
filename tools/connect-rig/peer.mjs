// An ideal phone for the rig: no audio, its sound exactly where the shared clock says.
// Same machine as the home, so its Date.now() is the home's clock.
import { randomUUID } from 'node:crypto';
export function peer(base, token, id = 'phone-rig-0001') {
  const run = randomUUID().replace(/-/g, '').slice(0, 12);
  const events = [];
  const waiters = [];
  const ctl = new AbortController();
  const P = { id, run, events, session: null, claims: [] };
  const call = async (method, route, body) => {
    const r = await fetch(base + route, { method, headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' }, body: body ? JSON.stringify(body) : undefined });
    const j = await r.json().catch(() => null);
    return { status: r.status, body: j };
  };
  P.call = call;
  P.report = (body) => call('PUT', '/api/session', { id, run, name: 'Rig phone', kind: 'phone', ...body });
  P.command = (body) => call('POST', '/api/command', { from: id, ...body });
  P.next = (pred, ms = 8000) => new Promise((ok, fail) => {
    const hit = events.find((e) => !e.used && pred(e));
    if (hit) { hit.used = true; return ok(hit); }
    const w = { pred, ok, timer: setTimeout(() => { waiters.splice(waiters.indexOf(w), 1); fail(new Error('timeout')); }, ms) };
    waiters.push(w);
  });
  // As receiver: a transfer with a proposal gets an ideal timed claim at the proposed time.
  P.onCommand = null;
  (async () => {
    const q = new URLSearchParams({ t: token, id, run, name: 'Rig phone', kind: 'phone' });
    const r = await fetch(`${base}/api/live?${q}`, { signal: ctl.signal });
    const dec = new TextDecoder(); let buf = '';
    for await (const chunk of r.body) {
      buf += dec.decode(chunk, { stream: true });
      let i;
      while ((i = buf.indexOf('\n\n')) >= 0) {
        const block = buf.slice(0, i); buf = buf.slice(i + 2);
        let event = 'message', data = '';
        for (const l of block.split('\n')) { if (l.startsWith('event:')) event = l.slice(6).trim(); else if (l.startsWith('data:')) data += l.slice(5).trim(); }
        if (!data) continue;
        const d = JSON.parse(data);
        const e = { event, d, at: Date.now() };
        if (event === 'session') P.session = d.session;
        events.push(e);
        if (event === 'command' && P.onCommand) P.onCommand(d);
        for (const w of waiters.slice()) if (w.pred(e)) { e.used = true; clearTimeout(w.timer); waiters.splice(waiters.indexOf(w), 1); w.ok(e); break; }
      }
    }
  })().catch((e) => { if (e.name !== 'AbortError') console.error('peer line', e); });
  P.close = () => ctl.abort();
  return P;
}
