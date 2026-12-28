// Is a found song (from a music source plugin) the song a list wants? Shared by
// the home (link imports) and the app (getting a wanted song), so both decide alike.
// The library's own search (lookThrough) reads names the same way.
//
// A song from a list is matched by its title, its artists and its length.
// Anything that makes it another recording is a different song, never a near
// match: a version word ("Slowed", "Remix", "Live", "Remake"), other featured
// artists ("feat. A" against "feat. A & B"), another lead artist (a collab
// remake of a song by one of its artists), or a length more than a few seconds
// off. A style a remix is made in ("Hardstyle", "Funk Remix", "Club Mix",
// "Radio Edit") is a version too, even at the same length: "MONTAGEM POLYCHROME
// HARDSTYLE" by vxnrsh, 104 s, is not "MONTAGEM POLYCHROME" by TRXSHBXY, 104 s.
// A song by nobody the list names is never taken, whatever its title and
// length ("Past Lives" by someone else, 152 s, is not "Past Lives" by
// sapientdream, 153 s). Anything unsure is skipped, never guessed.
//
// Search does not always show the right version (it showed the album cut of
// "Past Lives", not the single the list had), so when it finds nothing that
// fits, the lead artist's own page is read: their releases with this title,
// each with its songs and their lengths.

// Words that only describe a release, never a different recording.
const NOISE = new Set(['remaster', 'remastered', 'version', 'original', 'mix', 'edit', 'radio', 'single', 'album', 'clean', 'explicit', 'mono', 'stereo', 'from', 'the', 'feat', 'ft', 'featuring', 'with', 'prod', 'by']);
// Version words that change the recording, so they must be on both sides.
const DIFFERS = new Set(['slowed', 'reverb', 'sped', 'speed', 'nightcore', 'daycore', 'remix', 'live', 'acoustic', 'instrumental', 'acapella', 'extended', 'karaoke', 'cover', 'remake', 'reimagined', 'rework', 'reworked', 'redux', 'rerecorded', 'bootleg', 'vip', 'flip', 'mashup', 'demo', 'reprise', 'orchestral', 'piano', 'lofi', 'unplugged', 'chopped', 'screwed', '8d', 'ultra', 'super', 'hyper']);

const fold = (s) => String(s || '').normalize('NFKD').replace(/\p{M}+/gu, '').toLowerCase();
const words = (s) => fold(s).replace(/&/g, ' and ').split(/[^\p{L}\p{N}]+/u).filter(Boolean);

/** `fold` for search alone (matching songs reads names as it always did): letters that come apart into no accent, as people type them. */
const PLAIN = { ß: 'ss', ø: 'o', ł: 'l', đ: 'd', æ: 'ae', œ: 'oe', '’': "'", '‘': "'", 'ʼ': "'" };
const plain = (s) => fold(s).replace(/[ßøłđæœ’‘ʼ]/g, (c) => PLAIN[c]);
/** What search reads of each thing in `list`, folded once: its name, and all it is found by. `say(x)`: its name first, then the rest. */
export const searchable = (list, say) => list.map((x) => { const said = say(x); return { x, name: plain(said[0]), all: plain(said.join(' ')) }; });
/** Looks through the library as the phone does (Search.kt): accents never count, every typed word has to be
    somewhere, in any order, and names that start with the first one come first. */
