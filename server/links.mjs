// Reads a public Spotify or Apple Music link (playlist, album or one song)
// without any login. Only names, lengths, albums, ISRCs and covers: no audio.
// Saving the songs is up to a music source plugin (sources.mjs).
//
// Spotify: the public embed page (open.spotify.com/embed/<kind>/<id>) carries
// the name, the cover, the first 100 songs and an anonymous token. With that
// token Spotify's own web query (pathfinder, fetchPlaylist) pages through the
// whole playlist with albums. If that query ever stops working, the embed's
// first 100 songs are still read and the job says the list was cut short.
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
  const raw = String(text || '').trim();
  let u;
  try { u = new URL(/^https?:\/\//i.test(raw) ? raw : `https://${raw}`); } catch { return null; }
  const host = u.hostname.replace(/^www\./, '');
  const parts = u.pathname.split('/').filter(Boolean).map((p) => decodeURIComponent(p));
  if (host === 'open.spotify.com' || host === 'play.spotify.com') {
    const at = parts.findIndex((p) => ['playlist', 'album', 'track'].includes(p));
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

/**
 * Everything a link holds: { source, kind, id, name, cover, items, total, partial }.
 * items: [{ title, artist, album, seconds, isrc?, ref }]; ref is the song's id at the source.
 */
export async function readLink(text) {
  const link = parseLink(text);
  if (!link) throw new Error('This is not a Spotify or Apple Music link.');
  const got = link.source === 'Spotify' ? await readSpotify(link) : await readApple(link);
  const items = got.items.filter((x) => x.title).map((x) => ({ ...x, title: nfc(x.title), artist: nfc(x.artist), album: nfc(x.album) }));
  if (!items.length) throw new Error('This link has no songs that can be read.');
  return { ...link, ...got, name: nfc(got.name), items };
}

/* ---------------------------------------------------------------- Spotify */

async function readSpotify(link) {
  const html = await get(`https://open.spotify.com/embed/${link.kind === 'song' ? 'track' : link.kind}/${link.id}`);
  const m = /<script id="__NEXT_DATA__" type="application\/json">([\s\S]*?)<\/script>/.exec(html);
  if (!m) throw new Error('Spotify did not show this link. Is it public?');
  const state = JSON.parse(m[1])?.props?.pageProps?.state;
  const e = state?.data?.entity;
  if (!e) throw new Error('Spotify did not show this link. Is it public?');
  const token = state.settings?.session?.accessToken;
  const big = (list) => [...(list || [])].sort((a, b) => (b.width || b.maxWidth || 0) - (a.width || a.maxWidth || 0))[0]?.url || null;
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
