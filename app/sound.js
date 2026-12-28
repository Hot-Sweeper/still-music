// What the library sounds like. Every song carries three vectors, made once:
//   clap  (512) CLAP, trained on music: hears rhythm and texture
//   eg    (768) EmbeddingGemma 2 hearing the song, same space as text
//   name  (768) EmbeddingGemma 2 reading "title, artist, album"
// From them: similarity, radio, mixes (clusters) and words for each sound.

import { firstArtist } from './importers.js';
import { songName, songsSeen } from './match.js';

// Words a sound can be described with. A song or a mix gets the words that fit
// it better than they fit the rest of the library.
export const VIBES = [
  'wistful', 'tender', 'restless', 'dreamy', 'weightless', 'hazy',
  'intimate', 'lonely', 'nostalgic', 'bittersweet', 'melancholic', 'serene',
  'hopeful', 'playful', 'joyful', 'radiant', 'euphoric', 'carefree',
  'warm', 'brooding', 'tense', 'ominous', 'mysterious', 'fierce',
  'frantic', 'defiant', 'exhilarating', 'hypnotic', 'triumphant', 'yearning',
  'tranquil', 'suspended',
];
export const clapPrompt = (v) => `This music feels ${v}.`;
export const gemmaPrompt = (v) => `Music that feels ${v}`;

export function dot(a, b) {
  let s = 0;
  for (let i = 0; i < a.length; i++) s += a[i] * b[i];
  return s;
}
function normalize(v) {
  const n = Math.sqrt(dot(v, v)) || 1;
  return Float32Array.from(v, (x) => x / n);
}
function mean(vecs) {
  const m = new Float32Array(vecs[0].length);
  for (const v of vecs) for (let i = 0; i < m.length; i++) m[i] += v[i] / vecs.length;
  return m;
}
export const hidden = (o, k, value) => Object.defineProperty(o, k, { value, enumerable: false, writable: true, configurable: true });

/** Decode once at 48 kHz: three 10 s windows for CLAP, one 30 s clip at 16 kHz for EmbeddingGemma 2. */
export async function clipsOf(file) {
  clipsOf.ctx ||= new OfflineAudioContext(1, 1, 48000);
  const buf = await clipsOf.ctx.decodeAudioData(await file.arrayBuffer());
  return clipsFrom(buf.getChannelData(0));
}
/** The listening clips from a song's samples at 48 kHz (also used by the desktop's decode worker). */
export function clipsFrom(ch) {
  const win = 480000;
  const clap = ch.length <= win ? [ch.slice()]
    : [...new Set([.2, .5, .8].map((at) => Math.max(0, Math.min(ch.length - win, Math.floor(ch.length * at - win / 2)))))].map((s) => ch.slice(s, s + win));
  const len = Math.min(ch.length, 48000 * 30);
  const start = Math.max(0, Math.min(ch.length - len, Math.floor(ch.length * .4 - len / 2)));
  const eg = new Float32Array(Math.floor(len / 3));
  for (let i = 0; i < eg.length; i++) { const j = start + i * 3; eg[i] = (ch[j] + ch[j + 1] + ch[j + 2]) / 3; }
  return { clap, eg };
}

/**
 * Prepares the library for comparing: removes what all songs share (so the
 * differences count), joins both models into one vector `v` per song, and
 * scores every song against every word (`z`, per word against the library).
 * Nothing here is stored; it is rebuilt when the library changes.
 */
