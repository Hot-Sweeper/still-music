// What you opened or played from search lately, newest first, as on the phone (Recent.kt): songs, songs a music
// source found (kept with what the source said about them, so they show and play again without searching),
// artists, albums and playlists. On this computer only, never synced. The rules alone; app.js keeps and draws them.
export const MAX = 20;
const KINDS = ['song', 'found', 'artist', 'album', 'playlist'];
export const keyOf = (e) => `${e.k}:${e.id}`;
const once = (list) => { const seen = new Set(); return list.filter((e) => !seen.has(keyOf(e)) && seen.add(keyOf(e))).slice(0, MAX); };

/** `e` first, an older copy of it gone. */
export const put = (list, e) => once([e, ...list]);
/** Undo: `gone` back at its place `at`; what was opened again meanwhile stays where it is now. */
export const putBack = (list, gone, at) => once([...list.slice(0, at), ...gone, ...list.slice(at)]);
/** What was kept, without anything that cannot be read: an older or broken list is never an error. */
export const read = (kept) => once((Array.isArray(kept) ? kept : []).filter((e) => KINDS.includes(e?.k) && e.id && typeof e.id === 'string' && (e.k !== 'found' || e.raw?.id)));
