// Reads title, artist, album, explicit advisory, cover and quality straight from the file bytes.
// MP3 (ID3v2.3/2.4), FLAC (STREAMINFO, Vorbis comments, PICTURE), Ogg Opus and
// Vorbis (comments, METADATA_BLOCK_PICTURE) MP4 (its iTunes list) and WAV (fmt).
// Anything else falls back to "Artist - Title" from the file name.

export async function readTags(file) {
  const ext = (file.name.split('.').pop() || '').toLowerCase();
  const head = new Uint8Array(await file.slice(0, 4).arrayBuffer());
  const magic = String.fromCharCode(...head);
  let tags = {};
  try {
    if (magic === 'fLaC') tags = await readFlac(file);
    else if (magic.startsWith('ID3')) tags = await readId3(file);
    else if (magic === 'RIFF') tags = await readWav(file);
    else if (magic === 'OggS') tags = await readOgg(file);
    else if (['m4a','mp4','alac','m4b','aac'].includes(ext)) tags = { ...await readMp4(file), explicit: await mp4Advisory(file) };
  } catch (err) {
    console.warn('Tags unreadable in', file.name, err);
  }
  const fromName = parseFileName(file.name);
  return {
    title: tags.title || fromName.title,
    artist: tags.artist || fromName.artist || '',
    album: tags.album || '',
    explicit: tags.explicit === true,
    cover: tags.cover || null,
    format: tags.format || ext.toUpperCase(),
    quality: tags.quality || '',
  };
}

function parseFileName(name) {
  const base = name.replace(/\.[^.]+$/, '').replace(/_/g, ' ').trim();
  const parts = base.split(/\s+-\s+/);
  if (parts.length >= 2) return { artist: parts[0], title: parts.slice(1).join(' - ') };
  return { title: base, artist: '' };
}

// 1 is explicit, 4 is used by older encoders. 2 means clean.
function advisory(value) {
  return /^(1|4|explicit)$/i.test(String(value ?? '').trim());
}

/** Title, artist, album and cover from the iTunes list (moov, udta, meta, ilst): each value sits in a data atom. */
async function readMp4(file) {
  let budget = 4096;
  /** The atoms between two places: [name, where its body starts, where it ends]. */
  async function* atoms(start, end) {
    for (let p = start; p + 8 <= end && budget-- > 0;) {
      const h = new Uint8Array(await file.slice(p, p + 16).arrayBuffer());
      let size = u32(h, 0), body = p + 8;
      if (size === 1) {
        if (h.length < 16) return;
        size = u32(h, 8) * 2 ** 32 + u32(h, 12);
        body += 8;
      } else if (size === 0) size = end - p;
      const next = p + size;
      if (next < body || next > end) return;
      yield [latin1(h.subarray(4, 8)), body, next];
      p = next;
    }
  }
  let at = [0, file.size];
  for (const name of ['moov', 'udta', 'meta', 'ilst']) {
    let found = null;
    for await (const [type, body, next] of atoms(...at)) if (type === name) { found = [body + (name === 'meta' ? 4 : 0), next]; break; }
    if (!found) return {};
    at = found;
  }
  const TEXT = { '©nam': 'title', '©ART': 'artist', aART: 'band', '©alb': 'album' };
  const got = {};
  for await (const [type, body, next] of atoms(...at)) {
    if (!TEXT[type] && type !== 'covr') continue;
    for await (const [inner, start, end] of atoms(body, next)) {
      // Four bytes of type and four of locale come before the value.
      if (inner !== 'data' || end - start <= 8 || end - start > 24 * 2 ** 20) continue;
      const bytes = new Uint8Array(await file.slice(start + 8, end).arrayBuffer());
      if (TEXT[type]) got[TEXT[type]] = new TextDecoder().decode(bytes).trim();
      else got.cover = new Blob([bytes], { type: bytes[0] === 0x89 ? 'image/png' : 'image/jpeg' });
      break;
    }
  }
  return { title: got.title, artist: got.artist || got.band, album: got.album, cover: got.cover };
}

