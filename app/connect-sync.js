// Still Connect: what keeps every device's picture of the session true
// (server/connect.mjs is the home's half, app.js the desktop's, Connect.kt
// follows the same rules on the phone).
//
// A device that plays tells the home everything (song, what it looks like,
// queue, where it plays from, shuffle, repeat) whenever any of it changes
// and at least every half minute; in between, short reports carry the place.
// So whatever got lost on the way (a report overtaken by an older one, the
// home restarted, another copy of the device), the home and every device
// watching it are right again within one report. A device watching applies
// the home's changes in order: an older one is dropped, a missed one fetches
// the whole session.

/** Older homes report the watch as a computer. Match both parts of its original identity. */
/* A device's glyph (December 2026: as exact as can be). What it plays through wins when that is
   anything but its own speaker (AirPods, wired headphones, a Bluetooth speaker, a TV), else what the
   device is (phone, tablet, laptop, desktop, watch). Glyph ids are the kinds themselves, from the shared
   Still icons; `has(id)` says whether this app has one yet, and a missing one falls back step by step:
   the output to the device, a laptop or desktop to the computer, a tablet to the phone. */
const BASE = { laptop: 'computer', desktop: 'computer', computer: 'computer', tablet: 'phone', phone: 'phone', watch: 'watch' };
export function deviceIcon({ kind, id, name, out }, has = () => false) {
  if (out?.kind && out.kind !== 'speaker' && has(out.kind)) return out.kind;
  const legacyWatch = (!kind || kind === 'computer') && id?.startsWith('watch-') && name === 'Still Watch · Remote';
  const k = kind === 'watch' || legacyWatch ? 'watch' : BASE[kind] ? kind : 'computer';
  return has(k) ? k : BASE[k];
}

/** The longest the home goes without the whole picture from the device that plays (ms). */
export const FULL_EVERY = 30000;

/** A song as other devices show it while it plays here (connect.mjs cleanMeta). */
export const metaOf = (t) => (t ? { id: t.id, title: t.title || '', artist: t.artist || '', album: t.album || '', duration: +t.duration || 0, hasCover: !!t.hasCover } : null);

/** What a report says about the whole picture, to compare with the last one the home took. */
export const pictureOf = (snap) => ({
  track: snap.track ?? null, qi: snap.qi ?? -1, shuffle: !!snap.shuffle, repeat: !!snap.repeat,
  queue: (snap.queue || []).join(), entries: (snap.entryIds || []).join(), autoFrom: snap.autoFrom ?? null,
  ctx: JSON.stringify(snap.ctx ?? null), order: (snap.order || []).join(),
});

/**
 * Whether this report carries everything: when the home is to take the music
 * (claim), was told to (need), has not had it for FULL_EVERY, or anything but
 * the place changed since the last whole picture it took.
 */
export function wantsFull({ claim = false, picture, sent, now }) {
  if (claim || !sent || sent.need) return true;
  if (now - (sent.at || 0) >= FULL_EVERY) return true;
  return Object.keys(picture).some((k) => picture[k] !== sent.picture?.[k]);
}

/** The song is in the queue that came with it (a session without a queue is fine). */
export const consistent = (s) => !s?.track || !Array.isArray(s.queue) || s.queue.length === 0 || s.queue.includes(s.track);

/**
 * A change from the home onto the session as this device has it. One older
 * than what it has (seq) is dropped; one that skips a number means a change
 * was missed, and one whose song is not in its queue cannot be shown right:
 * both ask for the whole session.
 */
export function applyPatch(session, patch) {
  const have = Number(session?.seq);
  const seq = Number(patch?.seq);
  if (session && Number.isFinite(have) && Number.isFinite(seq) && seq <= have) return { session, stale: true, refetch: false };
  const next = { ...(session || {}), ...patch };
  const gap = !session || !Number.isFinite(have) || !Number.isFinite(seq) || seq > have + 1;
  return { session: next, stale: false, refetch: gap || !consistent(next) };
}

