// Still Connect's timed handover on the desktop (docs/connect-handoff.md): the dedicated gain in
// app/chain.js, rendered offline through the whole chain in a hidden Electron. Receiving holds
// silence until T, then rises on sin(k * PI / 2) over 1.2 s; sending falls on cos from where it is;
// an event that arrives late starts at the share of the curve already gone. The soft Play ramp
// never lifts a muted start.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { execFile } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const here = (p) => fileURLToPath(new URL(p, import.meta.url));
const electron = here('../node_modules/electron/dist/electron');
const render = (cases) => new Promise((ok, fail) => {
  execFile(electron, [here('chain-render.cjs'), '--ozone-platform=headless', '--disable-gpu', JSON.stringify(cases)], { timeout: 90000, env: { ...process.env, ELECTRON_ENABLE_LOGGING: '' } }, (err, stdout) => {
    const line = stdout.split('\n').find((l) => l.startsWith('RESULT '));
    if (!line) return fail(err || new Error('no result'));
    const r = JSON.parse(line.slice(7));
    return r.error ? fail(new Error(r.error)) : ok(r);
  });
});
// The level of the 10 ms window starting at `t` seconds, and what the curve says there (its middle).
const at = (levels, t) => levels[Math.round(t * 100)];
const want = (dir, t0, t, dur = 1.2) => {
  const k = Math.max(0, Math.min(1, (t + .005 - t0) / dur));
  return dir === 'in' ? Math.sin(k * Math.PI / 2) : Math.cos(k * Math.PI / 2);
};

test('the handover curves keep one level across two devices', { skip: !fs.existsSync(electron) && 'no Electron here' }, async () => {
  const [incoming, outgoing, late, ramp] = await render([
    { hand: { dir: 'in', at: .5, hold: true } },
    { hand: { dir: 'out', at: .5, soft: false } },
    // Heard of 0.6 s after T: the fade out starts half way down.
    { hand: { dir: 'out', at: -.6, soft: false } },
    // A muted start with soft pause on: the Play ramp stays off the handover gain.
    { hand: { dir: 'in', at: 1, hold: true, soft: true } },
  ]);
  assert.equal(incoming.heldAfterPlay, true);
  // Silent until T (the tone and the chain at full otherwise).
  for (let t = 0; t < .49; t += .01) assert.ok(at(incoming.levels, t) < 1e-3, `in at ${t}: ${at(incoming.levels, t)}`);
  for (let t = .52; t < 1.68; t += .05) {
    const a = at(incoming.levels, t), b = at(outgoing.levels, t);
    assert.ok(Math.abs(a - want('in', .5, t)) < .02, `in at ${t}: ${a}`);
    assert.ok(Math.abs(b - want('out', .5, t)) < .02, `out at ${t}: ${b}`);
    // The equal-power sum of the two devices, within a tenth of a dB.
    assert.ok(Math.abs(10 * Math.log10(a * a + b * b)) < .1, `sum at ${t}: ${a}, ${b}`);
  }
  assert.ok(at(outgoing.levels, .2) > .99, 'full before T');
  assert.ok(at(incoming.levels, 2) > .99 && at(outgoing.levels, 2) < 1e-3, 'after the fade');
  assert.ok(Math.abs(at(late.levels, .01) - Math.cos(Math.PI / 4)) < .03, `late start ${at(late.levels, .01)}`);
  assert.ok(at(late.levels, .65) < 1e-3, 'late fade ends at T + 1.2 s');
  for (let t = 0; t < .99; t += .01) assert.ok(at(ramp.levels, t) < 1e-3, `ramp at ${t}`);
  assert.ok(Math.abs(at(ramp.levels, 1.6) - want('in', 1, 1.6)) < .02);
});