export function prepare(tracks, words) {
  const heard = tracks.filter((t) => t.clap && t.eg);
  if (!heard.length) return;
  const { v, z } = prepareCore(heard.map((t) => t.clap), heard.map((t) => t.eg), words);
  heard.forEach((t, i) => { hidden(t, 'v', v[i]); hidden(t, 'z', z?.[i]); });
}
/** prepare() without the songs: vectors in, centred vectors and mood scores out (runs on mix-worker.js too). */
export function prepareCore(claps, egs, words) {
  const mc = mean(claps), me = mean(egs);
  const k = Math.SQRT1_2;
  const v = claps.map((clap, n) => {
    const c = normalize(clap.map((x, i) => x - mc[i]));
    const e = normalize(egs[n].map((x, i) => x - me[i]));
    const out = new Float32Array(c.length + e.length);
    for (let i = 0; i < c.length; i++) out[i] = c[i] * k;
    for (let i = 0; i < e.length; i++) out[c.length + i] = e[i] * k;
    return out;
  });
  if (words?.clap?.length !== VIBES.length || words?.eg?.length !== VIBES.length) return { v, z: null };
  const raw = claps.map((clap, n) => VIBES.map((_, j) => .5 * dot(clap, words.clap[j]) + .5 * dot(egs[n], words.eg[j])));
  VIBES.forEach((_, j) => {
    const col = raw.map((r) => r[j]);
    const m = col.reduce((a, b) => a + b, 0) / col.length;
    const sd = Math.sqrt(col.reduce((a, b) => a + (b - m) ** 2, 0) / col.length) || 1;
    raw.forEach((r) => { r[j] = (r[j] - m) / sd; });
  });
  return { v, z: raw.map((r) => Float32Array.from(r)) };
}

// Two files of the same recording (an mp3 and a wav, a re-render).
const sameSong = (a, b) => dot(a.v, b.v) > .93;

/** Closest songs, without near duplicates and other versions of one song. */
export function similar(seed, tracks, n = 6) {
  if (!seed?.v) return [];
  const ranked = tracks
    .filter((t) => t.id !== seed.id && t.v)
    .map((t) => [t, dot(seed.v, t.v)])
    .sort((a, b) => b[1] - a[1]);
  const out = [], seen = songsSeen([seed]);
  for (const [t] of ranked) {
    if (seen.has(t) || sameSong(t, seed) || out.some((o) => sameSong(o, t))) continue;
    out.push(t);
    seen.add(t);
    if (out.length >= n) break;
  }
  return out;
}

/* How a song moves, against the library: `energy` (0 calm to 1 intense) is
   the song's place among all songs in loudness, how hard and often its hits
   come, how bright it is, its tempo and how clear its beat is. Kept off the
   stored song, worked out again when the library changes. */
const foldTempo = (b) => { if (!b) return 120; while (b < 85) b *= 2; while (b > 170) b /= 2; return b; };
export function prepareFeel(tracks) {
  const list = tracks.filter((t) => t.feel?.bpm);
  if (list.length < 2) return;
  const rank = (f) => {
    const order = list.map((t, i) => [f(t) ?? 0, i]).sort((a, b) => a[0] - b[0]);
    const r = new Float32Array(list.length);
    order.forEach(([, i], k) => { r[i] = k / (list.length - 1); });
    return r;
  };
  const loud = rank((t) => t.loud), punch = rank((t) => t.feel.punch), bright = rank((t) => t.feel.bright);
  const tempo = rank((t) => foldTempo(t.feel.bpm)), pulse = rank((t) => t.feel.pulse);
  list.forEach((t, i) => hidden(t, 'energy', .3 * loud[i] + .3 * punch[i] + .15 * bright[i] + .15 * tempo[i] + .1 * pulse[i]));
}
/** How far apart two tempos are, in octaves; half and double time count as the same. */
export function tempoGap(a, b) {
  if (!a?.bpm || !b?.bpm) return Infinity;
  let r = a.bpm / b.bpm;
  while (r > Math.SQRT2) r /= 2;
  while (r < Math.SQRT1_2) r *= 2;
  return Math.abs(Math.log2(r));
}
/** One song whatever its version: "Limousine" and "Limousine (Slowed)" are one. */
export const songKey = (t) => `${firstArtist(t.artist || '')}|${songName(t.title)}`;
const clamp = (x, lo, hi) => Math.max(lo, Math.min(hi, x));

