// Still Connect: one listening session for all your devices, like Spotify's.
//
// The home keeps what you are listening to (the song, where you are in it,
// the queue, shuffle and repeat) and which device plays it. Every device that
// is open keeps one live line to the home (server-sent events) and hears every
// change at once; through the same line it takes commands (play, pause, next,
// seek, play here) from your other devices.
//
//   GET  /api/live?t=…&id=…&name=…&kind=phone|tablet|laptop|desktop|watch|computer&run=…&out=…
//        `kind` is what the device is (computer: an older one that does not say);
//        `out` (optional, JSON { kind, name }) what it plays through now, one of
//        OUT_KINDS (the device's own speaker: leave it out or say speaker).
//        event stream: `hello` { you, now }, then `session` (the whole session)
//        and `devices` (who is open), and later `patch` (what changed),
//        `devices` again and `command` (for this device only). A comment line
//        every 20 s keeps the line open through proxies; `beat` (optional, seconds,
//        20 to 300) asks for fewer while no other device is open: a phone on a
//        tailnet whose radio stays busy for 45 s after every packet asks for 120.
//   GET  /api/clock                   { now } for low-cost round trips, see docs/connect-clock.md
//   GET  /api/session                 { session, devices, now }
//   PUT  /api/session { ...fields, claim? }
//        the device that plays reports what changed. Another device has to
//        claim the session first (claim: true, when you start playing there);
//        until then its reports are turned away (409), so a device that was
//        just paused from elsewhere can't overwrite the newer state. The answer
//        says `line`: whether that device (that run) has a live line open here,
//        so one still waiting on a line the home no longer has opens a new one.
//        New picks can use pausedAt (start of this pause on the home clock, ms)
//        and idle (optional seconds since input on the player). See docs/connect-routing.md.
//        A report may leave out what did not change (queue, ctx, order,
//        autoFrom, web); when its song is not in the queue kept here, the
//        answer says { need: 'full' } and the device sends everything again.
//   PUT  /api/device { id, run?, out }  what this device plays through changed (headphones
//        plugged in, AirPods connected): every line of it takes `out`, and `devices` goes out again.
//   POST /api/command { to, run?, action, value }
//        play | pause | toggle | next | prev | seek (value: seconds) |
//        shuffle | repeat (value: 1 on, 0 off; from a device that does not play) |
//        volume (value: absolute 0..1, or step: relative -1..1) |
//        load (replace the owner’s queue: loadId, queue, qi, ctx, shuffle, web, play: true) |
//        queue (editId, op: move entry after another entry or null for next, remove entry, playNext/add id) |
//        transfer (start playing on `to` from where the session is) |
//        sound (a song's own sound, adjust.js, heard on `to` while a remote
//        moves its controls: { song, adjust, live }; `live` while a finger
//        still moves, the last one without it. Kept by the device that made
//        it and synced like any change; this only makes it heard at once)
//
// One device can be open twice under one id (its profile copied: a test copy,
// a backup put back on another machine). Each start of the app names itself
// with a `run` of its own, on its line and in its reports, and the home keeps
// the copies apart: the session's `device` carries the run that plays, only
// that run reports without claiming, commands go to that run, and a copy is
// told of the other's changes like any other device. (Devices that send no
// run are kept apart by id alone, as before.)
//
// The session: { v: 1, track, meta, queue, qi, ctx, order, autoFrom, shuffle,
// repeat, pos, rate?, dur, playing, volume?, at, web, mood?, device: { id, name, kind }, seq }.
// `mood` (optional, docs/mood.md) is the session's last events as the player knows them,
// [{ id, how }] with how picked, heard or skipped, at most 20, oldest first; it goes
// along when another device takes the music, and null when a player sends none. `meta`
// is the song itself as the playing device knows it ({ id, title, artist, album,
// duration, hasCover }), so a device without it in its library still shows
// it. `seq` grows by one with every change: a device that sees it jump has
// missed one and asks for the whole session (GET /api/session). `pos` is the
// audible place in seconds at `at` (home time, ms). While playing it is now
// pos + max(0, now - at) * rate / 1000 (default rate 1). Every event carries the home's
// `now`, so devices can correct for their own clocks. `web` describes songs in
// the queue that are only being listened to (previews from a music source,
// "<prefix>:<id>", each with its source id under its prefix key).