export function lookThrough(texts, q) {
  const typed = plain(q).split(/\s+/).filter(Boolean), first = [], rest = [];
  if (typed.length) for (const t of texts) if (typed.every((w) => t.all.includes(w))) (t.name.startsWith(typed[0]) ? first : rest).push(t.x);
  return [...first, ...rest];
}
/** A title without who it features: "Song (feat. X) - Slowed" → "song slowed". */
export function titleWords(s) {
  const t = fold(s)
    .replace(/[([]\s*(feat|ft|featuring|with|prod)\b[^)\]]*[)\]]/g, ' ')
    // Where it comes from is not part of the name: (From "TRON: Legacy"/Score), [Original Soundtrack].
    .replace(/[([]\s*from\b[^)\]]*[)\]]|[([][^)\]]*\b(soundtrack|ost|motion picture|score)\b[^)\]]*[)\]]/g, ' ')
    .replace(/\s(feat|ft|featuring)\.?\s.*?(?=\s[-([]|$)/g, ' ')
    .replace(/\bre-(record|work|make|imagine)/g, 're$1');
  return words(t);
}
// A year names a release ("[2022 Remaster]"), not another song.
const YEAR = /^(19|20)\d\d$/;
const coreOf = (ws) => ws.filter((w) => !NOISE.has(w) && !DIFFERS.has(w) && !YEAR.test(w));
const versionOf = (ws) => new Set(ws.filter((w) => DIFFERS.has(w)).map((w) => (w === 'speed' ? 'sped' : w === 'reworked' ? 'rework' : w)));

// Only for fitting songs (song keys stay as imports stored them): the styles a
// remix or an edit is made in, versions as much as DIFFERS. Genre words that are
// often part of a name ("MONTAGEM X FUNK", "BRAZILIAN PHONK MANO") are fine when
// both titles have them; on one side only they are another recording.
const STYLES = new Set(['hardstyle', 'jumpstyle', 'hardtekk', 'hardtek', 'tekk', 'frenchcore', 'rawstyle', 'gabber', 'techno', 'phonk', 'funk', 'boosted', 'bassboosted', 'remixed', 'mix', 'edit']);
// A remix, a mix or an edit is named by the word before it: whose or which ("Skrillex Remix", "Funk Remix", "Club Mix").
const MADE = new Set(['remix', 'mix', 'edit', 'version', 'bootleg', 'flip', 'rework', 'reworked', 'vip', 'cover']);
// Only a change of tempo makes the length tell the cuts of a song apart; a remix can be as long as its original.
const TEMPO = new Set(['slowed', 'sped', 'nightcore', 'daycore', 'screwed', 'ultra', 'super', 'hyper']);
const WITH_TEMPO = new Set([...TEMPO, 'reverb', 'chopped']);
// Words that name an upload, not the song in it.
const UPLOAD = new Set(['official', 'audio', 'video', 'lyrics', 'lyric', 'visualizer', 'visualiser', 'hd', '4k', 'hq', 'music', 'mv']);
/** A title's words for fitting: its core and its kind (version, style, whose remix). */
function cut(ws) {
  const kind = versionOf(ws), rest = [];
  ws.forEach((w, i) => {
    // "Original Mix" is the original.
    if (w === 'mix' && ws[i - 1] === 'original') return;
    if (STYLES.has(w)) kind.add(w === 'bassboosted' ? 'boosted' : w === 'remixed' ? 'remix' : w);
    else if (MADE.has(ws[i + 1]) && !NOISE.has(w) && !DIFFERS.has(w) && !UPLOAD.has(w) && !YEAR.test(w) && w !== 'up' && w !== 'down') kind.add(w);
    else rest.push(w);
  });
  return { core: coreOf(rest), kind };
}
/** A song's name whatever its version: "FUNK RYZEN", "FUNK RYZEN (Super Slowed)" and "FUNK RYZEN - Sped Up" are one song. */
const NAMES = new Map(); // a radio asks for the whole library's names again and again
export function songName(title) {
  const key = String(title || '');
  let name = NAMES.get(key);
  if (name == null) {
    if (NAMES.size > 20000) NAMES.clear();
    NAMES.set(key, (name = nameOf(key)));
  }
  return name;
}
function nameOf(title) {
  const version = (s) => words(s).some((w) => DIFFERS.has(w));
  // A bracket or a tail that names a version goes whole ("(Slowed to Perfection)"), a tail that is a name stays ("X - Part 2").
  const bare = title.replace(/[([][^)\]]*[)\]]/g, (m) => (version(m) ? ' ' : m)).replace(/\s[-\u2013]\s[^-\u2013]*$/, (m) => (version(m) ? ' ' : m));
  const ws = titleWords(bare), tempo = { up: ['sped', 'speed'], down: ['slowed'] };
  const name = cut(ws.filter((w, i) => !tempo[w]?.includes(ws[i - 1]))).core;
  // A song may be called "Slowed" or "Funk": then that is its name.
  return (name.length ? name : ws.length ? ws : titleWords(title)).join(' ');
}
/**
 * Songs already there, whatever their version: `has(x)` says whether one of them is x's song, by one of
 * its artists (an unknown artist could be anyone); `add(x)` puts one in and says whether it was new.
 * Suggestions never bring one song twice, slowed or sped up (December 2026).
 */
