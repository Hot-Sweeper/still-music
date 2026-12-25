// Nothing in the desktop's sound chain turns the music down because it got loud
// (app/chain.js): turning a song up is a fixed gain, capped by its own highest
// sample, and the only thing past it is a fixed clip guard, sample by sample.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { execFile } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { levelGain, peakRoom, songUp, guardSample, guardCurve, peakOf, measureSamples, PEAK_MARGIN, GUARD_KNEE, TARGET } from '../../app/chain.js';

const here = (p) => fileURLToPath(new URL(p, import.meta.url));
const near = (a, b, eps = 1e-9) => assert.ok(Math.abs(a - b) <= eps, `${a} is not ${b}`);

test('turning down is as before, turning up stops at the song peak', () => {
  near(levelGain(-8, TARGET, -0.1), -6); // a loud song: down 6 dB, its peak does not matter
  near(levelGain(-30, TARGET, -10), 9.5); // quiet, peak -10 dBFS: up to -0.5 dBFS, not the 12 it would want
  near(levelGain(-20, TARGET, -20), 6); // room enough: the full 6 dB
  near(levelGain(-30, TARGET, null), 0); // peak not known yet: never up
  near(levelGain(-30, TARGET, undefined), 0);
  near(levelGain(-30, TARGET, 0.4), 0); // a file already over full scale: never up
  near(levelGain(null, TARGET, -20), 0);
  // The volume slider's headroom (it turns the song down before the chain): at 44 % (-7.1 dB) a
  // song peaking at +2 dBFS still has 4.6 dB of room (December 2026).
  near(levelGain(-20, -14, 2, { head: 7.1 }), 4.6);
  near(levelGain(-20, -14, 2), 0);
  // A peak not measured yet, taken from the library's crest: -20 + 17 = -3 dBFS, room 2.5 dB.
  near(levelGain(-20, -14, null, { crest: 17 }), 2.5);
  near(levelGain(-20, -14, null, { crest: 17, head: 7.1 }), 6);
  near(levelGain(-8, -14, null, { crest: 17, head: 7.1 }), -6); // down never needs room
  near(peakRoom(-3), 3 - PEAK_MARGIN);
});

test('a song\'s own boosts are budgeted as fixed headroom', () => {
  near(songUp(null), 0);
  near(songUp({ gain: -4, width: 0.5 }), 0);
  near(songUp({ gain: 3 }), 3);
  near(songUp({ eq: [5, 0, 0, 0, 0, -2] }), 2); // the 40 % its 60 % headroom leaves
  near(songUp({ width: 2 }), 0.6 * 20 * Math.log10(2));
});

test('the clip guard is straight up to its knee and never goes past full scale', () => {
  for (const x of [0, 0.1, -0.5, 0.8, GUARD_KNEE, -GUARD_KNEE]) assert.equal(guardSample(x), x);
  for (const x of [0.95, 1, 2, 8, -3]) { const y = guardSample(x); assert.ok(Math.abs(y) <= 1 && Math.abs(y) > GUARD_KNEE && Math.sign(y) === Math.sign(x), `${x} -> ${y}`); }
  const c = guardCurve();
  assert.equal(c.length % 2, 1);
  near(c[(c.length - 1) / 2], 0, 0);
});

test('the peak is read over every channel and rounded up', () => {
  assert.equal(peakOf(new Float32Array([0, 0.25, -0.5]), new Float32Array([0.1])), -6);
  assert.equal(peakOf(new Float32Array(8)), null);
  const ch = new Float32Array(22050 * 3).map((_, i) => 0.3 * Math.sin(i / 7));
  assert.equal(measureSamples(ch, 22050).peakDb, peakOf(ch));
  assert.equal(measureSamples(ch, 22050, -1.2).peakDb, -1.2); // the file's own, from ffmpeg
  assert.equal(measureSamples(ch, 22050, null).peakDb, null);
});

test('no limiter, compressor or gain rider is left in the chain', () => {
  const src = fs.readFileSync(here('../../app/chain.js'), 'utf8').split('\n').filter((l) => !/^\s*(\/\/|\*)/.test(l)).join('\n');
  assert.doesNotMatch(src, /createDynamicsCompressor|AudioWorkletNode|limiter-worklet|addModule/);
  assert.ok(!fs.existsSync(here('../../app/limiter-worklet.js')));
  assert.match(fs.readFileSync(here('../decode-worker.mjs'), 'utf8'), /astats=metadata=0:measure_perchannel=none:measure_overall=Peak_level/);
});

