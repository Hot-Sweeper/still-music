// Radio, autoplay and Freeplay must not play only liked songs (December 2026: "not every
// song has to be liked"): in a library where a fifth is liked and the liked songs carry the
// highest affinity (they are the profile's seeds), about three in ten picks are liked, never all, also when every
// song is planned on its own ("only liked songs, what should I find new there?": 56 of 64 were).
import test from 'node:test';
import assert from 'node:assert/strict';
import { radio } from '../../app/sound.js';
import { freeplay } from '../../app/freeplay.js';
import { pickBy } from '../../app/upnext.js';

function library(seed = 7) {
  let s = seed;
  const rnd = () => { s = (s * 1103515245 + 12345) & 0x7fffffff; return s / 0x7fffffff; };
  const unit = (v) => { const n = Math.hypot(...v); return v.map((x) => x / n); };
  const tracks = [], liked = new Set(), stats = new Map(), affinity = new Map();
  for (let i = 0; i < 300; i++) {
    const v = unit(Array.from({ length: 16 }, () => rnd() - .5 + (i % 3 === 0 ? .3 : 0)));
    const t = { id: 's' + i, artist: 'artist ' + (i % 60), title: 't' + i, v, energy: .3 + .4 * rnd() };
    tracks.push(t);
    const isLiked = i % 5 === 0;
    if (isLiked) liked.add(t.id);
    const plays = isLiked ? 4 + (i % 7) : i % 4 === 1 ? 2 : 0;
    stats.set(t.id, { plays, skips: 0, last: 0, liked: isLiked });
    // Liked songs match the taste best: each is its own seed.
    affinity.set(t.id, isLiked ? .85 + .1 * rnd() : .25 + .3 * rnd());
  }
  return { tracks, liked, opts: { taste: (t) => stats.get(t.id), affinity, avoid: [], now: 1e13, hour: 15 } };
}

test('radio and autoplay mix liked songs with others, about three in ten liked', () => {
  const { tracks, liked, opts } = library();
  let got = 0, all = 0;
  for (let k = 0; k < 12; k++) {
    let r = 0; const random = () => ((r = (r * 9301 + 49297 + k) % 233280) / 233280);
    const out = radio(tracks[k * 7], tracks, 20, new Set(), { ...opts, random });
    got += out.filter((t) => liked.has(t.id)).length; all += out.length;
  }
  const share = got / all;
  assert.ok(share > .15 && share < .4, `liked share ${share.toFixed(2)}`);
});

test('Freeplay mixes liked songs with others, about three in ten liked', () => {
  const { tracks, liked, opts } = library(11);
  let r = 1; const random = () => ((r = (r * 9301 + 49297) % 233280) / 233280);
  const played = [];
  for (let i = 0; i < 30; i++) played.push(...freeplay(tracks, played.slice().reverse(), 3, { ...opts, random }).map((t) => t.id));
  const share = played.filter((id) => liked.has(id)).length / played.length;
  assert.ok(share > .15 && share < .4, `liked share ${share.toFixed(2)}`);
});

test('a liked song still comes when it is far the best fit', () => {
  const unit = (v) => { const n = Math.hypot(...v); return v.map((x) => x / n); };
  const song = (id, v, liked) => ({ id, title: id, artist: 'by ' + id, v: unit(v), energy: .5, liked });
  const seed = song('seed', [1, 0, 0, 0], false);
  // Close to the seed (.86) but not versions of each other (sound.js sameSong: over .93).
  const close = [['a', [1, .6, 0, 0]], ['b', [1, 0, .6, 0]], ['c', [1, -.6, 0, 0]]].map(([id, v]) => song(id, v, true));
  const far = ['x', 'y', 'z'].map((id, i) => song(id, [0, 1, 0, .2 * i], false));
  const taste = (t) => ({ plays: t.liked ? 5 : 1, skips: 0, last: 0, liked: t.liked });
  // Past the share after the first pick, yet the near identical sounds still win over far ones.
  const out = radio(seed, [seed, ...far, ...close], 3, new Set(), { taste, now: 1e13, hour: 15, random: () => .5 });
  assert.deepEqual(out.map((t) => t.id).sort(), ['a', 'b', 'c']);
});

test('song by song, as a radio really plays, the shares hold too: few liked, new ones and old gems among them', () => {
  const { tracks, liked, opts } = library(5);
  const byId = new Map(tracks.map((t) => [t.id, t])), now = 1e13;
  // A third of the songs never liked lies in playlists and has not been heard for months.
  const gems = new Set(tracks.filter((t, i) => !liked.has(t.id) && i % 3 === 1).map((t) => t.id));
  const taste = (t) => ({ ...opts.taste(t), listed: gems.has(t.id) });
  let r = 3; const random = () => ((r = (r * 9301 + 49297) % 233280) / 233280);
  const got = [];
  for (const seed of ['s0', 's5', 's10', 's25', 's50', 's75']) { // liked songs, which used to bring only their like
    const events = [{ id: seed, how: 'picked', at: now }];
    for (let k = 0; k < 15; k++) {
      const [id] = pickBy(events, 1, { tracks, byId, taste, affinity: opts.affinity }, { now, hour: 15, random }).ids;
      got.push(id);
      events.push({ id, how: 'heard', at: now });
    }
  }
  const share = (f) => got.filter(f).length / got.length;
  assert.ok(share((id) => liked.has(id)) < .4, `liked ${share((id) => liked.has(id)).toFixed(2)}`);
  assert.ok(share((id) => gems.has(id)) > .15, `gems ${share((id) => gems.has(id)).toFixed(2)}`);
  assert.ok(share((id) => !liked.has(id) && !gems.has(id) && !opts.taste(byId.get(id)).plays) > .15, 'new ones');
});
