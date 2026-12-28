// Device and home use the same source budget. Only the callbacks know where
// music lives. Never send votes, library titles or embedding vectors to plugins.
import { artistsOf, songName, songsSeen } from './match.js';
import { versionOf } from './importers.js';

const day = 86400000;
/** How many songs a row is given, new ones or new releases (more than the widest window shows), and how often one run asks on to get there. */
export const ROW = 24, NEWS = 24, ROUNDS = 6;
const clean = value => typeof value === 'string' ? value.trim().replace(/\s+/g, ' ') : '';
const key = value => clean(value).normalize('NFKC').toLowerCase();
const list = (value, n = 40) => Array.isArray(value) ? value.slice(0, n).filter(Boolean) : [];
const empty = () => ({ releases: [], suggestions: [] });

function dateOf(item) {
  for (const raw of [item?.releaseDate, item?.released, item?.date]) {
    const date = clean(raw).match(/^(\d{4}-\d\d-\d\d)(?:T|$)/)?.[1];
    if (!date) continue;
    const time = Date.parse(date);
    if (Number.isFinite(time) && new Date(time).toISOString().startsWith(date)) return time;
  }
  return null;
}

function affinities(rows) {
  const artists = new Map();
  for (const { artist, weight } of rows) {
    const name = clean(artist), id = key(name);
    if (!id || id === 'unknown artist' || name.length > 150 || !Number.isFinite(weight)) continue;
    const vote = artists.get(id) || { name, weight: 0 };
    vote.weight += weight;
    artists.set(id, vote);
  }
  return artists;
}

function seeds(artists, turn, done = () => false) {
  const pool = [...artists.values()].filter(a => a.weight > 0 && !done(a.name)).sort((a,b) => b.weight - a.weight);
  if (pool.length <= 2) return pool;
  // Rotate through the favourites while leaving one place for the longer tail.
  const head = turn % Math.min(pool.length, 4), other = turn % (pool.length - 1);
  return [pool[head], pool[other >= head ? other + 1 : other]];
}

