// The desktop's signals on made up data, for the phone to match (SignalsParityTest): what touches are worth (touched),
// what a move in a song is (seekKind), what a song's end says (endWith), what the log learns (trustOf, hitRate), how an
// earlier session begins this one (openingOf, in UTC), and the mood with strengths and its end (moodOf with w, fits,
// overAt, searchRun). Written to the phone's test resources.
//   TZ=UTC node tools/signals-reference.mjs
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, '../..');
const { TOUCH, touched, seekKind, endWith, trustOf, hitRate, openingOf } = await import(path.join(root, 'app/signals.js'));
const { moodOf, overAt, searchRun } = await import(path.join(root, 'app/mood.js'));
if (new Date(0).getTimezoneOffset() !== 0) throw new Error('run with TZ=UTC');

let seed = 41;
const rand = () => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648; };
const pick = (list) => list[Math.floor(rand() * list.length)];
const r2 = (x) => Math.round(x * 100) / 100;
const KINDS = Object.keys(TOUCH);
const MIN = 60000, DAY = 864e5, NOW = 1766600000000;

function touches() {
  if (rand() < .3) return rand() < .5 ? null : {};
  const t = {};
  for (let i = Math.floor(rand() * 4); i >= 0; i--) t[pick(KINDS)] = 1 + Math.floor(rand() * 3);
  return t;
}
function trust() {
  if (rand() < .6) return {};
  const t = {};
  for (let i = Math.floor(rand() * 3); i >= 0; i--) t[pick(KINDS)] = r2(.4 + rand() * 1.2);
  return t;
}

const touchedCases = Array.from({ length: 200 }, () => { const t = touches(), tr = trust(); return { touches: t, trust: tr, out: touched(t, tr) }; });

const seekCases = Array.from({ length: 400 }, () => {
  const duration = pick([0, 40, 180, 200, 600]), from = r2(rand() * (duration || 300)), to = r2(pick([0, 1, 2.5, rand() * (duration || 300), from + 16, from - 5]));
  const heard = pick([.4, 1, 1.5, 10, 60, 200]);
  return { from, to, duration, heard, out: seekKind(from, to, duration, heard) };
});

const endCases = Array.from({ length: 700 }, () => {
  const duration = pick([0, 0, 40, 180, 200, 400]);
  const l = {
    heard: r2(pick([.3, .5, 1, 4, 15, 20, 29, 30, 31, 45, 59, 60, 61, 89, 90, 100, 119, 121, 133, 140, 200, 400]) + (rand() < .3 ? rand() : 0)),
    duration, picked: rand() < .4, failed: rand() < .05, sought: rand() < .2, saved: rand() < .1, rested: rand() < .1, byNext: rand() < .5,
    touches: touches(), back: rand() < .15, other: rand() < .15, aheadAt: r2(rand() * 40), search: pick([0, 0, 1, 2, 3]),
  };
  const tr = trust();
  return { l, trust: tr, out: endWith(l, tr) };
});

function log(n) {
  const ids = ['a', 'b', 'c', 'd', 'e', 'f', 'g', 'h'];
  const rows = [];
  let at = NOW - 40 * DAY;
  for (let i = 0; i < n; i++) {
    at += Math.floor(rand() * 6 * 3600000);
    const id = pick(ids);
    if (rand() < .45) rows.push([at, 'end', id, { how: pick(['heard', 'picked', 'skipped']), w: 1, by: pick(['still', 'me', 'list']), s: 30 }]);
    else rows.push([at, pick([...KINDS, 'passed', 'removed']), id]);
  }
  return rows;
}
const trustCases = Array.from({ length: 12 }, (_, i) => { const rows = log(20 + i * 18); return { rows, out: trustOf(rows) }; });
// The same logs (by their place in trust), read at a moment after their last row.
const hitCases = trustCases.map(({ rows }, i) => { const now = rows[rows.length - 1][0] + Math.floor(rand() * DAY); return { log: i, now, out: hitRate(rows, now) }; });

// openingOf in UTC: ends over three weeks at various hours, each read at eight moments; the pick's random is fixed per case.
const ends = Array.from({ length: 4 }, () => {
  const rows = [];
  let at = NOW - 21 * DAY;
  while (at < NOW - DAY) {
    at += Math.floor((rand() < .3 ? 60 + rand() * 600 : 2 + rand() * 6) * MIN);
    rows.push({ id: `s${Math.floor(rand() * 30)}`, at, how: rand() < .2 ? 'skipped' : rand() < .3 ? 'picked' : 'heard' });
  }
  return rows;
});
const openCases = Array.from({ length: 40 }, (_, i) => {
  const now = NOW + Math.floor(rand() * DAY), r = rand();
  return { ends: i % ends.length, now, r, out: openingOf(ends[i % ends.length], now, () => r).map((e) => e.id) };
});

// A small library: four sorts on their own axes, energies set; strengths and runs of skips.
const songs = [];
for (const [name, axis, energy] of [['calm', 0, .2], ['soft', 2, .28], ['loud', 3, .88], ['mid', 5, .55]]) for (let i = 0; i < 10; i++) {
  const v = new Float32Array(8);
  v[axis] = 1;
  for (let k = 0; k < 8; k++) v[k] += (rand() - .5) * .6;
  const n = Math.hypot(...v);
  for (let k = 0; k < 8; k++) v[k] /= n;
  songs.push({ id: `${name}${i}`, v, energy: energy + (rand() - .5) * .06 });
}
const byId = new Map(songs.map((t) => [t.id, t])), song = (id) => byId.get(id);
const moodCases = Array.from({ length: 50 }, () => {
  const events = [];
  for (let i = 3 + Math.floor(rand() * 9); i > 0; i--) {
    const e = { id: pick(songs).id, how: pick(['picked', 'heard', 'heard', 'skipped', 'skipped']), at: 0 };
    if (rand() < .35) e.w = pick([.25, .35, .4, .6, .7, .8, 1.2, 1.5, 1.8]);
    if (e.how === 'skipped' && rand() < .1) e.probe = true;
    events.push(e);
  }
  // Runs of fitting skips at the end now and then.
  if (rand() < .4) { const s = pick(['calm', 'soft', 'mid', 'loud']); for (let k = 0; k < 3 + Math.floor(rand() * 2); k++) events.push({ id: `${s}${Math.floor(rand() * 10)}`, how: 'skipped', at: 0 }); }
  const m = moodOf(events, song);
  return {
    events, over: overAt(events, song), run: searchRun(events),
    mood: m && { energy: m.energy, hi: m.hi, lo: m.lo, each: Object.fromEntries(songs.map((t) => [t.id, [m.near(t.v), m.away(t.v), m.tier(t), m.score(t), m.fits(t)]])) },
  };
});

const out = {
  touch: TOUCH, touched: touchedCases, seek: seekCases, end: endCases, trust: trustCases, hits: hitCases, ends, open: openCases,
  songs: songs.map((t) => ({ id: t.id, v: Array.from(t.v), energy: t.energy })), moods: moodCases,
};
const file = path.join(here, '../app/src/test/resources/signals-parity.json');
fs.writeFileSync(file, `${JSON.stringify(out)}\n`);
console.log(`wrote ${path.relative(root, file)}: ${endCases.length} ends, ${seekCases.length} moves, ${trustCases.length} logs, ${openCases.length} openings, ${moodCases.length} moods`);
