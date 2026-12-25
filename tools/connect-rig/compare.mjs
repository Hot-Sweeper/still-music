import assert from 'node:assert/strict';
import { readTap } from './analyse.mjs';

const round = v => +v.toFixed(2);
const range = a => [round(Math.min(...a)), round(Math.max(...a))];
const median = a => a.sort((x, y) => x - y)[a.length >> 1];

// Neither output is inferred from the plan. Track the pilot and find the
// desktop samples in the original WAV. Compare to the presented PCM markers
// and actual Media3 volume, including time held between volume callbacks.
export function compare(run, dump, frames, src) {
  const { at, tap, to, by, shift, accepted, position, legacy } = run;
  const incoming = to === 'desk';
  const { L, R, sr, W, homeOf, rms, correlate } = readTap(dump, src);
  assert.equal(sr, 48000);
  const end = at + 1700;
  const phone = frames.filter(f => f[0] >= tap - 200 && f[0] < end + 100);
  assert(phone[0][0] <= tap && phone.at(-1)[0] >= end);
  const heard = phone.filter(f => f[0] >= tap && f[0] < end && f[1] > 0);
  assert(heard.length);
  const steady = [], windows = [];
  let first = Infinity, last = -Infinity, gapMs = 0, index = 0;
  let unknownMs = 0;
  // Inspect each millisecond for silence. A longer RMS window can bridge a
  // dropout. Before the new desktop context exists its output is silent.
  for (let i = 0; i + 48 <= L.length; i += 48) {
    let audible = false;
    for (let k = i; k < i + 48; k++) {
      if (Math.abs(L[k]) + Math.abs(R[k]) > 1e-7) { audible = true; break }
    }
    if (audible) continue;
    const t = homeOf(i + 24);
    if (t < tap || t > end) continue;
    while (index + 1 < phone.length && phone[index + 1][0] <= t) index++;
    if (phone[index][1] !== 0) continue;
    const missing = dump.from + i >= 0 && (dump.holes?.some(([a, b]) => a < i + 48 && b > i) ?? dump.miss);
    if (missing) unknownMs++;
    else gapMs++;
  }
  for (let i = 0; i + W <= L.length; i += 192) {
    const t = homeOf(i + W / 2);
    if (t < tap - 180 || t > end) continue;
    const level = dump.from + i < 0 ? 0 : rms(R, i);
    if (incoming ? t > at + 1400 : t <= tap + 50) steady.push(level);
    windows.push({ i, t, level });
    if (t < tap || level === 0) continue;
    for (let j = i; j < i + W; j++) {
      if (Math.abs(L[j]) + Math.abs(R[j]) > 1e-7) {
        first = Math.min(first, j);
        last = Math.max(last, j);
      }
    }
  }
  const full = median(steady);
  assert(full > 0 && last >= first && windows.at(-1).t > end - 20);
  const enter = incoming ? homeOf(first) : heard[0][0];
  const leave = incoming ? phone.find(f => f[0] > heard.at(-1)[0])[0] : homeOf(last + 1);
  const levels = [], overlapLevels = [], error = [], deskError = [], phoneError = [], clocks = [];
  let hint = null, j = 0, extra = 0, missing = 0;
  for (const { i, t, level } of windows) {
    if (t < tap) continue;
    while (j + 1 < phone.length && phone[j + 1][0] <= t) j++;
    const [time, gp, code, skew] = phone[j];
    const gd = level / full;
    clocks.push(skew);
    if (!legacy && (t < at - 5 || t > at + 1205)) extra = Math.max(extra, Math.min(gp, gd));
    levels.push(10 * Math.log10(gd * gd + gp * gp));
    if (t >= enter && t < leave) overlapLevels.push(levels.at(-1));
    if (gd < .05 || gp < .05) continue;
    // The short PCM de-click ramp on an unmuted legacy start scales the
    // markers for the first 20 ms. Measure the place once it has settled.
    if (legacy && t < enter + 24) continue;
    const planned = position * 1000 + t - at;
    const want = Math.round(planned * 48) - W / 2;
    const near = hint === null ? null : correlate(i, hint + i, 0, 96);
    let sample;
    if (near?.best >= .8) sample = hint + i + near.bestLag;
    else {
      const match = correlate(i, want, 0, sr / 3);
      if (match.best < .5) { missing++; continue }
      sample = want + match.bestLag;
    }
    hint = sample - i;
    const deskMs = (sample + W / 2) / 48, phoneMs = code + t - time;
    error.push(deskMs - phoneMs);
    deskError.push(deskMs - planned);
    phoneError.push(phoneMs - planned);
  }
  assert(error.length > 0 && overlapLevels.length > 0);
  const pass = !gapMs && !unknownMs && !missing && extra < .05 && error.length >= 260 &&
    error.every(x => Math.abs(x) <= 20) && levels.every(x => Math.abs(x) <= 1.5) &&
    Math.abs(enter - at) <= 30 && Math.abs(leave - at - 1200) <= 30;
  return { shift, to, by, legacy, firstGain: incoming ? undefined : +heard[0][1].toFixed(4), claim: accepted - tap, onset: round(enter - tap),
    overlap: round(leave - enter), startDelta: legacy ? null : round(enter - at), endDelta: legacy ? null : round(leave - at - 1200),
    dB: range(overlapLevels), total: range(levels), deskMinusPhone: range(error), deskError: range(deskError),
    phoneError: range(phoneError), residual: range(clocks), samples: error.length,
    missing, gapMs, unknownMs, extraGain: round(extra), pass: legacy ? null : pass };
}
