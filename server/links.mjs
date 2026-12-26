// Reads a public Spotify or Apple Music link (playlist, album or one song)
// without any login. Only names, lengths, albums, ISRCs and covers: no audio.
// Saving the songs is up to a music source plugin (sources.mjs).
//
// Spotify: the public embed page (open.spotify.com/embed/<kind>/<id>) carries
// the name, the cover, the first 100 songs and an anonymous token. With that
// token Spotify's own web query (pathfinder, fetchPlaylist) pages through the
// whole playlist with albums. If that query ever stops working, the embed's
// first 100 songs are still read and the job says the list was cut short.
// A profile link (open.spotify.com/user/<id>) lists the playlists that person
// shows on it, and many song links at once (Liked songs, selected and copied
// in Spotify on a computer) are read one by one with their ISRCs.
//
// Apple Music: the page (music.apple.com/<country>/<kind>/...) carries the
// whole track list in its JSON (serialized-server-data); Apple's catalog API
// (amp-api, with the token the page's own script uses) adds albums and ISRCs
// and pages through lists of any length. Either one alone is enough.

const UA = 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Safari/537.36';
const FETCH_PLAYLIST = '19ff1327c29e99c208c86d7a9d8f1929cfdf3d3202a0ff4253c821f1901aa94d';

async function get(url, { json = false, headers = {}, timeout = 20000 } = {}) {
  const r = await fetch(url, { headers: { 'user-agent': UA, 'accept-language': 'en', ...headers }, signal: AbortSignal.timeout(timeout) });
  if (!r.ok) throw Object.assign(new Error(`${new URL(url).host} said ${r.status}`), { status: r.status });
  return json ? r.json() : r.text();
}
const nfc = (s) => String(s ?? '').normalize('NFC').trim();
const idOf = (uri) => String(uri || '').split(':').pop();