test('both reports and the handover read one clock and apply a plan once', () => {
  const src = fs.readFileSync(here('../../app/app.js'), 'utf8');
  // The report carries the heard place with its home time, the speed and the capability.
  assert.match(src, /pos: \+pos\.toFixed\(3\), posAt, rate: rateOf\(audio\.playbackRate\)/);
  assert.match(src, /handoffV: chain\.ready \? 1 : 0/);
  // The plan and posAt never go into the session kept here.
  assert.match(src, /posAt: _____, handoff: ______, \.\.\.rest/);
  // Applied once, from the reply or the live line; a revision alone moves nothing: while the
  // music plays here it only sends the place out fresh (the phone's Findings: 50 ms off otherwise).
  assert.match(src, /MOVE\.done\.has\(h\.id\)/);
  const advice = src.match(/if \(action === 'handoff'\) \{([\s\S]*?)\n  \}/)?.[1] || '';
  assert.match(advice, /h\?\.from === ME && \(!h\.run \|\| h\.run === RUN\) && mine\(\) && isPlaying\(\)\) connectReport\(\{ force: true \}\)/);
  assert.match(advice, /return;$/);
  assert.doesNotMatch(advice, /chain\.|audio\.|takeHere|pause/);
  // The drawing and the report share heardPos.
  assert.match(src, /const at = rem \? remotePos\(\) : heardPos\(\);/);
});

test('the place the home holds follows the sound heard here', async () => {
  const src = fs.readFileSync(here('../../app/app.js'), 'utf8');
  const body = src.match(/\nconst PLACE_OFF[\s\S]*?\nfunction keepPlace\(\) \{[\s\S]*?\n\}\n/)?.[0];
  assert.ok(body, 'keepPlace in app.js');
  assert.match(src, /whilePlaying\(keepPlace, 50\);/);
  // It only ever sends the place: no seek, no gain, no claim.
  assert.doesNotMatch(body, /currentTime\s*=|chain\.(play|pause|hand)|claim/);
  const sent = [];
  const env = {
    C: { ready: true, sentAt: 0, session: { playing: true, device: { id: 'me' }, track: 'a', rate: 1 } },
    home: { connected: true },
    audio: { paused: false, seeking: false, readyState: 4, playbackRate: 1 },
    chain: { pausing: false, ready: true, context: { state: 'running' } },
    heard: 10, projected: 10,
  };
  const run = new Function('env', `with (env) {
    const isMe = (d) => d?.id === 'me', current = () => ({ id: 'a' });
    const rateOf = (v) => (Number.isFinite(v) && v >= .25 && v <= 4 ? v : 1);
    const heardPos = () => env.heard, remotePos = () => env.projected;
    const connectReport = (o) => { env.sent.push(o); return new Promise((r) => { env.done = r; }); };
    ${body}
    return keepPlace;
  }`);
  env.sent = sent;
  const keepPlace = run(env);
  const tick = (n) => { for (let i = 0; i < n; i++) keepPlace(); };
  // Within 8 ms: nothing goes out.
  env.heard = 10.007; tick(6);
  assert.equal(sent.length, 0);
  // One jittery reading alone: still nothing (the median of the last five).
  env.heard = 9.8; tick(1); env.heard = 10.002; tick(4);
  assert.equal(sent.length, 0);
  // The output's delay grew by 200 ms: the place goes out fresh within three checks, once while that report is on its way.
  env.heard = 9.8; tick(5);
  assert.deepEqual(sent, [{ force: true }]);
  env.done(); await new Promise((r) => setTimeout(r));
  // Its reply updates the session; until then at most one report per 100 ms.
  env.C.sentAt = Date.now(); tick(3);
  assert.equal(sent.length, 1);
  env.C.sentAt = Date.now() - 150; tick(1);
  assert.equal(sent.length, 2);
  env.done(); await new Promise((r) => setTimeout(r));
  // Not while another device plays, paused, seeking, or at another speed than the session says.
  for (const change of [
    () => { env.C.session.device = { id: 'phone' }; },
    () => { env.C.session.playing = false; },
    () => { env.audio.seeking = true; },
    () => { env.audio.playbackRate = 1.5; },
    () => { env.home.connected = false; },
  ]) {
    const keep = structuredClone({ C: env.C, audio: env.audio, home: env.home });
    change(); env.C.sentAt = 0; tick(3);
    Object.assign(env.C, keep.C); Object.assign(env.audio, keep.audio); Object.assign(env.home, keep.home);
  }
  assert.equal(sent.length, 2);
  // And as it was, it goes out again.
  env.C.sentAt = 0; tick(3);
  assert.equal(sent.length, 3);
});