// Walk only the iTunes metadata path, skipping the media and artwork by size.
// A data atom has four bytes each of type and locale before its value.
async function mp4Advisory(file) {
  const path = ['moov', 'udta', 'meta', 'ilst', 'rtng', 'data'];
  let budget = 2048;
  async function find(start, end, depth) {
    for (let p = start; p + 8 <= end && budget-- > 0;) {
      const header = new Uint8Array(await file.slice(p, p + 16).arrayBuffer());
      let size = u32(header, 0), body = p + 8;
      if (size === 1) {
        if (p + 16 > end) break;
        size = u32(header, 8) * 2 ** 32 + u32(header, 12);
        body += 8;
      } else if (size === 0) size = end - p;
      const next = p + size;
      if (next < body || next > end) break;
      const type = latin1(header.subarray(4, 8));
      if (type === path[depth]) {
        if (type === 'data') {
          if (next <= body + 8 || next > body + 12) return false;
          const bytes = new Uint8Array(await file.slice(body + 8, next).arrayBuffer());
          return advisory(bytes.reduce((n, b) => n * 256 + b, 0));
        }
        if (await find(body + (type === 'meta' ? 4 : 0), next, depth + 1)) return true;
      }
      p = next;
    }
    return false;
  }
  return find(0, file.size, 0);
}

/* ---------------------------------------------------------------- ID3v2 */

async function readId3(file) {
  const header = new Uint8Array(await file.slice(0, 10).arrayBuffer());
  const version = header[3];
  const size = syncsafe(header, 6);
  const bytes = new Uint8Array(await file.slice(10, 10 + size).arrayBuffer());
  const out = { format: 'MP3' };
  let p = 0;
  if (header[5] & 0x40) p += version === 4 ? syncsafe(bytes, 0) : u32(bytes, 0) + 4; // extended header
  while (p + 10 <= bytes.length) {
    const id = String.fromCharCode(...bytes.subarray(p, p + 4));
    if (!/^[A-Z0-9]{4}$/.test(id)) break;
    const len = version === 4 ? syncsafe(bytes, p + 4) : u32(bytes, p + 4);
    const body = bytes.subarray(p + 10, p + 10 + len);
    if (id === 'TIT2') out.title = id3Text(body);
    else if (id === 'TPE1') out.artist = id3Text(body);
    else if (id === 'TALB') out.album = id3Text(body);
    else if (id === 'TXXX') {
      const [key, value] = decode(body.subarray(1), body[0]).split('\0');
      if (key.trim().toUpperCase() === 'ITUNESADVISORY') out.explicit = advisory(value);
    }
    else if (id === 'APIC' && !out.cover) out.cover = id3Picture(body);
    p += 10 + len;
  }
  return out;
}

function id3Text(b) {
  const enc = b[0];
  return decode(b.subarray(1), enc).replace(/\0+$/, '').split('\0')[0].trim();
}

function id3Picture(b) {
  const enc = b[0];
  let p = 1;
  const mimeEnd = b.indexOf(0, p);
  const mime = latin1(b.subarray(p, mimeEnd)) || 'image/jpeg';
  p = mimeEnd + 2; // terminator, picture type
  if (enc === 1 || enc === 2) {
    while (p + 1 < b.length && !(b[p] === 0 && b[p + 1] === 0)) p += 2;
    p += 2;
  } else {
    while (p < b.length && b[p] !== 0) p++;
    p += 1;
  }
  return new Blob([b.slice(p)], { type: mime.includes('/') ? mime : 'image/' + mime.toLowerCase() });
}

function decode(b, enc) {
  if (enc === 0) return latin1(b);
  if (enc === 3) return new TextDecoder('utf-8').decode(b);
  if (enc === 2) return new TextDecoder('utf-16be').decode(b);
  if (b[0] === 0xfe && b[1] === 0xff) return new TextDecoder('utf-16be').decode(b.subarray(2));
  return new TextDecoder('utf-16le').decode(b[0] === 0xff ? b.subarray(2) : b);
}

/* ----------------------------------------------------------------- FLAC */

async function readFlac(file) {
  const out = { format: 'FLAC' };
  let pos = 4;
  for (let guard = 0; guard < 64; guard++) {
    const h = new Uint8Array(await file.slice(pos, pos + 4).arrayBuffer());
    if (h.length < 4) break;
    const last = h[0] & 0x80;
    const type = h[0] & 0x7f;
    const len = (h[1] << 16) | (h[2] << 8) | h[3];
    if (type === 0 || type === 4 || (type === 6 && !out.cover)) {
      const b = new Uint8Array(await file.slice(pos + 4, pos + 4 + len).arrayBuffer());
      if (type === 0) {
        const rate = (b[10] << 12) | (b[11] << 4) | (b[12] >> 4);
        const bits = (((b[12] & 1) << 4) | (b[13] >> 4)) + 1;
        out.quality = `${bits}/${trimRate(rate)}`;
      } else if (type === 4) {
        const c = vorbis(b);
        out.title = c.TITLE; out.artist = c.ARTIST; out.album = c.ALBUM; out.explicit = advisory(c.ITUNESADVISORY);
      } else {
        out.cover = flacPicture(b);
      }
    }
    pos += 4 + len;
    if (last) break;
  }
  return out;
}

