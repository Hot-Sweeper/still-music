// Which file in the music folder is which song: one that was moved or renamed stays the song it was
// (its id, likes, archive, sound settings and what was heard), and one file is never two songs.
import path from 'node:path';

/** How a file is looked up: Windows takes "ABBA" and "Abba" for the same name, so the home does there too. */
export const fileKey = (rel, platform = process.platform) => (platform === 'win32' ? rel.toLowerCase() : rel);

/** Only this says a file is gone. Any other error (no access, a drive that hiccups) says nothing. */
export const isGone = (err) => err?.code === 'ENOENT' || err?.code === 'ENOTDIR';

const said = (s) => String(s || '').trim().toLowerCase();
/**
 * Whether a file found under a new name is song `t`: exactly as big, and the same title and artist or
 * the same file name (a song renamed in the app keeps its file's). The caller makes sure that `t`'s
 * own file is gone, or two equal copies would be taken for one.
 */
export function sameSong(t, { size, title, artist, file }) {
  if (!size || t.size !== size) return false;
  return (said(t.title) === said(title) && said(t.artist) === said(artist)) || path.basename(t.file) === path.basename(file);
}

/**
 * Entries that came to share one file (a song received while the home was scanning, before December
 * 2026) become one: the one with a like, a place in a playlist, plays or the most known about it. It
 * takes over what only the others had. Returns the ids to take out of the library; the file stays.
 */
export function joinDoubles(lib, bump, key = fileKey) {
  const byFile = new Map();
  for (const t of Object.values(lib.tracks)) byFile.set(key(t.file), [...(byFile.get(key(t.file)) || []), t]);
  const doubles = [...byFile.values()].filter((same) => same.length > 1);
  if (!doubles.length) return [];
  const likes = lib.likes ||= {}, archived = lib.archived ||= {}, played = lib.played ||= {};
  const lists = Object.values(lib.playlists).filter((pl) => !pl.deleted && Array.isArray(pl.items));
  const placed = new Set(lists.flatMap((pl) => pl.items.map((x) => x.trackId)));
  const worth = (t) => [likes[t.id]?.on, placed.has(t.id), played[t.id]].filter(Boolean).length * 1000 + Object.values(t).filter((v) => v != null).length;
  const out = [];
  for (const same of doubles) {
    const [keep, ...rest] = same.sort((a, b) => worth(b) - worth(a) || (a.added || 0) - (b.added || 0));
    for (const t of rest) {
      for (const [k, v] of Object.entries(t)) if (k !== 'drawn' && keep[k] == null) keep[k] = v;
      if (likes[t.id]?.on && !likes[keep.id]?.on) likes[keep.id] = { ...likes[t.id] };
      // In sight if either was: the double put away must not take the song with it.
      if (archived[keep.id]?.on && !archived[t.id]?.on) archived[keep.id] = { on: false, at: Date.now() };
      if ((played[t.id] || 0) > (played[keep.id] || 0)) played[keep.id] = played[t.id];
      for (const pl of lists) {
        if (!pl.items.some((x) => x.trackId === t.id)) continue;
        const there = pl.items.some((x) => x.trackId === keep.id);
        pl.items = there ? pl.items.filter((x) => x.trackId !== t.id) : pl.items.map((x) => (x.trackId === t.id ? { ...x, trackId: keep.id } : x));
        // Newer than what the devices have, older than anything a person does to it (imports.mjs, link).
        pl.updated = (pl.updated || 0) + 1;
        pl.rev = bump();
      }
      out.push(t.id);
    }
    keep.rev = bump();
  }
  return out;
}