test('a warm output stays open without a sound reaching the speakers', { skip: !fs.existsSync(electron) && 'no Electron here' }, async () => {
  const [warm, off, cold, held] = await render([{ warm: {} }, { warm: { off: true } }, { warm: { on: false } }, { warm: { held: true } }]);
  // Never a zero sample (Chromium keeps the output open), never above -180 dBFS, nothing for the drawing.
  assert.equal(warm.warming, true);
  assert.ok(warm.low > 0 && warm.top <= 1e-9, JSON.stringify(warm));
  assert.equal(warm.drawn, 0);
  // Off again, and never on: silence, as before.
  assert.equal(off.after, false);
  assert.equal(off.top, 0);
  assert.equal(cold.top, 0);
  // A muted handover start stays muted while the output is warm.
  assert.ok(held.top <= 1e-9 && held.low > 0, JSON.stringify(held));
});

test('the output warms while another device plays music it could hand over', async () => {
  const src = fs.readFileSync(here('../../app/app.js'), 'utf8');
  const body = src.match(/\nconst WARM_LINGER[\s\S]*?\nfunction warmOutput\(\) \{[\s\S]*?\n\}\n/)?.[0];
  assert.ok(body, 'warmOutput in app.js');
  assert.match(src, /setInterval\(warmOutput, 1000\);/);
  const env = {
    C: { session: { playing: true, device: { id: 'phone' }, handoffV: 1 } },
    home: { connected: true }, DESK: {}, navigator: { userActivation: { hasBeenActive: false } }, now: 0, calls: [],
  };
  const warmOutput = new Function('env', `with (env) {
    const isMe = (d) => d?.id === 'me';
    const chain = { warm: (on) => env.calls.push(on) };
    const Date = { now: () => env.now };
    ${body}
    return warmOutput;
  }`)(env);
  const step = (ms) => { env.now += ms; warmOutput(); return env.calls.at(-1); };
  assert.equal(step(0), true);
  // Paused everywhere: still warm for two minutes, then it lets go.
  env.C.session.playing = false;
  assert.equal(step(119000), true);
  assert.equal(step(2000), false);
  // Not for this computer's own music, an older player, or no home; a tab only after a first click.
  for (const [change, undo] of [
    [() => { env.C.session.device = { id: 'me' }; }, () => { env.C.session.device = { id: 'phone' }; }],
    [() => { env.C.session.handoffV = 0; }, () => { env.C.session.handoffV = 1; }],
    [() => { env.home.connected = false; }, () => { env.home.connected = true; }],
    [() => { env.DESK = null; }, () => { env.navigator.userActivation.hasBeenActive = true; }],
  ]) {
    env.C.session.playing = true;
    change();
    assert.equal(step(200000), false);
    undo();
    assert.equal(step(1000), true);
    env.C.session.playing = false;
    step(200000);
  }
  // Nobody at this computer: it lets go at once and stays closed; back, it warms again.
  let state = 'active';
  env.DESK = { idleState: () => Promise.resolve(state) };
  const settle = () => new Promise((r) => setTimeout(r));
  env.C.session.playing = true;
  step(5000); await settle();
  assert.equal(step(0), true);
  state = 'locked'; step(5000); await settle();
  assert.equal(step(0), false);
  assert.equal(step(4000), false);
  state = 'idle'; step(1000); await settle();
  assert.equal(step(0), false);
  state = 'active'; step(5000); await settle();
  assert.equal(step(0), true);
  // An app started before this (no answer to the question) warms as before.
  env.DESK = { idleState: () => Promise.reject(new Error('no handler')) };
  step(5000); await settle();
  assert.equal(step(0), true);
});
