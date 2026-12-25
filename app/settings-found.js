/* The gear on the computer (app.js BAR, app.css .gear-keep): Settings and the window's controls
   wait out of sight in the top right corner until the pointer comes there. Someone new does not
   know that corner (friend test, December 2026: "Settings are hard to find"), so the gear stays in
   sight until Settings were opened once on this device; from then on it behaves as before.

   Kept in this window's own storage, never synced: finding Settings is learned per device.
   Decided once, at the first start with this rule: anything this app kept here before
   (its settings, the theme, What's new, its packs) means Settings were found already, so
   nobody who used the app sees the corner change. A fresh profile gets an explicit "not yet",
   which a restart keeps. Storage that cannot be read: as before (the gear waits in the corner). */
export const SEEN_KEY = 'still-music-settings-seen';

/** Keys an earlier start of this app leaves in its storage. */
const PAST = [/^still-music-/, /^still-theme$/, /^still-whatsnew-still-music$/, /^still-packs-/];

/** Whether anything in `kept` (a Storage) says the app was used here before. */
export function usedBefore(kept) {
  for (let i = 0; i < kept.length; i++) {
    const k = kept.key(i);
    if (k !== SEEN_KEY && PAST.some((re) => re.test(k))) return true;
  }
  return false;
}

/** True once Settings were opened on this device (or the app was used before this rule). */
export function settingsSeen(kept = globalThis.localStorage) {
  try {
    const v = kept.getItem(SEEN_KEY);
    if (v !== null) return v === 'true';
    const seen = usedBefore(kept);
    kept.setItem(SEEN_KEY, String(seen));
    return seen;
  } catch { return true; }
}

/** Settings were opened: the gear goes back to waiting in the corner. */
export function markSettingsSeen(kept = globalThis.localStorage) {
  try { kept.setItem(SEEN_KEY, 'true'); } catch {}
}
