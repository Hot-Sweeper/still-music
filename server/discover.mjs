import { discover } from '../app/discovery.js';
import { rankAtHome } from './recommend.mjs';

export async function discoverAtHome({ lib, signals, sources, kept, active, now }) {
  const rows = [], seen = new Set();
  for (const signal of signals) {
    if (!Array.isArray(signal)) continue;
    const [id, weight] = signal;
    if (typeof id !== 'string' || seen.has(id) || !Number.isFinite(weight) || Math.abs(weight) > 4) continue;
    if (!Object.hasOwn(lib.tracks, id) || lib.archived?.[id]?.on) continue;
    seen.add(id);
    rows.push({ artist: lib.tracks[id].artist, weight });
  }
  return discover({
    rows, kept, active, now,
    artist: name => sources.artist({ name }),
    album: ({ id, title, artist, source }) => sources.album({ id, title, artist, source, background: true }),
    search: async q => (await sources.search(q)).songs,
    async rank(songs) {
      const pairs = songs.map(t => [t.clap, t.eg]);
      const { picks } = await rankAtHome(lib, signals, pairs);
      return picks.filter(id => /^preview:\d+$/.test(id)).map(id => songs[Number(id.slice(8))]);
    },
  });
}