/**
 * A walk through the library that starts near the seed and keeps moving,
 * built from what listening research says feels good:
 *  - Continuity: each song sounds like the seed and the one before it; the
 *    seed's pull fades (4 % a song), so the walk drifts somewhere new instead of circling.
 *  - Small steps (the iso principle of music therapy): energy follows a path
 *    from the seed's over six songs to its goal, the seed's energy nudged by the hour (calmer
 *    late at night, more energy in the afternoon, as millions of plays show:
 *    Park et al., Nature Human Behaviour 2019). Tempos that fit (same, half or
 *    double) are preferred, so the crossfades line up.
 *  - Familiar with some new (liking grows with familiarity, then drops when a
 *    song is worn out): three in ten never heard here, two in ten old gems (in a
 *    playlist of yours or played before, not liked, not heard for three weeks);
 *    a song heard today or in the last days waits; songs you skip early often
 *    come less, liked ones a little more, up to about three in ten (LIKED_SHARE).
 *    `opts.mix` says what the last songs were, so the shares hold over a session
 *    and not only within one plan (of which mostly the first song ever plays).
 *  - Variety: no other version of a song already in, the same artist not
 *    within two songs, and away from what was skipped this session.
 * `opts.taste(t)` gives { plays, skips, last, liked }; `opts.avoid` the songs
 * skipped this session.
 */
/** About three in ten songs a radio, autoplay or Freeplay picks are liked ones (December 2026:
    "not every song has to be liked", then "only liked songs, what should I find new there?": 56 of 64
    radio songs were, because every plan counted anew and its first song was always allowed to be one).
    Liked songs fit the profile best (each is one of its seeds), so without a share they took nearly
    every place. Past it, a liked song needs a far better fit. */
export const LIKED_SHARE = .3;
/** Of ten picks: three never heard here, two old gems. */
export const NEW_SHARE = .3, GEM_SHARE = .2, GEM_REST = 21 * 864e5;
/** What a song is to you: 'liked', 'new' (never heard here), 'gem' (yours, not liked, long not heard) or 'known'. */
export function kindOf(me, now) {
  if (me?.liked) return 'liked';
  if (me?.listed || me?.plays) return now - (me.last || 0) > GEM_REST ? 'gem' : 'known';
  return 'new';
}
/** What the last ten of these songs were to you, newest last: { n, liked, new, gem }. `taste` tells it as it is now,
    after they played, so a song played once, just now, was new. */
export function mixOf(songs, taste, now) {
  const mix = { n: 0, liked: 0, new: 0, gem: 0 };
  for (const t of songs.slice(-10)) {
    const me = taste(t) || {};
    const kind = me.liked ? 'liked' : me.plays > 1 ? 'known' : me.listed ? 'gem' : 'new';
    mix.n++;
    if (kind !== 'known') mix[kind]++;
  }
  return mix;
}
/** Whether the next pick may be a liked song, with `liked` of `picked` so far (the first may be). */
export const likedRoom = (liked, picked, share = LIKED_SHARE) => liked < Math.max(1, Math.round((picked + 1) * share));
/** While you look for something new (two known songs skipped within ten minutes, app.js EXPLORE):
    about seven in ten picks barely heard instead of three, and one in seven liked instead of three in ten. */
