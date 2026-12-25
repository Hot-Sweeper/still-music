// A paired phone can still send an older analysis after a computer has
// remeasured the same file. Compare the versions before accepting either
// direction of sync. The beat grid depends on the edges used to measure it.
const version = field => Number.isSafeInteger(field?.v) ? field.v : 0;
const newer = (a,b) => a != null && (b == null || version(a) > version(b));

export function mergeMeasurements(track, incoming) {
  const edges = newer(incoming.edges, track.edges);
  const feel = newer(incoming.feel, track.feel) ||
    (edges && incoming.feel != null && version(incoming.feel) === version(track.feel));
  if (edges) track.edges = incoming.edges;
  if (feel) track.feel = incoming.feel;
  return edges || feel;
}

// A field already sent at an earlier version needs sending again.
export function knownFields(track, home, keys) {
  const pending = newer(track.edges, home.edges);
  return keys.filter(k => !(pending && (k === 'edges' || k === 'feel')) &&
    !(k === 'feel' && newer(track.feel, home.feel)));
}

// Do not fetch a whole remote file just to improve an existing transition.
// Playback measures the current and upcoming songs in advance.
export function backgroundMeasure(track, connected, measured, needsPeak) {
  if (track.path || track.blob) return !measured || needsPeak;
  return !!(connected && track.home && !measured && (!track.edges || track.loud == null));
}