export function songsSeen(list = []) {
  const by = new Map();
  const has = (x) => {
    const there = by.get(songName(x.title));
    if (!there) return false;
    const who = artistsOf(x.artist);
    return !who.length || there.has('') || who.some((a) => there.has(a));
  };
  const add = (x) => {
    const fresh = !has(x), name = songName(x.title), who = artistsOf(x.artist);
    if (!name) return true;
    if (!by.has(name)) by.set(name, new Set());
    for (const a of who.length ? who : ['']) by.get(name).add(a);
    return fresh;
  };
  for (const x of list) add(x);
  return { has, add };
}

// "DJ Paul Elstak" is "Paul Elstak", "The Prodigy" is "Prodigy": a title in front of a name is not part of it.
export const artistsOf = (s) => fold(s).split(/\s*(?:,|;|&|\/|·|\bx\b|\band\b|\bfeat\.?|\bft\.?|\bfeaturing|\bwith|\bvs\.?)\s*/)
  .map((a) => { const w = words(a); if (w.length > 1 && ['dj', 'mc', 'the'].includes(w[0])) w.shift(); return w.join(''); }).filter(Boolean);
/** Who a title says it features: "Song (feat. A & B)" → {a, b}; empty when it names nobody. */
export function featuring(title) {
  const m = /[([]\s*(?:feat|ft|featuring|with)\b\.?\s*([^)\]]*)[)\]]|\s(?:feat|ft|featuring)\.?\s(.*?)(?=\s[-([]|$)/i.exec(String(title || ''));
  return new Set(m ? artistsOf(m[1] ?? m[2]) : []);
}

/** A key that finds the same song in two lists, whatever their spelling: title core, version, first artist. */
export function songKey(title, artist) {
  const ws = titleWords(title);
  // Kept as it was when imports stored their keys: the first name, any "The" or "DJ" included.
  const lead = fold(artist).split(/\s*(?:,|;|&|\/|\bx\b|\band\b|\bfeat\.?|\bft\.?|\bfeaturing|\bwith|\bvs\.?)\s*/).map((a) => words(a).join('')).find(Boolean) || '';
  return `${coreOf(ws).join(' ')}|${[...versionOf(ws)].sort().join(' ')}|${lead}`;
}

/** How alike two cores are, 0 to 1. */
function likeness(A, B) {
  if (!A.length || !B.length) return A.join(' ') === B.join(' ') ? 1 : 0;
  if (A.join(' ') === B.join(' ')) return 1;
  const sa = new Set(A), sb = new Set(B);
  const both = [...sa].filter((w) => sb.has(w)).length;
  return (2 * both) / (sa.size + sb.size);
}
const sameSet = (a, b) => a.size === b.size && [...a].every((x) => b.has(x));
// "JazeCinema" and "Jaze Cinema" are one artist (artistsOf drops the spaces);
// a longer name holding a shorter one ("SayMaxWell" in "Sayonara Maxwell") is not.
const sameArtist = (a, b) => a === b;

/**
 * An upload (a source marks it `video`) read as songs: its name is usually
 * "Artist - Title (Version)", sometimes "Title - Artist", or a bare title from the
 * artist's own channel. Each reading is fitted and the best one counts, with the
 * same strict rules as any song (version, length, a named artist).
 */
export function readings(x) {
  if (!x?.video) return [x];
  const name = String(x.upload || x.title || ''), channel = String(x.channel || x.artist || '');
  const out = [{ ...x, title: name, artist: channel }];
  // A dash splits artist from title; a middle dot or a bar only when there is no dash
  // ("DJ Zarek · SUNJI · ALZO - MONTAGEM VOCA" lists its artists with dots).
  const parts = name.split(/\s+[-\u2013\u2014]\s+/).length > 1 ? name.split(/\s+[-\u2013\u2014]\s+/) : name.split(/\s+[·|]\s+/);
  if (parts.length > 1) {
    const [a, ...rest] = parts, b = rest.join(' - ');
    out.push({ ...x, artist: a, title: b }, { ...x, artist: b, title: a });
    // "Analog Horror Funk - Super Slowed" from qq Pues: the channel's song, its version after the dash.
    out.push({ ...x, artist: channel, title: `${a} (${b})` });
  }
  return out;
}

/** How well a found song fits a wanted one, 0 to 1; 0 means it is a different song. */
export function fit(want, x) {
  if (x?.video) return Math.max(0, ...readings(x).map((r) => fitOne(want, { ...r, video: false })));
  return fitOne(want, x);
}
function fitOne(want, x) {
  const W = cut(titleWords(want.title)), X = cut(titleWords(x.title));
  const d = want.seconds && x.duration ? Math.abs(want.seconds - x.duration) : null;
  const wv = W.kind, xv = X.kind;
  // A source sometimes drops the version from a title: an EP's five cuts all
  // read "AL NACER!" there and "AL NACER! (Sped Up)" at Spotify and Apple. A found
  // song naming no version counts only at the same length to the second, and
  // only for a change of tempo ("Slowed", "Sped Up"): a remix or a style can be
  // exactly as long as the original.
  const unnamed = !xv.size && [...wv].some((w) => TEMPO.has(w)) && [...wv].every((w) => WITH_TEMPO.has(w)) && d != null && d <= 1;
  if (!sameSet(wv, xv) && !unnamed) return 0;
  const title = likeness(W.core, X.core);
  if (title < 0.75) return 0;
  // A word one title has and the other has not, besides what names an upload ("Official Audio").
  const other = W.core.some((w) => !X.core.includes(w) && !UPLOAD.has(w)) || X.core.some((w) => !W.core.includes(w) && !UPLOAD.has(w));
  // A word more or less in the name ("AL NACER! - JUMPSTYLE (Sped Up)" for
  // "AL NACER! - Sped Up") is another mix unless the length says otherwise.
  if (title < 1 && !(d != null && d <= 2)) return 0;
  // Both name who they feature, and not the same people: another collab.
  const wf = featuring(want.title), xf = featuring(x.title);
  if (wf.size && xf.size && !sameSet(wf, xf)) return 0;
  const wa = artistsOf(want.artist), xa = artistsOf(x.artist);
  // Featured artists often sit in the title instead of the artists, on either side.
  const wAll = new Set([...wa, ...wf]);
  const xAll = new Set([...xa, ...xf]);
  const has = (set, a) => [...set].some((b) => sameArtist(a, b));
  // A different length means a different recording (or the wrong song with the same name).
  if (d != null && d > 12) return 0;
  const length = d == null ? 0.6 : d <= 2 ? 1 : d <= 5 ? 0.85 : 0.5;
  const shared = wa.filter((a) => has(xAll, a)).length;
  let artist;
  if (!wa.length) artist = 0.5;
  else if (!shared) return 0;
  else {
    // The lead artists must be on both sides. "Jaze Cinema, SayMaxWell" is another
    // recording than "SayMaxWell & MiatriSs" of the same title, though they share one.
    // Another lead counts only at the same length to the second, and with the same name:
    // another word as well is someone else's mix ("MONTAGEM POLYCHROME CORAL" by vxnrsh).
    const leadsMeet = has(xAll, wa[0]) && (!xa.length || has(wAll, xa[0]));
    if (!leadsMeet && !(d != null && d <= 1 && !other)) return 0;
    artist = leadsMeet ? (shared === wa.length ? 1 : 0.9) : 0.7;
  }
  if (artist < 0.9 && d != null && d > 5) return 0;
  return title * 0.45 + artist * 0.35 + length * 0.2;
}

/**
 * Two searches, then the lead artist's releases of this title; the best fit at
 * 0.7 or more, else { skip: reason }. `catalogue` reads the source's pages:
 * { artist(name) → { albums, singles, top }, album(id) → { tracks } }. `name` is
 * the source's name, for the reason a song was skipped.
 */
export async function matchSong(want, searchWeb, catalogue = null, name = '') {
  const firstArtist = (want.artist || '').split(/,|&| x /i)[0].trim();
  const bare = (want.title || '').replace(/[([]\s*(feat|ft|featuring|with)\b[^)\]]*[)\]]/gi, '').trim();
  const seen = new Map(), hits = [];
  let best = null, bestFit = 0;
  for (const q of [`${firstArtist} ${bare}`, `${bare} ${want.artist || ''}`]) {
    let found = [];
    try { found = await searchWeb(q.trim(), 12); } catch (err) { if (!seen.size) throw err; }
    for (const x of found) {
      if (seen.has(x.id)) continue;
      hits.push(x);
      const f = fit(want, x);
      seen.set(x.id, f);
      if (f > bestFit) { best = x; bestFit = f; }
    }
    if (bestFit >= 0.9) break;
  }
  if (bestFit < 0.9 && catalogue) {
    try {
      for (const x of await fromReleases(want, firstArtist, catalogue, hits)) {
        if (seen.has(x.id)) continue;
        const f = fit(want, x);
        seen.set(x.id, f);
        if (f > bestFit) { best = x; bestFit = f; }
      }
    } catch { /* the search's answer stands */ }
  }
  if (best && bestFit >= 0.7) return { song: best, fit: +bestFit.toFixed(2), found: [...seen.keys()] };
  const at = name ? ` on ${name}` : '';
  return { skip: seen.size ? `No matching song${at}` : `Not found${at}`, found: [...seen.keys()] };
}