export const EXPLORE_NEW = .7, EXPLORE_LIKED = .15;
/** A known song skipped early rests (app.js TIRED): less likely for a week, fading. */
export const tiredFor = (me, now) => (me?.tired ? Math.max(0, 1 - (now - me.tired) / (7 * 864e5)) : 0);
/** What a new song or an old gem is worth while its share is not reached. */
const WANT = .12;
/** Likeness from which two songs of one title by different names are one song. */
const SAME_SOUND = .6;
export function radio(seed, tracks, n = 30, skip = new Set(), opts = {}) {
  if (!seed?.v) return [];
  const { taste = () => null, avoid = [], hour = new Date().getHours(), now = Date.now(), random = Math.random, mood = null } = opts;
  const pool = tracks.filter((t) => t.v && t.id !== seed.id && !skip.has(t.id));
  const away = avoid.filter((t) => t?.v);
  const clock = hour >= 23 || hour < 6 ? -.12 : hour < 9 ? -.05 : hour >= 13 && hour < 19 ? .04 : 0;
  const goal = mood ? mood.energy : seed.energy != null ? clamp(seed.energy + clock, .05, .95) : null;
  // The same title by another name is the same song when it sounds the same (one upload credited twice).
  const titles = new Map([[songName(seed.title), seed.v]]);
  const songs = new Set([songKey(seed)]), artists = [firstArtist(seed.artist || '')];
  // What does not change from pick to pick is worked out once per song (a pick on 1,900 songs
  // took 60 ms, now a few): its place against the mood, the seed, its name, what was skipped, its taste.
  const fix = pool.map((t) => {
    let base = 0;
    if (t.name && seed.name) base += .06 * dot(t.name, seed.name);
    base += .20 * (opts.affinity?.get(t.id) || 0);
    if (opts.gain) base += opts.gain(t);
    for (const x of away) base -= .25 * Math.max(0, dot(t.v, x.v) - .35);
    return { tier: mood ? mood.tier(t) : 0, fit: mood ? mood.score(t) : dot(t.v, seed.v), base, me: taste(t), kind: kindOf(taste(t), now), key: songKey(t), title: songName(t.title), artist: firstArtist(t.artist || '') };
  });
  const out = [];
  const mix = opts.mix || { n: 0, liked: 0, new: 0, gem: 0 };
  let prev = seed, fresh = mix.new, loved = mix.liked, gems = mix.gem;
  while (out.length < n && pool.length) {
    const k = out.length, pull = .6 * .96 ** k;
    // The energy path: from the seed to the goal over six songs, then held there.
    const target = goal == null ? null : mood ? goal : seed.energy + (goal - seed.energy) * Math.min(1, (k + 1) / 6);
    const far = mix.n + k;
    const wantNew = fresh < Math.round((far + 1) * (opts.explore ? EXPLORE_NEW : NEW_SHARE));
    const wantGem = gems < Math.round((far + 1) * GEM_SHARE);
    const roomLiked = likedRoom(loved, far, opts.explore ? EXPLORE_LIKED : LIKED_SHARE);
    let best = -1, bestScore = -Infinity, bestTier = 3;
    for (let i = 0; i < pool.length; i++) {
      const t = pool[i], f = fix[i];
      const near = dot(t.v, prev.v);
      if (near > .93 || songs.has(f.key)) continue;
      const twin = f.title && titles.get(f.title);
      if (twin && dot(twin, t.v) > SAME_SOUND) continue;
      const tier = f.tier;
      if (tier > bestTier) continue;
      let s = (mood ? .7 * f.fit + .3 * near : pull * f.fit + (1 - pull) * near) + f.base;
      const gap = tempoGap(prev.feel, t.feel);
      if (gap !== Infinity) s += gap < .1 ? .06 * (1 - gap / .1) : -.03;
      if (target != null && t.energy != null) { const off = Math.abs(t.energy - target); s -= .3 * off + .6 * Math.max(0, off - .1); }
      if (prev.energy != null && t.energy != null) s -= .4 * Math.max(0, Math.abs(t.energy - prev.energy) - .15);
      const me = f.me;
      if (me) {
        if (!opts.affinity?.has(t.id)) s -= .2 * ((me.skips + .5) / (me.plays + me.skips + 2) - .25);
        if (me.liked) s += roomLiked ? .1 : -.3;
        const days = me.last ? (now - me.last) / 864e5 : Infinity;
        if (days < 1) s -= .12; else if (days < 3) s -= .05;
        s -= .3 * tiredFor(me, now);
        if (opts.explore && me.plays >= 3) s -= .06;
      }
      if (f.kind === 'new') s += wantNew ? WANT : -.02;
      else if (f.kind === 'gem') s += wantGem ? WANT : 0;
      const a = f.artist;
      if (a) { const back = artists.lastIndexOf(a); if (back >= 0 && artists.length - back <= 2) s -= .2; else if (back >= 0 && artists.length - back <= 4) s -= .07; }
      s += (random() - .5) * (opts.dice || .03);
      if (tier < bestTier || s > bestScore) { bestTier = tier; bestScore = s; best = i; }
    }
    if (best < 0) break;
    prev = pool.splice(best, 1)[0];
    const [f] = fix.splice(best, 1);
    out.push(prev);
    songs.add(f.key);
    if (f.title) titles.set(f.title, prev.v);
    artists.push(f.artist);
    if (f.kind === 'new') fresh++; else if (f.kind === 'gem') gems++; else if (f.kind === 'liked') loved++;
  }
  return out;
}

