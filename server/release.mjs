// The note beside the newest Android build (data/app/still-music.json, written by
// android/tools/build.sh): versionCode, versionName, sha256, size, published, and
// optionally `notes`, What's new in three short lines at most. The home serves the
// file as it is (phones read the notes themselves, Updater.kt); the download page
// shows them through here. Old notes without `notes` stay valid.

export const NOTES = 3;
const NOTE_CHARS = 120;

/** What's new as at most three short lines: from a list, or one text with line breaks. */
export function releaseNotes(note) {
  const raw = Array.isArray(note?.notes) ? note.notes : typeof note?.notes === 'string' ? note.notes.split('\n') : [];
  return raw
    .map((l) => (typeof l === 'string' ? l.trim().replace(/^[-*\s]+/, '').trim() : ''))
    .filter(Boolean)
    .slice(0, NOTES)
    .map((l) => (l.length > NOTE_CHARS ? `${l.slice(0, NOTE_CHARS - 1).trimEnd()}…` : l));
}

const TYPES = { apk: 'application/vnd.android.package-archive', json: 'application/json', jpg: 'image/jpeg', jpeg: 'image/jpeg', png: 'image/png', webp: 'image/webp', mp4: 'video/mp4', webm: 'video/webm' };

/** Where the public builds are. A home without a build of its own (data/app/) sends its phones here. */
export const RELEASES = 'https://github.com/Hot-Sweeper/still-music/releases/latest/download/';
/** The public place of a release file, or null: a release carries the build, its note and What's new, no pictures. */
export const publicRelease = (rel) => (rel.includes('/') ? null : RELEASES + rel);

/**
 * The release files the home serves from data/app/, by request path: the build and its note,
 * What's new (whatsnew.json) and its pictures or clips (whatsnew/<name>). Anything else, and any
 * path that tries to leave the folder, is null.
 */
export function releaseFile(p) {
  if (p === '/app/still-music.apk' || p === '/app/still-music.json' || p === '/app/whatsnew.json') {
    const name = p.slice('/app/'.length);
    return { rel: name, type: TYPES[name.split('.').pop()], download: name.endsWith('.apk') };
  }
  const m = /^\/app\/whatsnew\/([A-Za-z0-9][A-Za-z0-9._-]{0,80}\.(jpg|jpeg|png|webp|mp4|webm))$/.exec(p);
  if (!m || m[1].includes('..')) return null;
  return { rel: `whatsnew/${m[1]}`, type: TYPES[m[2]], download: false };
}