import { randomUUID } from 'node:crypto';
import fsp from 'node:fs/promises';
import path from 'node:path';
import { cleanAdjust } from '../app/adjust.js';

const FIELDS = ['track', 'meta', 'queue', 'qi', 'ctx', 'order', 'autoFrom', 'shuffle', 'repeat', 'pos', 'dur', 'playing', 'web', 'mood'];
/** A start of the app (see above): a short word, or nothing from an older device. */
const runOf = (v) => (typeof v === 'string' && /^[\w-]{4,64}$/.test(v) ? v : null);
const ACTIONS = ['play', 'pause', 'toggle', 'next', 'prev', 'seek', 'shuffle', 'repeat', 'volume', 'load', 'queue', 'transfer', 'handoff', 'sound'];
/** Seconds between the live line's comments: 20 unless the device asks for more, at most 300. */
export const beatOf = (v) => { const n = Number(v); return Number.isFinite(n) && n > 20 ? Math.min(300, Math.round(n)) : 20; };
const rateOf = v => Number.isFinite(v) && v >= 0.25 && v <= 4 ? v : 1;
const validVolume = v => Number.isFinite(v) && v >= 0 && v <= 1;

/** A song as a device describes it: a few short words, nothing else. */
export function cleanMeta(m) {
  if (!m || typeof m !== 'object' || typeof m.id !== 'string') return null;
  const str = (v) => (typeof v === 'string' ? v.slice(0, 300) : '');
  const duration = Number(m.duration);
  return { id: m.id.slice(0, 200), title: str(m.title), artist: str(m.artist), album: str(m.album), duration: Number.isFinite(duration) && duration > 0 ? duration : 0, hasCover: m.hasCover === true };
}

/** The mood of the session (docs/mood.md): its last events, { id, how, w? } with how picked, heard or skipped and w how strongly (.25 to 1.8, left out for 1), at most 20, oldest first. */
const HOWS = new Set(['picked', 'heard', 'skipped']);
export function cleanMood(m) {
  if (!Array.isArray(m)) return null;
  return m.slice(-20).filter((e) => e && typeof e.id === 'string' && e.id && e.id.length <= 200 && HOWS.has(e.how)).map(({ id, how, w }) => ({ id, how, ...(Number.isFinite(w) && w >= .25 && w <= 1.8 && w !== 1 ? { w } : {}) }));
}

// A queue slot has its own identity, even when two slots play the same track.
function validEntries(queue, entries) {
  return Array.isArray(queue) && Array.isArray(entries) && queue.length === entries.length
    && entries.every(runOf) && new Set(entries).size === entries.length;
}