/** Shuffled, then spread so one artist does not play twice in a row when it can be helped. */
export function spreadArtists(list, artistOf) {
  const a = list.map((x) => firstArtist(artistOf(x) || ''));
  for (let i = 1; i < list.length; i++) {
    if (!a[i] || a[i] !== a[i - 1]) continue;
    const j = a.findIndex((x, k) => k > i && x !== a[i - 1] && (k + 1 >= a.length || a[k + 1] !== a[i]) && a[k - 1] !== a[i]);
    if (j < 0) continue;
    [list[i], list[j]] = [list[j], list[i]];
    [a[i], a[j]] = [a[j], a[i]];
  }
  return list;
}

/** Small seeded random numbers, so mixes come out the same every time. */
function rng(seed) {
  return () => {
    seed = (seed + 0x6d2b79f5) | 0;
    let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/** Spherical k-means with k-means++ seeding; the best of several seeded runs.
 *  Gives exactly what the plain version gave (the same mixes), with a third of
 *  the work: one dot product per song and centre, the nearest centre kept while
 *  seeding, and a run ends once no song changes group (nothing moves after that). */
export function kmeans(vecs, k, runs = 8, iters = 25) {
  let best = null;
  const n = vecs.length;
  for (let r = 0; r < runs; r++) {
    const rand = rng(r + 1);
    const cents = [vecs[Math.floor(rand() * n)]];
    const near = vecs.map((v) => 1 - dot(v, cents[0]));
    while (cents.length < k) {
      const d = near.map((x) => Math.max(0, x) ** 2);
      let pick = rand() * d.reduce((a, b) => a + b, 0), i = 0;
      while (i < d.length - 1 && (pick -= d[i]) > 0) i++;
      cents.push(vecs[i]);
      const c = vecs[i];
      for (let j = 0; j < n; j++) near[j] = Math.min(near[j], 1 - dot(vecs[j], c));
    }
    let assign = [];
    for (let it = 0; it < iters; it++) {
      const was = assign;
      assign = vecs.map((v) => {
        let b = 0, top = dot(v, cents[0]);
        for (let j = 1; j < k; j++) { const s = dot(v, cents[j]); if (s > top) { top = s; b = j; } }
        return b;
      });
      if (it && assign.every((a, i) => a === was[i])) break;
      for (let j = 0; j < k; j++) {
        const members = vecs.filter((_, i) => assign[i] === j);
        if (members.length) cents[j] = normalize(mean(members));
      }
    }
    const cost = vecs.reduce((s, v, i) => s + 1 - dot(v, cents[assign[i]]), 0);
    if (!best || cost < best.cost) best = { assign, cents: cents.slice(), cost };
  }
  return best;
}

/** The words that fit these songs best, strongest first. */
export function wordsFor(tracks) {
  const withZ = tracks.filter((t) => t.z?.length === VIBES.length);
  if (!withZ.length) return [];
  return VIBES.map((w, j) => [w, withZ.reduce((s, t) => s + t.z[j], 0) / withZ.length])
    .sort((a, b) => b[1] - a[1]);
}
export function vibesOf(track, n = 2) {
  if (!track?.z) return [];
  return wordsFor([track]).filter(([, s]) => s > .8).slice(0, n).map(([w]) => w);
}
/** Words that describe some part of this library well, for browsing. */
export function topVibes(tracks, n = 14) {
  const count = new Map();
  for (const t of tracks) for (const w of vibesOf(t, 2)) count.set(w, (count.get(w) || 0) + 1);
  return [...count.entries()].sort((a, b) => b[1] - a[1]).slice(0, n).map(([w]) => w);
}

/** Groups of songs that sound alike, each named after what it sounds like. */
export function mixes(tracks) {
  const plan = mixPlan(tracks);
  return plan ? mixesFrom(plan, kmeans(plan.list.map((t) => t.v), plan.k)) : [];
}
/** The songs mixes are made of and how many groups; the grouping itself can run elsewhere (mix-worker.js). */
export function mixPlan(tracks) {
  // Sorted by id: the same library always gives the same mixes.
  const list = tracks.filter((t) => t.v).sort((a, b) => (a.id < b.id ? -1 : 1));
  if (list.length < 6) return null;
  return { list, k: Math.max(2, Math.min(10, Math.round(Math.sqrt(list.length)))) };
}
export function mixesFrom({ list }, { assign, cents }) {
  const groups = cents.map((c, j) => {
    const near = new Map(list.filter((_, i) => assign[i] === j).map((t) => [t, dot(t.v, c)]));
    return { tracks: [...near.keys()].sort((a, b) => near.get(b) - near.get(a)) };
  }).filter((g) => g.tracks.length >= Math.max(3, Math.round(list.length * .04)))
    .sort((a, b) => b.tracks.length - a.tracks.length);
  const used = new Set();
  return groups.map((g, j) => {
    // Only label a shared feeling. One extreme song should not name a whole mix.
    const words = wordsFor(g.tracks).filter(([w, score]) => {
      if (used.has(w) || score < .25) return false;
      const index = VIBES.indexOf(w);
      return g.tracks.filter(t => t.z?.[index] > 0).length > g.tracks.length / 2;
    }).map(([w]) => w);
    const name = words[0] || `Mix ${j + 1}`, also = words[1];
    used.add(name);
    return { id: g.tracks[0].id.slice(0, 8), name, also, tracks: g.tracks };
  });
}

/** Songs ranked against a description: by how they sound (both models) and by their names. */
export function byDescription(tracks, clapQuery, gemmaQuery) {
  const list = tracks.filter((t) => t.clap && t.eg);
  if (!list.length) return [];
  const z = (xs) => {
    const m = xs.reduce((a, b) => a + b, 0) / xs.length;
    const sd = Math.sqrt(xs.reduce((a, b) => a + (b - m) ** 2, 0) / xs.length) || 1;
    return xs.map((x) => (x - m) / sd);
  };
  const a = z(list.map((t) => dot(t.clap, clapQuery)));
  const e = z(list.map((t) => dot(t.eg, gemmaQuery)));
  const n = z(list.map((t) => (t.name ? dot(t.name, gemmaQuery) : 0)));
  return list.map((t, i) => [t, .4 * a[i] + .4 * e[i] + .2 * n[i]])
    .sort((x, y) => y[1] - x[1])
    .filter(([, s]) => s > .7)
    .map(([t]) => t);
}

export const titleCase = (s = '') => s.replace(/(^|\s)([a-z])/g, (_, sp, c) => sp + c.toUpperCase()).replace(/\bR&b\b/, 'R&B');
