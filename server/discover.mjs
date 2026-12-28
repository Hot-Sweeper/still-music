import { discover } from '../app/discovery.js';
import { songsSeen } from '../app/match.js';
import { rankAtHome } from './recommend.mjs';

/** `artists`: [[artist, interest]], `less`: artists asked for less of (both from the shared profile), `known`: the library's songs in any version. */
export async function discoverAtHome({ lib, signals, sources, kept, active, now, artists = [], less = new Set(), known }) {
  const rows = [], seen = new Set();
  const name = x => String(x || '').trim().toLowerCase();
  const mine = known || (all => song => all.has(song))(songsSeen(Object.values(lib.tracks)));
  for (const signal of signals) {
    if (!Array.isArray(signal)) continue;
    const [id, weight] = signal;
    if (typeof id !== 'string' || seen.has(id) || !Number.isFinite(weight) || Math.abs(weight) > 4) continue;
    if (!Object.hasOwn(lib.tracks, id) || lib.archived?.[id]?.on) continue;
    seen.add(id);
    if (!less.has(name(lib.tracks[id].artist))) rows.push({ artist: lib.tracks[id].artist, weight });
  }
  return discover({
    rows, kept, active, now, known: song => mine(song) || less.has(name(song.artist)),
    artist: name => sources.artist({ name }),
    album: ({ id, title, artist, source }) => sources.album({ id, title, artist, source, background: true }),
    search: async q => (await sources.search(q)).songs,
    async rank(songs) {
      const pairs = songs.map(t => [t.clap, t.eg]);
      const { picks } = await rankAtHome(lib, signals, pairs, artists);
      return picks.filter(id => /^preview:\d+$/.test(id)).map(id => songs[Number(id.slice(8))]);
    },
  });
}