export async function discover({ rows, artist, album, search, kept, rank, known = () => false,
  want = ROW, active = () => true, now = Date.now() }) {
  // A run every four hours: the next one begins with other favourites.
  const turn = Math.floor(now / (4 * 3600000));
  const artists = affinities(rows);
  if (!seeds(artists, turn).length || !active()) return empty();
  const recent = time => time != null && time <= now && now - time <= 90 * day;
  // One question once in a run, whichever favourite leads to it.
  const asked = new Map();
  function lookup(kind, id, fn, arg) {
    const name = kind + '\n' + id;
    if (!asked.has(name)) asked.set(name, (async () => {
      if (!active()) return null;
      try { return await fn(arg); } catch { return null; }
    })());
    return asked.get(name);
  }
  // One place per song: its slowed, sped up and other versions share it.
  const items = [], byName = new Map();
  const heard = song => Number(!!(song.clap || song.eg)), plain = song => Number(!versionOf(song.title));
  function add(song, followed = false, parentDate = null) {
    if (!song?.id || !clean(song.artist) || !clean(song.title) || song.have || kept(song) || known(song)) return;
    if (artists.get(key(song.artist))?.weight < 0) return;
    const time = dateOf(song) ?? parentDate;
    if (time > now) return;
    const release = followed && recent(time) ? time : undefined;
    const name = songName(song.title), who = artistsOf(song.artist);
    const others = byName.get(name) || [];
    const previous = others.find(x => artistsOf(x.song.artist).some(a => who.includes(a)));
    if (!previous) {
      const item = { song, release };
      items.push(item);
      byName.set(name, [...others, item]);
      return;
    }
    const twin = key(previous.song.title) === key(song.title);
    // Keep sound evidence, then the song itself before a version of it.
    if ((heard(song) - heard(previous.song) || plain(song) - plain(previous.song)) > 0) {
      previous.release = release ?? (twin ? previous.release : undefined);
      previous.song = song;
    } else if (twin) previous.release = release ?? previous.release;
  }
  const enough = () => {
    const counts = new Map();
    let n = 0;
    for (const { song, release } of items) {
      const by = key(song.artist), count = counts.get(by) || 0;
      if (release || count >= 2) continue;
      counts.set(by, count + 1);
      n++;
    }
    return n >= want;
  };
  // Two favourites at a time, on to the next two until the row is full or nobody new is left to ask.
  for (let round = 0; round < ROUNDS && !enough(); round++) {
    const before = asked.size;
    // Keep the result order independent of which plugin call finishes first.
    const pages = await Promise.all(seeds(artists, turn, name => asked.has('artist\n' + key(name))).map(async ({ name }) => {
      const page = await lookup('artist', key(name), artist, name);
      const matches = song => key(song.artist) === key(name);
      const records = [...list(page?.singles), ...list(page?.albums)]
        .filter(r => r.id && dateOf(r) <= now);
      const released = r => dateOf(r) ?? Date.UTC(Number(r.year || clean(r.sub).match(/\b\d{4}\b/)?.[0]) || 0, 0);
      const record = records.sort((a,b) => released(b) - released(a))[0];
      const similar = list(page?.similar).map(a => clean(a.name)).filter(n => n && n.length <= 150);
      const target = similar.length ? similar[(turn + round) % similar.length] : name;
      const [detail, found] = await Promise.all([
        record && lookup('album', record.id, album, { ...record, artist: name, source: page.source || record.source }),
        lookup('search', key(target), search, target),
      ]);
      return { matches, page, detail, record, found, target };
    }));
    for (const { matches, page, detail, record, found, target } of pages) {
      for (const song of list(detail?.tracks).filter(matches)) add(song, true, dateOf(detail) ?? dateOf(record));
      for (const song of list(page?.top).filter(matches)) add(song, true);
      for (const song of list(found)) if (key(song.artist) === key(target)) add(song, matches(song));
    }
    if (!active()) return empty();
    if (asked.size === before) break;
  }

  items.sort((a,b) => (b.release || 0) - (a.release || 0));
  // Interleave artists before the 48-vector budget so an album cannot
  // crowd out other artists.
  const positions = new Map();
  for (const item of items) {
    const by = key(item.song.artist);
    item.position = positions.get(by) || 0;
    positions.set(by, item.position + 1);
  }
  items.sort((a,b) => a.position - b.position);
  const vectors = items.map(x => x.song).filter(s => typeof s.clap === 'string' && typeof s.eg === 'string'
    && s.clap.length <= 4200 && s.eg.length <= 4200).slice(0, 48);
  let ranked = [];
  if (vectors.length) try { ranked = list(await rank(vectors), 48); } catch { /* Without the ranker only songs with no sound evidence stay. */ }
  if (!active()) return empty();
  const order = s => ranked.includes(s) ? ranked.indexOf(s) : Infinity;
  const result = empty(), counts = new Map(), ids = new Set();
  items.sort((a,b) => Number(!!b.release) - Number(!!a.release) || order(a.song) - order(b.song));
  // Two by one artist; only a row still short of songs takes more of theirs.
  for (const cap of [2, 4]) for (const { song, release } of items) {
    if ((song.clap || song.eg) && !ranked.includes(song)) continue;
    const by = key(song.artist), count = counts.get(by) || 0;
    if (count >= cap || (cap > 2 && release) || ids.has(song.id)) continue;
    const group = release ? result.releases : result.suggestions;
    if (group.length >= (release ? NEWS : want)) continue;
    counts.set(by, count + 1);
    ids.add(song.id);
    const { clap, eg, ...preview } = song;
    // The date may only stand on its album: kept with the song, so it is known when it is no longer new.
    group.push(release && dateOf(preview) == null ? { ...preview, released: new Date(release).toISOString().slice(0, 10) } : preview);
  }
  return result;
}

/** What a run found, topped up with what earlier runs found: the row stays full when sources answer little. */
export function mergeFound(next, old, { gone = () => false, now = Date.now() } = {}) {
  const seen = songsSeen(), out = empty();
  const take = (group, n, songs, ok = () => true) => {
    for (const x of Array.isArray(songs) ? songs : []) {
      if (out[group].length >= n) return;
      if (!x?.id || !x.title || x.have || gone(x) || !ok(x) || seen.has(x)) continue;
      seen.add(x);
      out[group].push(x);
    }
  };
  const isNew = x => { const time = dateOf(x); return time != null && now - time <= 90 * day; };
  take('releases', NEWS, next?.releases);
  take('releases', NEWS, old?.releases, isNew);
  take('suggestions', ROW, next?.suggestions);
  take('suggestions', ROW, old?.suggestions);
  return out;
}
