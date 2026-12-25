// Turns Spotify and Apple Music exports into plain playlists:
// { name, source, items: [{ title, artist, album, seconds }] }.
// See docs/library-import.md for how to get each export.

export async function readExport(file) {
  const text = await readText(file);
  const name = file.name.replace(/\.[^.]+$/, '');
  const trimmed = text.trimStart();
  if (trimmed.startsWith('{') || trimmed.startsWith('[')) return fromSpotifyJson(JSON.parse(trimmed), name);
  if (trimmed.startsWith('<?xml') || trimmed.startsWith('<plist')) return fromAppleXml(trimmed);
  if (/^Name\t/.test(trimmed)) return [fromAppleTxt(trimmed, name)];
  throw new Error(`"${file.name}" is not a Spotify or Apple Music export this app knows.`);
}

async function readText(file) {
  const buf = new Uint8Array(await file.arrayBuffer());
  if (buf[0] === 0xff && buf[1] === 0xfe) return new TextDecoder('utf-16le').decode(buf.subarray(2));
  if (buf[0] === 0xfe && buf[1] === 0xff) return new TextDecoder('utf-16be').decode(buf.subarray(2));
  return new TextDecoder('utf-8').decode(buf);
}

/* Spotify privacy export: Playlist1.json, YourLibrary.json */
function fromSpotifyJson(data, fileName) {
  const lists = [];
  for (const pl of data.playlists || []) {
    const items = (pl.items || [])
      .map((it) => it.track)
      .filter(Boolean)
      .map((t) => ({ title: t.trackName, artist: t.artistName, album: t.albumName || '' }));
    if (items.length) lists.push({ name: pl.name || 'Spotify playlist', source: 'Spotify', items });
  }
  if (Array.isArray(data.tracks) && data.tracks.length) {
    lists.push({
      name: 'Liked Songs',
      source: 'Spotify',
      items: data.tracks.map((t) => ({ title: t.track, artist: t.artist, album: t.album || '' })),
    });
  }
  if (!lists.length) throw new Error(`No playlists found in "${fileName}".`);
  return lists;
}

/* Apple Music: File > Library > Export Playlist (Unicode Text) */
function fromAppleTxt(text, name) {
  const rows = text.split(/\r\n|\r|\n/).filter(Boolean).map((r) => r.split('\t'));
  const head = rows.shift();
  const col = (label) => head.indexOf(label);
  const [ti, ar, al] = [col('Name'), col('Artist'), col('Album')];
  const tt = head.findIndex((h) => /^(Total Time|Time|Dauer|Zeit)$/.test(h));
  return {
    name,
    source: 'Apple Music',
    items: rows.map((r) => ({
      title: r[ti], artist: r[ar] || '', album: r[al] || '',
      seconds: tt >= 0 ? parseTime(r[tt]) : undefined,
    })).filter((x) => x.title),
  };
}

function parseTime(v) {
  if (!v) return undefined;
  if (v.includes(':')) return v.split(':').reduce((s, n) => s * 60 + Number(n), 0);
  return Number(v);
}

/* Apple Music: File > Library > Export Library (XML plist with every playlist) */
function fromAppleXml(text) {
  const doc = new DOMParser().parseFromString(text, 'application/xml');
  const root = doc.querySelector('plist > dict');
  if (!root) throw new Error('This XML is not an Apple Music library export.');
  const top = plistDict(root);
  const tracks = {};
  for (const [id, t] of Object.entries(top.Tracks || {})) {
    tracks[id] = { title: t.Name, artist: t.Artist || '', album: t.Album || '', seconds: t['Total Time'] ? t['Total Time'] / 1000 : undefined };
  }
  const skip = (p) => p.Master || p['Distinguished Kind'] || p.Folder;
  return (top.Playlists || [])
    .filter((p) => !skip(p) && Array.isArray(p['Playlist Items']))
    .map((p) => ({
      name: p.Name,
      source: 'Apple Music',
      items: p['Playlist Items'].map((i) => tracks[i['Track ID']]).filter(Boolean),
    }))
    .filter((p) => p.items.length);
}

function plistValue(el) {
  switch (el.tagName) {
    case 'dict': return plistDict(el);
    case 'array': return [...el.children].map(plistValue);
    case 'integer': case 'real': return Number(el.textContent);
    case 'true': return true;
    case 'false': return false;
    default: return el.textContent;
  }
}

function plistDict(el) {
  const out = {};
  const kids = [...el.children];
  for (let i = 0; i < kids.length; i += 2) out[kids[i].textContent] = plistValue(kids[i + 1]);
  return out;
}

/* ------------------------------------------------------------- matching */

/* The version a title names: "Limousine (Slowed)" and "Limousine (Sped Up)" are
   other recordings than "Limousine", so matching keeps these words apart
   (a remaster or a feature credit is still the same song). */
const VERSION = /\b(slowed|reverb|sped\s*up|speed\s*up|nightcore|daycore|remix|remake|reimagined|rework(?:ed)?|redux|reprise|karaoke|mashup|instrumental|acapella|a\s*cappella|live|acoustic|extended|radio\s*edit|edit|vip|flip|bootleg|cover|demo|8d|bass\s*boost(?:ed)?|ultra|super|hyper|mega)\b/gi;
export function versionOf(title = '') {
  const parts = [...String(title).matchAll(/[([]([^)\]]*)[)\]]/g)].map((m) => m[1]).concat(String(title).split(/\s[-\u2013]\s/).slice(1));
  const found = new Set();
  for (const p of parts) for (const m of p.toLowerCase().matchAll(VERSION)) found.add(m[1].replace(/\s+/g, ' ').replace('speed up', 'sped up').replace('a cappella', 'acapella').replace(/bass boost(ed)?/, 'bass boost').replace('reworked', 'rework'));
  return [...found].sort().join(' ');
}

export function normalize(s = '') {
  return s
    .normalize('NFKD').replace(/[̀-ͯ]/g, '')
    .toLowerCase()
    .replace(/\s[-\u2013]\s.*(remaster|version|edit|mix|live|mono|stereo).*$/i, '')
    .replace(/[([][^)\]]*[)\]]/g, ' ')
    .replace(/\b(feat|ft|featuring)\.?\s.*$/, '')
    .replace(/&/g, ' and ')
    .replace(/[^a-z0-9]+/g, ' ')
    .trim();
}

export const firstArtist = (a = '') => normalize(a.split(/,|;|&| x | and | feat/i)[0]);

export function matchKey(title, artist) {
  return `${firstArtist(artist)}|${normalize(title)}|${versionOf(title)}`;
}

/** Finds the library track for a playlist item, or null. */
export function findMatch(item, index) {
  return index.byKey.get(matchKey(item.title, item.artist))
    ?? (index.byTitle.get(`${normalize(item.title)}|${versionOf(item.title)}`) || []).find((t) => !t.artist)
    ?? null;
}

export function buildIndex(tracks) {
  const byKey = new Map();
  const byTitle = new Map();
  for (const t of tracks) {
    byKey.set(matchKey(t.title, t.artist), t);
    const k = `${normalize(t.title)}|${versionOf(t.title)}`;
    byTitle.set(k, [...(byTitle.get(k) || []), t]);
  }
  return { byKey, byTitle };
}
