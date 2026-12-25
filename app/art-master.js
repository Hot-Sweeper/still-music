// A library ID survives renames, analysis and sync. Mixes and playlists have
// their own versioned keys because their contents can change.
export const masterKey = id => id + '|master';
export const isMaster = key => key.endsWith('|master');

// Keep the sharpest existing copy of a song rather than drawing over it on
// upgrade. A pinned master always wins, even after an engine update.
export function savedCovers(entries, version) {
  const songs = new Map(), other = [];
  for (const e of entries) {
    if (!(e.blob instanceof Blob) || !e.blob.size) continue;
    const match = /^([^|]+)\|(master|[vhs][lpbi]*)(?:@(\d+))?$/.exec(e.key);
    if (!match || /^(group|mix|look):/.test(e.key)) {
      if (e.v === version) other.push(e);
      continue;
    }
    const key = masterKey(match[1]);
    const size = isMaster(e.key) ? Infinity : Number(match[3] || 320);
    const old = songs.get(key);
    if (!old || size > old.size || (size === old.size && e.at > old.entry.at))
      songs.set(key, { size, entry: { ...e, key } });
  }
  return other.concat(Array.from(songs.values(), s => s.entry));
}