function cleanWeb(queue, previews) {
  const web = {};
  for (const id of new Set(queue)) {
    const w = previews?.[id];
    if (!w || !/^[a-z][a-z0-9]{1,7}:.+/.test(id)) continue;
    // Only descriptive fields. In particular never forward a local file path to the desktop.
    const { title, artist, album, duration } = cleanMeta({ ...w, id });
    web[id] = { sid: id.slice(id.indexOf(':') + 1), title, artist, album, duration,
      art: typeof w.art === 'string' && /^https?:\/\//i.test(w.art) ? w.art.slice(0, 2048) : null };
  }
  return web;
}

const KINDS = new Set(['phone', 'tablet', 'laptop', 'desktop', 'watch', 'computer']);
function deviceKind(kind, fallback = 'computer') {
  return KINDS.has(kind) ? kind : fallback;
}
/** What a device plays through (December 2026: the Play on menu shows each one as exactly as it can). */
export const OUT_KINDS = ['speaker', 'airpods', 'airpods-max', 'earbuds', 'headphones', 'headphones-wired', 'speaker-bluetooth', 'car', 'hearing-aid', 'tv'];
export function cleanOut(out) {
  if (typeof out === 'string') { try { out = JSON.parse(out); } catch { return null; } }
  if (!out || !OUT_KINDS.includes(out.kind)) return null;
  return { kind: out.kind, ...(typeof out.name === 'string' && out.name.trim() ? { name: out.name.trim().slice(0, 60) } : {}) };
}

export async function createConnect({ data, writeAtomic, readBody, send }) {
  const FILE = path.join(data, 'session.json');
  // Only what was playing: one that cannot be read is no reason not to start.
  let session = await fsp.readFile(FILE, 'utf8').then(JSON.parse).catch(() => null);
  // Whatever was playing when the home stopped is paused now, at its place.
  if (session?.playing) Object.assign(session, settle(session), { playing: false, pausedAt: session.at });
  // Older saves only had the last sample time. Pin it before a volume report can move it.
  if (session && !session.playing) session.pausedAt ??= session.at;
  const lines = new Map(); // device id -> [{ res, name, kind, run }]

  let saveTimer = null;
  const write = () => writeAtomic(FILE, JSON.stringify(session)).catch((e) => console.error('session not saved', e));
  const save = () => { clearTimeout(saveTimer); saveTimer = setTimeout(write, 1500); };

  /** Where the song is now, from where it was at `at`. */
  function settle(s) {
    const at = Date.now();
    if (!s?.playing) return { pos: s?.pos || 0, at };
    const pos = (s.pos || 0) + Math.max(0, at - (s.at || at)) * rateOf(s.rate) / 1000;
    return { pos: s.dur ? Math.min(pos, s.dur) : pos, at };
  }
  // Only an accepted claim starts a fade. A transfer or a receiver's revised
  // estimate is advisory. Neither a timer nor a lost command can mute the owner.
  function plan(at, id = randomUUID()) {
    const { device, pos, rate } = session;
    return { id, from: device.id, run: device.run || '', at,
      pos: Math.round(pos * 1000 + (at - session.at) * rateOf(rate)) / 1000 };
  }

  const deviceList = () => [...lines].map(([id, ls]) => ({ id, name: ls[0].name, kind: ls[0].kind, ...(ls[0].out ? { out: ls[0].out } : {}) }));
  function emit(res, event, body) { res.write(`event: ${event}\ndata: ${JSON.stringify({ ...body, now: Date.now() })}\n\n`); }
  /** To every line but the sender's: `except` { id, run }; without a run, every line of that id. */
  function broadcast(event, body, except) {
    for (const [id, ls] of lines) for (const l of ls) if (!except || id !== except.id || (except.run && l.run !== except.run)) emit(l.res, event, body);
  }

  function open(req, res, url, cors, me) {
    const id = String(url.searchParams.get('id') || '').slice(0, 64);
    if (!/^[\w-]{6,64}$/.test(id)) return send(res, 400, 'Say which device this is.', cors);
    const name = String(url.searchParams.get('name') || 'Device').slice(0, 60);
    const kind = deviceKind(url.searchParams.get('kind'));
    res.writeHead(200, { 'content-type': 'text/event-stream', 'cache-control': 'no-cache', connection: 'keep-alive', 'x-accel-buffering': 'no', ...cors });
    res.flushHeaders?.();
    const run = runOf(url.searchParams.get('run'));
    const out = cleanOut(url.searchParams.get('out'));
    const line = { res, name, kind, run, ...(out ? { out } : {}) };
    const fresh = !lines.has(id);
    if ((lines.get(id) || []).some((l) => l.run && run && l.run !== run)) console.warn(`Still Connect: "${name}" (${id}) is open twice, a copy of one profile; the copies are kept apart`);
    lines.set(id, [...(lines.get(id) || []), line]);
    // A restarted phone should not control its own dead run as a remote. An open
    // copy of the same installation, however, really is another player.
    const previous = session?.device;
    const resumedRun = previous?.id === id && previous.run && !lines.get(id).some(l => l.run === previous.run)
      ? previous.run : undefined;
    emit(res, 'hello', { you: id, owner: me, resumedRun });
    emit(res, 'session', { session });
    emit(res, 'devices', { devices: deviceList() });
    if (fresh || out) broadcast('devices', { devices: deviceList() }, { id });
    // A slow beat only while no other device is open: with one there, a line that died has to show soon.
    const beats = Math.round(beatOf(url.searchParams.get('beat')) / 20);
    let quiet = 0;
    const beat = setInterval(() => {
      if (++quiet < beats && lines.size < 2) return;
      quiet = 0;
      res.write(': still here\n\n');
    }, 20000);
    req.on('close', () => {
      clearInterval(beat);
      const left = (lines.get(id) || []).filter((l) => l !== line);
      if (left.length) lines.set(id, left);
      else lines.delete(id);
      // The device that was playing went away (that copy of it, when it names its run): the session waits, paused at its place.
      const run = session?.device?.run;
      if (session?.device?.id === id && session.playing && !left.some((l) => !run || l.run === run)) {
        Object.assign(session, settle(session), { playing: false, pausedAt: Date.now() });
        session.seq = (session.seq || 0) + 1;
        save();
        broadcast('patch', { patch: { pos: session.pos, at: session.at, playing: false, pausedAt: session.pausedAt, seq: session.seq, device: session.device } });
      }
      if (!left.length) broadcast('devices', { devices: deviceList() });
    });
  }

  /** A device plays through something else now: its lines take it, everyone hears. */
  async function deviceOut(req, res, cors) {
    const body = JSON.parse((await readBody(req, 4096)).toString() || '{}');
    const id = String(body.id || '');
    const ls = lines.get(id);
    if (!ls) return send(res, 404, 'That device is not open.', cors);
    const run = runOf(body.run);
    const out = cleanOut(body.out);
    let changed = false;
    for (const l of ls) {
      if (run && l.run && l.run !== run) continue;
      if (JSON.stringify(l.out || null) === JSON.stringify(out)) continue;
      if (out) l.out = out; else delete l.out;
      changed = true;
    }
    if (changed) {
      broadcast('devices', { devices: deviceList() });
      // The device that plays shows it in everyone's device button too.
      if (session?.device?.id === id && (!run || !session.device.run || session.device.run === run)) {
        if (out) session.device.out = out; else delete session.device.out;
        session.seq = (session.seq || 0) + 1;
        save();
        broadcast('patch', { patch: { device: session.device, seq: session.seq } });
      }
    }
    return send(res, 200, { out }, cors);
  }

  async function report(req, res, cors) {
    const body = JSON.parse((await readBody(req, 2 * 1024 * 1024)).toString() || '{}');
    const id = String(body.id || '');
    if (!/^[\w-]{6,64}$/.test(id)) return send(res, 400, 'Say which device this is.', cors);
    const run = runOf(body.run);
    const holder = session?.device;
    // Another copy of this device plays (same id, another run, its line still open): it is another device.
    const copy = holder?.id === id && !!holder.run && !!run && holder.run !== run && (lines.get(id) || []).some((l) => l.run === holder.run);
    const mine = !holder || (holder.id === id && !copy);
    if (!mine && !body.claim) return send(res, 409, { error: copy ? 'Another copy of this device is playing.' : 'Another device is playing.', session }, cors);
    const patch = {};
    let handoff;
    if ('handoff' in body) {
      const h = body.handoff;
      const now = Date.now();
      if (!body.claim || !runOf(h?.id) || !Number.isSafeInteger(h.at) || !Number.isFinite(h.pos)
          || !Number.isFinite(body.pos) || !Number.isFinite(body.posAt) || body.playing !== true || body.handoffV !== 1)
        return send(res, 400, 'Send a timed, playing claim.', cors);
      const incoming = body.pos + (h.at - body.posAt) * rateOf(body.rate) / 1000;
      const outgoing = session?.playing ? plan(h.at, h.id).pos : NaN;
      // The old clock must still be running on the exact same device and song.
      // Refuse a late or misaligned claim before changing any ownership.
      if (mine || !session.playing || session.handoffV !== 1 || h.from !== holder.id || h.run !== (holder.run || '')
          || body.track !== session.track || Math.abs(rateOf(body.rate) - rateOf(session.rate)) > 0.0001
          || h.at < now + 100 || h.at > now + 1200 || Math.abs(body.posAt - now) >= 5000
          || !Number.isFinite(outgoing) || h.pos < 0 || body.pos < 0
          || Math.max(outgoing, incoming, h.pos) - Math.min(outgoing, incoming, h.pos) > .0201
          || (session.dur > 0 && h.pos + 1.2 * rateOf(session.rate) >= session.dur))
        return send(res, 409, 'The handoff needs a new start.', cors);
      handoff = { id: h.id, from: h.from, run: h.run, at: h.at, pos: h.pos };
    }
    if ('handoffV' in body || !mine || body.claim || holder?.run !== (run ?? undefined))
      patch.handoffV = body.handoffV === 1 ? 1 : 0;
    for (const k of FIELDS) if (k in body) patch[k] = body[k];
    // A replacement queue without keys (an older player) invalidates all previous keys.
    if ('queue' in patch) patch.entryIds = validEntries(patch.queue, body.entryIds) ? body.entryIds : null;
    // A legacy position report starts a normal-speed clock. A metadata-only
    // update continues the previous clock, settling at its old rate first.
    if ('pos' in patch || 'rate' in body || !mine || holder?.run !== (run ?? undefined)) patch.rate = rateOf(body.rate);
    // Volume belongs to the player, never carry it across owners or app starts.
    if (validVolume(body.volume)) patch.volume = body.volume;
    else if (holder && (holder.id !== id || holder.run !== (run ?? undefined))) patch.volume = null;
    if ('meta' in patch) patch.meta = cleanMeta(patch.meta);
    if ('mood' in patch) patch.mood = cleanMood(patch.mood);
    const line = lines.get(id)?.[0];
    const device = { id, name: String(body.name || line?.name || session?.device?.name || 'Device').slice(0, 60), kind: deviceKind(body.kind, line?.kind), ...(run ? { run } : {}), ...(line?.out ? { out: line.out } : {}) };
    // A report without a place carries on from the last one.
    const before = session ? { ...session, ...('pos' in patch ? {} : settle(session)) } : {};
    // Anchor playback to the sample time on the home clock, before the network trip.
    const now = Date.now();
    const at = 'pos' in patch && Number.isFinite(body.posAt) && Math.abs(body.posAt - now) < 5000
      ? Math.round(body.posAt) : now;
    // A seek or rocker press changes at, never the start of the pause. Ignore client clocks.
    const newPlayer = holder?.id !== id || holder?.run !== device.run;
    // The mood belongs to the device that plays: one that sends none (an older one) takes none over.
    if (newPlayer && !('mood' in patch)) patch.mood = null;
    if (newPlayer || 'playing' in patch) {
      patch.pausedAt = (patch.playing ?? before.playing) ? null
        : newPlayer || before.playing ? now : before.pausedAt ?? before.at ?? now;
    }
    // Optional seconds since input. A partial report can omit it, a new player cannot inherit it.
    if (newPlayer || 'idle' in body) patch.idle = Number.isSafeInteger(body.idle) && body.idle >= 0 ? body.idle : null;
    session = { v: 1, ...before, ...patch, device, at, seq: (session?.seq || 0) + 1 };
    save();
    // A song from another list than the one kept here: this report was sent as if the home had heard a
    // queue it never did (a report lost or overtaken, another copy of this device). Its song still counts:
    // the queue is that song alone until the device sends everything again.
    const lost = !!session.track && !Array.isArray(patch.queue) && Array.isArray(session.queue) && session.queue.length > 0 && !session.queue.includes(session.track);
    if (lost) Object.assign(session, { queue: [session.track], entryIds: null, qi: 0, order: null, ctx: null });
    // What a song looks like belongs to that song only.
    const oldMeta = session.meta && session.meta.id !== session.track;
    if (oldMeta) session.meta = null;
    const out = { ...patch, ...(lost ? { queue: session.queue, entryIds: null, qi: 0, order: null, ctx: null } : {}), ...(oldMeta ? { meta: null } : {}), pos: session.pos, device, at: session.at, seq: session.seq };
    // A load receipt is for this report only. Never replay it on a later volume or position update.
    if (!body.claim && runOf(body.loadId) && typeof patch.playing === 'boolean') out.loadId = body.loadId;
    // A successful queue receipt must carry the actual order. Never save a receipt in the session.
    if (!body.claim && runOf(body.editId) && (body.queueOk === false || (body.queueOk === true && patch.entryIds)))
      Object.assign(out, { editId: body.editId, queueOk: body.queueOk });
    // Never persist or replay the fade on GET, reconnect or another report.
    const transition = handoff ? { handoff } : {};
    if (body.claim) broadcast('session', { session, ...transition }, null);
    else broadcast('patch', { patch: out }, { id, run });
    const lineOpen = (lines.get(id) || []).some((l) => !run || !l.run || l.run === run);
    return send(res, 200, { seq: session.seq, at: session.at, now: Date.now(), line: lineOpen, ...transition, ...(lost ? { need: 'full' } : {}) }, cors);
  }

  async function command(req, res, cors) {
    const body = JSON.parse((await readBody(req, 2 * 1024 * 1024)).toString() || '{}');
    if (!ACTIONS.includes(body.action)) return send(res, 400, 'Unknown command.', cors);
    const all = lines.get(String(body.to || ''));
    if (!all) return send(res, 404, { error: 'That device is not open.' }, cors);
    // To the copy that plays, when the sender names it (and it is open); else to every line of that device.
    const run = runOf(body.run);
    const ls = run && all.some((l) => l.run === run) ? all.filter((l) => l.run === run) : all;
    const value = typeof body.value === 'number' && Number.isFinite(body.value) ? body.value : undefined;
    const extra = {};
    if (body.action === 'transfer' && value !== 0 && session?.playing && session.handoffV === 1) {
      // The receiver may move this start after measuring its output delay.
      extra.handoff = plan(Date.now() + 600);
    }
    if (body.action === 'handoff') {
      const h = body.handoff;
      if (!runOf(h?.id) || !Number.isSafeInteger(h.at) || h.at <= Date.now() || h.at > Date.now() + 1500)
        return send(res, 400, 'Send a future estimate.', cors);
      if (!session?.playing || session.handoffV !== 1 || h.from !== session.device.id || h.run !== (session.device.run || '')
          || body.to !== h.from || (run || '') !== h.run || (run && !all.some(l => l.run === run)))
        return send(res, 409, 'The player changed.', cors);
      extra.handoff = plan(h.at, h.id);
    }
    if (body.action === 'load' || body.action === 'queue') {
      // A stale command must never fan out to another copy of this installation.
      const owner = session?.device;
      if (!owner || owner.id !== body.to || runOf(owner.run) !== run || (run && !all.some(l => l.run === run)))
        return send(res, 409, 'The player changed.', cors);
    }
    if (body.action === 'queue') {
      // A reconnect can briefly leave two lines even for the same run. Never insert twice.
      if (ls.length !== 1 || ls[0].run !== run) return send(res, 409, 'The player changed.', cors);
      const { editId, op, entry, after, id } = body;
      if (!runOf(editId)) return send(res, 400, 'Send an edit ID.', cors);
      Object.assign(extra, { editId, op });
      if (op === 'move' || op === 'remove') {
        if (!runOf(entry)) return send(res, 400, 'Send a queue entry.', cors);
        extra.entry = entry;
        if (op === 'move') {
          if (after !== null && (!runOf(after) || after === entry)) return send(res, 400, 'Send a different entry or null.', cors);
          extra.after = after;
        }
      } else if (op === 'add' || op === 'playNext') {
        if (typeof id !== 'string' || !id.trim() || id.length > 200) return send(res, 400, 'Send a song.', cors);
        Object.assign(extra, { id, web: cleanWeb([id], body.web) });
      } else return send(res, 400, 'Unknown queue edit.', cors);
    }
    if (body.action === 'load') {
      const { queue, qi, ctx, shuffle, play, loadId } = body;
      if (!runOf(loadId) || !Array.isArray(queue) || !queue.every(x => typeof x === 'string' && x.trim() && x.length <= 200)
          || !Number.isInteger(qi) || qi < 0 || qi >= queue.length || play !== true || typeof shuffle !== 'boolean'
          || (ctx != null && typeof ctx.name !== 'string')) return send(res, 400, 'Send a queue and its starting song.', cors);
      const web = cleanWeb(queue, body.web);
      Object.assign(extra, { loadId, queue, qi, shuffle, play, web,
        ctx: ctx ? { name: ctx.name.slice(0, 300), ...(typeof ctx.key === 'string' ? { key: ctx.key.slice(0, 300) } : {}) } : null });
    }
    if (body.action === 'volume') {
      if ('step' in body && !('value' in body) && Number.isFinite(body.step) && Math.abs(body.step) <= 1) extra.step = body.step;
      else if ('step' in body || !validVolume(value)) return send(res, 400, 'Send a volume from 0 to 1 or a step from -1 to 1.', cors);
    }
    if (body.action === 'sound') {
      const adjust = cleanAdjust(body.adjust);
      if (!adjust || typeof body.song !== 'string' || !body.song) return send(res, 400, 'A sound needs a song and its adjust.', cors);
      Object.assign(extra, { song: body.song.slice(0, 200), adjust, live: body.live === true });
    }
    for (const l of ls) emit(l.res, 'command', { action: body.action, value, from: String(body.from || ''), ...extra });
    return send(res, 200, { ok: true }, cors);
  }

  return {
    /** The library changed (a like, a playlist, a song): every open device hears it at once and fetches what changed. */
    library(rev) { broadcast('library', { rev }, null); },
    /** The shared listening profile changed on `from` (a device's installation id): the others exchange now. */
    profile(from) { broadcast('profile', {}, from ? { id: from } : null); },
    /** New songs you might like are ready (suggestions.mjs): the devices that show them fetch them. */
    suggestions() { broadcast('suggestions', {}); },
    /** What is still waiting to be written, written now (the home goes). */
    flush() { if (saveTimer) { clearTimeout(saveTimer); return write(); } },
    /** Answers the Connect routes; false for anything else. */
    async handle(req, res, p, url, cors, me) {
      if (p === '/api/clock' && req.method === 'GET') {
        send(res, 200, { now: Date.now() }, { ...cors, 'cache-control': 'no-store' });
        return true;
      }
      if (p === '/api/live' && req.method === 'GET') { open(req, res, url, cors, me); return true; }
      if (p === '/api/session' && req.method === 'GET') { send(res, 200, { session, devices: deviceList(), now: Date.now() }, cors); return true; }
      if (p === '/api/session' && req.method === 'PUT') { await report(req, res, cors); return true; }
      if (p === '/api/command' && req.method === 'POST') { await command(req, res, cors); return true; }
      if (p === '/api/device' && req.method === 'PUT') { await deviceOut(req, res, cors); return true; }
      return false;
    },
  };
}