function vorbis(b) {
  const le = (o) => b[o] | (b[o + 1] << 8) | (b[o + 2] << 16) | (b[o + 3] << 24);
  let p = 4 + le(0);
  const n = le(p); p += 4;
  const out = {};
  const utf8 = new TextDecoder('utf-8');
  for (let i = 0; i < n && p < b.length; i++) {
    const len = le(p); p += 4;
    const s = utf8.decode(b.subarray(p, p + len)); p += len;
    const eq = s.indexOf('=');
    const key = s.slice(0, eq).toUpperCase();
    if (!(key in out)) out[key] = s.slice(eq + 1);
  }
  return out;
}

function flacPicture(b) {
  let p = 4;
  const mimeLen = u32(b, p); p += 4;
  const mime = latin1(b.subarray(p, p + mimeLen)); p += mimeLen;
  p += 4 + u32(b, p); // description
  p += 16;            // width, height, depth, colours
  const len = u32(b, p); p += 4;
  return new Blob([b.slice(p, p + len)], { type: mime || 'image/jpeg' });
}

/* ------------------------------------------------------------------ Ogg */

// The comment packet is the second packet of the stream and may span many
// pages when it carries a cover, so pages are read until it is complete.
async function readOgg(file) {
  const packets = [];
  let part = [], pos = 0;
  for (let guard = 0; guard < 4096 && packets.length < 2; guard++) {
    const h = new Uint8Array(await file.slice(pos, pos + 282).arrayBuffer());
    if (h.length < 27 || latin1(h.subarray(0, 4)) !== 'OggS') break;
    const segs = h.subarray(27, 27 + h[26]);
    const size = segs.reduce((a, x) => a + x, 0);
    const body = new Uint8Array(await file.slice(pos + 27 + h[26], pos + 27 + h[26] + size).arrayBuffer());
    let p = 0, from = 0;
    for (const lace of segs) {
      p += lace;
      if (lace < 255) { part.push(body.subarray(from, p)); packets.push(join(part)); part = []; from = p; }
    }
    if (from < p) part.push(body.subarray(from, p));
    pos += 27 + h[26] + size;
  }
  const [head, tags] = packets;
  if (!head || !tags) return {};
  const opus = latin1(head.subarray(0, 8)) === 'OpusHead';
  const out = { format: opus ? 'OPUS' : 'OGG' };
  const c = vorbis(tags.subarray(opus ? 8 : 7));
  out.title = c.TITLE; out.artist = c.ARTIST; out.album = c.ALBUM; out.explicit = advisory(c.ITUNESADVISORY);
  if (c.METADATA_BLOCK_PICTURE) {
    try { out.cover = flacPicture(Uint8Array.from(atob(c.METADATA_BLOCK_PICTURE), (ch) => ch.charCodeAt(0))); } catch { /* no cover then */ }
  }
  return out;
}

function join(parts) {
  if (parts.length === 1) return parts[0];
  const out = new Uint8Array(parts.reduce((a, x) => a + x.length, 0));
  let p = 0;
  for (const x of parts) { out.set(x, p); p += x.length; }
  return out;
}

/* ------------------------------------------------------------------ WAV */

async function readWav(file) {
  const b = new Uint8Array(await file.slice(0, 4096).arrayBuffer());
  const dv = new DataView(b.buffer);
  let p = 12;
  while (p + 8 <= b.length) {
    const id = latin1(b.subarray(p, p + 4));
    const len = dv.getUint32(p + 4, true);
    if (id === 'fmt ') {
      const rate = dv.getUint32(p + 12, true);
      const bits = dv.getUint16(p + 22, true);
      return { format: 'WAV', quality: `${bits}/${trimRate(rate)}` };
    }
    p += 8 + len + (len & 1);
  }
  return { format: 'WAV' };
}

/* -------------------------------------------------------------- helpers */

const syncsafe = (b, o) => (b[o] << 21) | (b[o + 1] << 14) | (b[o + 2] << 7) | b[o + 3];
const u32 = (b, o) => ((b[o] << 24) >>> 0) + (b[o + 1] << 16) + (b[o + 2] << 8) + b[o + 3];
const latin1 = (b) => String.fromCharCode(...b);
const trimRate = (hz) => String(Math.round(hz / 100) / 10).replace(/\.0$/, '');
