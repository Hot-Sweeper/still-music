// Device and home use the same source budget. Only the callbacks know where
// music lives. Never send votes, library titles or embedding vectors to plugins.
const day = 86400000;
const clean = value => typeof value === 'string' ? value.trim().replace(/\s+/g, ' ') : '';
const key = value => clean(value).normalize('NFKC').toLowerCase();
const list = value => Array.isArray(value) ? value.slice(0, 40).filter(Boolean) : [];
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

function seeds(artists, turn) {
  const pool = [...artists.values()].filter(a => a.weight > 0).sort((a,b) => b.weight - a.weight);
  if (pool.length <= 2) return pool;
  // Rotate through the favourites while leaving one place for the longer tail.
  const head = turn % Math.min(pool.length, 4), other = turn % (pool.length - 1);
  return [pool[head], pool[other >= head ? other + 1 : other]];
}

export async function discover({ rows, artist, album, search, kept, rank,
  active = () => true, now = Date.now() }) {
  const turn = Math.floor(now / 3600000);
  const artists = affinities(rows);
  const favourites = seeds(artists, turn);
  if (!favourites.length || !active()) return empty();
  const recent = time => time != null && time <= now && now - time <= 90 * day;
  async function lookup(fn, arg) {
    if (!active()) return null;
    try { return await fn(arg); } catch { return null; }
  }
  const searches = new Map();
  function find(query) {
    const id = key(query);
    if (!searches.has(id)) searches.set(id, lookup(search, query));
    return searches.get(id);
  }
  const pool = new Map();
  function add(song, followed = false, parentDate = null) {
    if (!song?.id || !clean(song.artist) || !clean(song.title) || song.have || kept(song)) return;
    if (artists.get(key(song.artist))?.weight < 0) return;
    const time = dateOf(song) ?? parentDate;
    if (time > now) return;
    const name = key(song.artist) + '\n' + key(song.title);
    const previous = pool.get(name);
    const release = followed && recent(time) ? time : previous?.release;
    // Keep sound evidence even when the same title also appears in search.
    const chosen = previous && (previous.song.clap || previous.song.eg || !(song.clap || song.eg)) ? previous.song : song;
    pool.set(name, { song: chosen, release });
  }
  // Keep the result order independent of which plugin call finishes first.
  const pages = await Promise.all(favourites.map(async ({ name }) => {
    const page = await lookup(artist, name);
    const matches = song => key(song.artist) === key(name);
    const records = [...list(page?.singles), ...list(page?.albums)]
      .filter(r => r.id && dateOf(r) <= now);
    const released = r => dateOf(r) ?? Date.UTC(Number(r.year || clean(r.sub).match(/\b\d{4}\b/)?.[0]) || 0, 0);
    const record = records.sort((a,b) => released(b) - released(a))[0];
    const similar = list(page?.similar).map(a => clean(a.name)).filter(n => n && n.length <= 150);
    const target = similar.length ? similar[turn % similar.length] : name;
    const [detail, found] = await Promise.all([
      record && lookup(album, { ...record, artist: name, source: page.source || record.source }),
      find(target),
    ]);
    return { matches, page, detail, record, found, target };
  }));
  for (const { matches, page, detail, record, found, target } of pages) {
    for (const song of list(detail?.tracks).filter(matches)) add(song, true, dateOf(detail) ?? dateOf(record));
    for (const song of list(page?.top).filter(matches)) add(song, true);
    for (const song of list(found)) if (key(song.artist) === key(target)) add(song, matches(song));
  }
  if (!active()) return empty();

  const items = [...pool.values()].sort((a,b) => (b.release || 0) - (a.release || 0));
  // Interleave artists before the 24-vector budget so an album cannot
  // crowd out other artists.
  const positions = new Map();
  for (const item of items) {
    const by = key(item.song.artist);
    item.position = positions.get(by) || 0;
    positions.set(by, item.position + 1);
  }
  items.sort((a,b) => a.position - b.position);
  const vectors = items.map(x => x.song).filter(s => typeof s.clap === 'string' && typeof s.eg === 'string'
    && s.clap.length <= 4200 && s.eg.length <= 4200).slice(0, 24);
  const ranked = vectors.length ? list(await lookup(rank, vectors)) : [];
  if (!active()) return empty();
  const order = s => ranked.includes(s) ? ranked.indexOf(s) : Infinity;
  const result = empty(), counts = new Map(), ids = new Set();
  for (const { song, release } of items.sort((a,b) => Number(!!b.release) - Number(!!a.release)
    || order(a.song) - order(b.song))) {
    if ((song.clap || song.eg) && !ranked.includes(song)) continue;
    const group = release ? result.releases : result.suggestions;
    const by = key(song.artist), count = counts.get(by) || 0;
    if (count >= 2 || group.length >= 6 || ids.has(song.id)) continue;
    counts.set(by, count + 1);
    ids.add(song.id);
    const { clap, eg, ...preview } = song;
    group.push(preview);
  }
  return result;
}