// The whole chain in Web Audio, rendered offline in a hidden Electron.
const electron = here('../node_modules/electron/dist/electron');
const render = (cases) => new Promise((ok, fail) => {
  execFile(electron, [here('chain-render.cjs'), '--ozone-platform=headless', '--disable-gpu', JSON.stringify(cases)], { timeout: 90000, env: { ...process.env, ELECTRON_ENABLE_LOGGING: '' } }, (err, stdout) => {
    const line = stdout.split('\n').find((l) => l.startsWith('RESULT '));
    if (!line) return fail(err || new Error('no result'));
    const r = JSON.parse(line.slice(7));
    return r.error ? fail(new Error(r.error)) : ok(r);
  });
});

test('a quiet then loud song keeps one gain through the whole chain', { skip: !fs.existsSync(electron) && 'no Electron here' }, async () => {
  const [up, down, unknown, boosted, eq, asked] = await render([
    // Quiet song (measured -26), turned up as far as its peak allows: -20 + 6 lands at -14... capped at -0.5 dBFS.
    { quietDb: -40, loudDb: -6, loud: -26, peakDb: -6 },
    // A loud song turned down.
    { quietDb: -30, loudDb: -1, loud: -6, peakDb: -1 },
    // Peak not known yet: not turned up, and its loud part passes as it is.
    { quietDb: -40, loudDb: -3, loud: -26, peakDb: null },
    // Volume +4 on a song at -2 dBFS: pulled back to fit, nothing rides on the loud part.
    { quietDb: -40, loudDb: -2, loud: -14, peakDb: -2, adjust: { gain: 4, at: 1 } },
    // The global EQ with a boost, Keep boosts clean on.
    { quietDb: -40, loudDb: -3, loud: -14, peakDb: -3, opts: { eq: true, gains: [6, 3, 0, 0, 0, 0] } },
    // Volume +4 while the peak is not known: as asked (as on the phone), still one gain.
    { quietDb: -40, loudDb: -8, loud: -14, peakDb: null, adjust: { gain: 4, at: 1 } },
  ]);
  near(up.levelDb, 6 - PEAK_MARGIN);
  near(up.quietGain, up.loudGain, 0.02);
  near(up.loudGain, 5.5, 0.05);
  // Near the cap (the 12 Hz low cut adds a hair where the tone jumps), well under full scale.
  assert.ok(up.outPeakDb < -0.3, `peak ${up.outPeakDb}`);
  near(down.levelDb, -8);
  near(down.quietGain, down.loudGain, 0.02);
  near(down.loudGain, -8, 0.05);
  near(unknown.levelDb, 0);
  near(unknown.quietGain, unknown.loudGain, 0.02);
  near(unknown.loudGain, 0, 0.05);
  near(boosted.quietGain, boosted.loudGain, 0.02);
  assert.ok(boosted.outPeakDb < -0.3, `peak ${boosted.outPeakDb}`);
  // The EQ shapes the tone (1 kHz sits between its bands), but one gain holds for quiet and loud.
  near(eq.quietGain, eq.loudGain, 0.02);
  near(asked.levelDb, 0);
  near(asked.quietGain, asked.loudGain, 0.02);
  near(asked.loudGain, 4, 0.05);
});

test('the first bass attack reaches the listener on the beat, even in a filtered blend', { skip: !fs.existsSync(electron) && 'no Electron here' }, async () => {
  const [plain, filtered, old, highs] = await render([
    { handoff: { style:'smooth', hz:80, incoming:true } },
    { handoff: { style:'filter', hz:80, incoming:true } },
    { handoff: { style:'smooth', hz:80, incoming:false } },
    { handoff: { style:'filter', hz:4000, incoming:false, swap:null } },
  ]);
  assert.ok(plain.before < -16 && filtered.before < -20);
  for (const deck of [plain, filtered]) {
    near(deck.attack, 0, .75);
    near(deck.after, 0, .1);
  }
  near(old.before, 0, .1);
  assert.ok(old.after < -16);
  assert.ok(highs.tail < -40);
});