/**
 * The songs on releases that may hold this title, with their lengths (six
 * releases at most): releases named exactly like the song or its album first
 * (the albums of what search found by these artists, an EP whose cuts the
 * source left unnamed, then the lead artist's own singles and albums), then near names.
 * Strangers' releases of the same name never count.
 */
async function fromReleases(want, name, catalogue, hits) {
  const W = cut(titleWords(want.title));
  const core = (title) => coreOf(titleWords(title)).join(' ');
  const near = (title) => { const t = cut(titleWords(title)); return (sameSet(t.kind, W.kind) || !t.kind.size) && likeness(W.core, t.core) >= 0.75; };
  const exact = (title) => core(title) === core(want.title) || (!!want.album && core(title) === core(want.album));
  const wa = artistsOf(want.artist);
  const ours = hits.filter((x) => x.albumId && artistsOf(x.artist).some((a) => wa.includes(a))).map((x) => ({ id: x.albumId, title: x.album || '' }));
  const page = name ? await catalogue.artist(name).catch(() => null) : null;
  const own = [...(page?.singles || []), ...(page?.albums || [])].map((r) => ({ id: r.id, title: r.title }));
  // A popular song on an album whose name is not the song's.
  const popular = (page?.top || []).filter((x) => x.albumId && near(x.title)).map((x) => ({ id: x.albumId, title: x.title }));
  const ids = [];
  const add = (r) => { if (r.id && !ids.includes(r.id)) ids.push(r.id); };
  for (const r of [...ours, ...own, ...popular]) if (exact(r.title)) add(r);
  for (const r of [...ours, ...own, ...popular]) if (near(r.title)) add(r);
  const out = [];
  for (const id of ids.slice(0, 6)) {
    const album = await catalogue.album(id).catch(() => null);
    for (const x of album?.tracks || []) if (near(x.title)) out.push(x);
  }
  return out;
}