/** What a link points at: { source, kind, id, country }, or null. */
export function parseLink(text) {
  const uri = /^spotify:(track|album|playlist|user):([^\s:]+)$/.exec(String(text || '').trim());
  const raw = uri ? `https://open.spotify.com/${uri[1]}/${uri[2]}` : String(text || '').trim();
  let u;
  try { u = new URL(/^https?:\/\//i.test(raw) ? raw : `https://${raw}`); } catch { return null; }
  const host = u.hostname.replace(/^www\./, '');
  const parts = u.pathname.split('/').filter(Boolean).map((p) => decodeURIComponent(p));
  if (host === 'open.spotify.com' || host === 'play.spotify.com') {
    const at = parts.findIndex((p) => ['playlist', 'album', 'track'].includes(p));
    const user = parts.indexOf('user');
    if (at < 0 && user >= 0 && parts[user + 1]) return { source: 'Spotify', kind: 'profile', id: parts[user + 1], url: `https://open.spotify.com/user/${encodeURIComponent(parts[user + 1])}` };
    if (at < 0 || !/^[A-Za-z0-9]{10,40}$/.test(parts[at + 1] || '')) return null;
    return { source: 'Spotify', kind: parts[at] === 'track' ? 'song' : parts[at], id: parts[at + 1], url: `https://open.spotify.com/${parts[at]}/${parts[at + 1]}` };
  }
  if (host === 'music.apple.com' || host === 'itunes.apple.com' || host === 'geo.music.apple.com') {
    const country = /^[a-z]{2}$/i.test(parts[0] || '') ? parts[0].toLowerCase() : 'us';
    const at = parts.findIndex((p) => ['playlist', 'album', 'song'].includes(p));
    if (at < 0) return null;
    const id = parts.at(-1);
    const song = u.searchParams.get('i');
    if (parts[at] === 'album' && /^\d+$/.test(song || '')) return { source: 'Apple Music', kind: 'song', id: song, album: id, country, url: u.href };
    if (parts[at] === 'playlist' && !/^pl\.[\w-]+$/.test(id)) return null;
    if (parts[at] !== 'playlist' && !/^\d+$/.test(id)) return null;
    return { source: 'Apple Music', kind: parts[at], id, country, url: u.href };
  }
  return null;
}

/** Every link in a pasted text, in its order, each once. */
export function parseLinks(text) {
  const seen = new Map();
  for (const word of String(text || '').split(/[\s<>"]+/)) {
    const l = word && parseLink(word);
    if (l && !seen.has(`${l.source}:${l.kind}:${l.id}`)) seen.set(`${l.source}:${l.kind}:${l.id}`, l);
  }
  return [...seen.values()];
}

const MOST_SONGS = 20000, MOST_LISTS = 1000;

/**
 * What a pasted text offers to bring over: { name, lists, songs }.
 * lists: [{ ref, url, kind, source, name, cover, total, by }] (`by`: whose it is, when it is not the profile's own),
 * songs: the ids of pasted songs. A profile gives the playlists it shows; links give what they name.
 */
export async function lookAt(text) {
  const links = parseLinks(text);
  if (!links.length) throw Object.assign(new Error('This is not a Spotify or Apple Music link.'), { code: 'no-link' });
  const songs = links.filter((l) => l.source === 'Spotify' && l.kind === 'song').map((l) => l.id).slice(0, MOST_SONGS);
  const lists = new Map();
  let name = '', profile = false;
  for (const l of links.filter((x) => x.kind === 'profile')) {
    const p = await readProfile(l.id);
    profile = true;
    name ||= p.name;
    for (const x of p.lists) lists.set(x.ref, x);
  }
  const rest = links.filter((l) => l.kind === 'playlist' || l.kind === 'album' || (l.kind === 'song' && l.source !== 'Spotify')).slice(0, MOST_LISTS);
  const read = await inTurn(rest, 4, (l) => readLink(l.url).catch(() => null));
  rest.forEach((l, i) => { const g = read[i]; if (g) lists.set(`${l.source}:${l.id}`, { ref: `${l.source}:${l.id}`, url: l.url, kind: l.kind, source: l.source, name: g.name, cover: g.cover, total: g.items.length }); });
  if (!profile && !lists.size && !songs.length) throw Object.assign(new Error('This link could not be read. Is it public?'), { code: 'not-public' });
  return { profile, name, lists: [...lists.values()], songs };
}

/** `job` for each of `list`, `n` at a time, answers in the list's order. */
async function inTurn(list, n, job) {
  const out = new Array(list.length);
  let at = 0;
  await Promise.all(Array.from({ length: Math.min(n, list.length) }, async () => { while (at < list.length) { const i = at++; out[i] = await job(list[i]); } }));
  return out;
}

/**
 * Everything a link holds: { source, kind, id, name, cover, items, total, partial }.
 * items: [{ title, artist, album, seconds, isrc?, ref }]; ref is the song's id at the source.
 */
export async function readLink(text) {
  const link = parseLink(text);
  if (!link || link.kind === 'profile') throw new Error('This is not a link to a playlist, album or song.');
  const got = link.source === 'Spotify' ? await readSpotify(link) : await readApple(link);
  const items = got.items.filter((x) => x.title).map((x) => ({ ...x, title: nfc(x.title), artist: nfc(x.artist), album: nfc(x.album) }));
  if (!items.length) throw new Error('This link has no songs that can be read.');
  return { ...link, ...got, name: nfc(got.name), items };
}

/* ---------------------------------------------------------------- Spotify */

const big = (list) => [...(list || [])].sort((a, b) => (b.width || b.maxWidth || 0) - (a.width || a.maxWidth || 0))[0]?.url || null;
/** The embed page's state: what it shows and the anonymous session every reader of it gets. */
async function embed(kind, id) {
  const html = await get(`https://open.spotify.com/embed/${kind}/${id}`);
  const m = /<script id="__NEXT_DATA__" type="application\/json">([\s\S]*?)<\/script>/.exec(html);
  const state = m && JSON.parse(m[1])?.props?.pageProps?.state;
  const s = state?.settings?.session;
  if (s?.accessToken) spotifyToken = { token: s.accessToken, until: (s.accessTokenExpirationTimestampMs || Date.now() + 30 * 60e3) - 60e3 };
  return state;
}
let spotifyToken = null; // { token, until }
/** Spotify's own answers, asked as a visitor who is not signed in. */
async function spotifyApi(url) {
  for (let tries = 0; ; tries++) {
    // Any public playlist's embed carries a visitor's token: Spotify's own Today's Top Hits.
    if (!spotifyToken || Date.now() > spotifyToken.until) await embed('playlist', '37i9dQZF1DXcBWIGoYBM5M');
    if (!spotifyToken) throw new Error('Spotify did not answer.');
    try {
      return await get(url, { json: true, headers: { authorization: `Bearer ${spotifyToken.token}`, 'app-platform': 'WebPlayer', accept: 'application/json' } });
    } catch (err) {
      if (err.status === 401) spotifyToken = null;
      if (tries >= 3 || (err.status && err.status !== 401 && err.status !== 429 && err.status < 500)) throw err;
      await new Promise((r) => setTimeout(r, 400 * 3 ** tries));
    }
  }
}

/** The playlists a profile shows to everyone, the person's own first: { name, lists }. */
export async function readProfile(id) {
  const lists = [];
  let name = '';
  const page = 50;
  for (let offset = 0; offset < MOST_LISTS; offset += page) {
    let j;
    try { j = await spotifyApi(`https://api.spotify.com/v1/users/${encodeURIComponent(id)}/playlists?limit=${page}&offset=${offset}`); }
    catch (err) {
      if (err.status === 404) throw Object.assign(new Error('Spotify does not know this profile.'), { code: 'no-profile' });
      if (!offset) throw err;
      break; // the first pages are still worth having
    }
    for (const p of j.items || []) {
      if (!p?.id) continue;
      const own = p.owner?.id === id;
      if (own) name ||= p.owner.display_name || '';
      lists.push({ ref: `Spotify:${p.id}`, url: `https://open.spotify.com/playlist/${p.id}`, kind: 'playlist', source: 'Spotify', name: nfc(p.name) || 'Playlist', cover: big(p.images), total: (p.items || p.tracks)?.total ?? null, ...(own ? {} : { by: p.owner?.display_name || '' }) });
    }
    if (!j.next || !j.items?.length) break;
  }
  return { name: nfc(name), lists: [...lists.filter((l) => l.by == null), ...lists.filter((l) => l.by != null)] };
}

const B62 = '0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ';
const toGid = (id) => { let n = 0n; for (const c of id) n = n * 62n + BigInt(B62.indexOf(c)); return n.toString(16).padStart(32, '0'); };
const fromGid = (gid) => { let n = BigInt(`0x${gid}`), s = ''; while (n) { s = B62[Number(n % 62n)] + s; n /= 62n; } return s.padStart(22, '0'); };

/** Songs by their Spotify ids, in that order; ones Spotify no longer knows are left out. */
export async function readSongs(ids) {
  const good = ids.filter((id) => /^[A-Za-z0-9]{22}$/.test(id)).slice(0, MOST_SONGS);
  let lost = 0;
  const got = await inTurn(good, 8, async (id) => {
    try {
      const t = await spotifyApi(`https://spclient.wg.spotify.com/metadata/4/track/${toGid(id)}?market=from_token`);
      if (!t?.name) return null;
      const artists = t.artist || [];
      const isrc = (t.external_id || []).find((x) => x.type === 'isrc')?.id;
      return {
        title: nfc(t.name), artist: nfc(artists.map((a) => a.name).join(', ')), album: nfc(t.album?.name), seconds: t.duration ? t.duration / 1000 : undefined, isrc, ref: `spotify:track:${id}`,
        more: { isrc: isrc || '', ids: { SPOTIFY_TRACK_ID: id, SPOTIFY_ALBUM_ID: t.album?.gid ? fromGid(t.album.gid) : '', SPOTIFY_ARTIST_ID: artists.map((a) => a.gid && fromGid(a.gid)).filter(Boolean).join(', ') } },
      };
    } catch (err) { if (err.status !== 404) lost++; return null; }
  });
  const items = got.filter(Boolean);
  if (!items.length && good.length) throw new Error('Spotify did not answer.');
  return { items, partial: lost > 0 };
}

async function readSpotify(link) {
  const state = await embed(link.kind === 'song' ? 'track' : link.kind, link.id);
  const e = state?.data?.entity;
  if (!e) throw new Error('Spotify did not show this link. Is it public?');
  const token = state.settings?.session?.accessToken;
  const cover = big(e.coverArt?.sources) || big(e.visualIdentity?.image);
  const fromEmbed = (e.trackList || []).map((t) => ({
    title: t.title, artist: (t.subtitle || '').replace(/\u00a0/g, ' '), album: link.kind === 'album' ? e.name : '',
    seconds: t.duration ? t.duration / 1000 : undefined, ref: t.uri,
    more: { ids: { SPOTIFY_TRACK_ID: idOf(t.uri), ...(link.kind === 'album' ? { SPOTIFY_ALBUM_ID: link.id } : {}) } },
  }));
  if (link.kind === 'song') {
    return {
      name: e.name, cover,
      items: [{
        title: e.name, artist: (e.artists || []).map((a) => a.name).join(', ') || e.subtitle || '', album: '', seconds: e.duration ? e.duration / 1000 : undefined, ref: e.uri,
        more: { ids: { SPOTIFY_TRACK_ID: link.id, SPOTIFY_ARTIST_ID: (e.artists || []).map((a) => idOf(a.uri)).filter(Boolean).join(', ') } },
      }],
      total: 1,
    };
  }
  if (link.kind === 'album' || !token) return { name: e.name, cover, items: fromEmbed, total: fromEmbed.length };
  // The whole playlist, a page at a time.
  try {
    const items = [];
    let total = Infinity, name = e.name, art = cover;
    for (let offset = 0; offset < total && offset < 20000; offset += 100) {
      const q = new URLSearchParams({
        operationName: 'fetchPlaylist',
        variables: JSON.stringify({ uri: `spotify:playlist:${link.id}`, offset, limit: 100 }),
        extensions: JSON.stringify({ persistedQuery: { version: 1, sha256Hash: FETCH_PLAYLIST } }),
      });
      const j = await get(`https://api-partner.spotify.com/pathfinder/v1/query?${q}`, { json: true, headers: { authorization: `Bearer ${token}`, 'app-platform': 'WebPlayer' } });
      const pl = j?.data?.playlistV2;
      if (!pl?.content) throw new Error(j?.errors?.[0]?.message || 'no playlist');
      total = pl.content.totalCount ?? 0;
      name = pl.name || name;
      art = big(pl.images?.items?.[0]?.sources) || art;
      const page = pl.content.items || [];
      for (const it of page) {
        const t = it.itemV2?.data;
        if (!t || t.__typename !== 'Track') continue; // podcasts and local files have no match anywhere
        items.push({
          title: t.name,
          artist: (t.artists?.items || []).map((a) => a.profile?.name).filter(Boolean).join(', '),
          album: t.albumOfTrack?.name || '',
          seconds: t.trackDuration?.totalMilliseconds ? t.trackDuration.totalMilliseconds / 1000 : undefined,
          ref: t.uri,
          // Spotify's covers stop at 640 px; a source's bigger one wins.
          more: {
            ids: {
              SPOTIFY_TRACK_ID: idOf(t.uri), SPOTIFY_ALBUM_ID: idOf(t.albumOfTrack?.uri),
              SPOTIFY_ARTIST_ID: (t.artists?.items || []).map((a) => idOf(a.uri)).filter(Boolean).join(', '),
            },
          },
        });
      }
      if (!page.length) break;
    }
    if (items.length >= fromEmbed.length) return { name, cover: art, items, total: items.length };
  } catch (err) {
    console.warn('spotify: full list not readable, using the first songs only:', err.message);
  }
  return { name: e.name, cover, items: fromEmbed, total: fromEmbed.length, partial: fromEmbed.length >= 100 };
}

/* ------------------------------------------------------------ Apple Music */

let appleToken = null; // { token, at }
async function appleApi(path, link) {
  if (!appleToken || Date.now() - appleToken.at > 6 * 3600e3) {
    const page = await get(`https://music.apple.com/${link.country}/browse`);
    const js = /\/assets\/index[^"']*\.js/.exec(page)?.[0];
    if (!js) throw new Error('no Apple script');
    const token = /eyJ[\w-]{20,}\.[\w-]+\.[\w-]+/.exec(await get(`https://music.apple.com${js}`))?.[0];
    if (!token) throw new Error('no Apple token');
    appleToken = { token, at: Date.now() };
  }
  return get(`https://amp-api.music.apple.com${path}`, { json: true, headers: { authorization: `Bearer ${appleToken.token}`, origin: 'https://music.apple.com' } });
}
/** Apple's artwork at 1500 px (it has up to 3000; 1500 is sharp everywhere and a quarter of the bytes). */
const appleArt = (a, px = 1500) => {
  if (!a?.url) return null;
  const n = Math.min(px, a.width || px, a.height || px);
  return a.url.replace('{w}x{h}', `${n}x${n}`).replace('{f}', 'jpg').replace('{c}', 'bb');
};
function fromAmp(d) {
  const a = d.attributes || {};
  const album = d.relationships?.albums?.data?.[0];
  const artists = d.relationships?.artists?.data || [];
  return {
    title: a.name, artist: a.artistName || '', album: a.albumName || '',
    seconds: a.durationInMillis ? a.durationInMillis / 1000 : undefined, isrc: a.isrc, ref: d.id,
    more: {
      isrc: a.isrc || '', composer: a.composerName || '', date: a.releaseDate || '',
      label: album?.attributes?.recordLabel || '', copyright: album?.attributes?.copyright || '',
      cover: appleArt(a.artwork),
      ids: {
        APPLE_MUSIC_TRACK_ID: d.id, APPLE_MUSIC_ALBUM_ID: album?.id || '',
        APPLE_MUSIC_ARTIST_ID: artists.map((x) => x.id).join(', '),
      },
    },
  };
}

async function readApple(link) {
  const sf = link.country;
  try {
    if (link.kind === 'song') {
      const d = (await appleApi(`/v1/catalog/${sf}/songs/${link.id}?include=artists,albums`, link)).data?.[0];
      if (!d) throw new Error('no song');
      return { name: d.attributes.name, cover: appleArt(d.attributes.artwork), items: [fromAmp(d)], total: 1 };
    }
    const type = link.kind === 'album' ? 'albums' : 'playlists';
    const head = (await appleApi(`/v1/catalog/${sf}/${type}/${link.id}`, link)).data?.[0];
    if (!head) throw new Error('nothing there');
    const items = [];
    const extra = `limit=100&include%5Bsongs%5D=artists,albums`;
    let next = `/v1/catalog/${sf}/${type}/${link.id}/tracks?${extra}`;
    for (let n = 0; next && n < 200; n++) {
      const page = await appleApi(next, link);
      for (const d of page.data || []) if (d.type === 'songs' || d.type === 'library-songs') items.push(fromAmp(d));
      next = page.next ? `${page.next}${page.next.includes('?') ? '&' : '?'}${extra}` : null;
    }
    if (items.length) return { name: head.attributes?.name, cover: appleArt(head.attributes?.artwork), items, total: items.length };
  } catch (err) {
    console.warn('apple: catalog not readable, reading the page:', err.message);
  }
  return readApplePage(link);
}

/** The track list as the page itself carries it. */
async function readApplePage(link) {
  const html = await get(link.url);
  const m = /<script type="application\/json" id="serialized-server-data">([\s\S]*?)<\/script>/.exec(html);
  if (!m) throw new Error('Apple Music did not show this link. Is it shared publicly?');
  const sections = JSON.parse(m[1])?.data?.[0]?.data?.sections || [];
  const head = sections.find((s) => s.itemKind === 'containerDetailHeaderLockup')?.items?.[0] || {};
  const art = (x) => appleArt(x?.artwork?.dictionary);
  let items = sections.filter((s) => s.itemKind === 'trackLockup').flatMap((s) => s.items || []).map((t) => ({
    title: t.title,
    artist: (t.subtitleLinks || []).map((l) => l.title).join(', ') || t.artistName || '',
    album: t.tertiaryLinks?.[0]?.title || (link.kind === 'album' ? head.title : '') || '',
    seconds: t.duration ? t.duration / 1000 : undefined,
    ref: t.contentDescriptor?.identifiers?.storeAdamID,
  }));
  if (link.kind === 'song') items = items.filter((t) => t.ref === link.id).slice(0, 1);
  const footer = sections.find((s) => s.itemKind === 'containerDetailTracklistFooterLockup')?.items?.[0]?.description || '';
  const said = +(/^\d[\d.,]*/.exec(footer.replace(/\u00a0/g, ' '))?.[0] || '0').replace(/[.,]/g, '');
  return { name: link.kind === 'song' ? items[0]?.title : head.title, cover: art(head), items, total: items.length, partial: said > items.length };
}

/* --------------------------------------------------------------- matching
   Matching lives in app/match.js, shared with the app, so a link import and a
   wanted song fetched from the app decide alike. */
export { songKey, fit, matchSong } from '../app/match.js';
