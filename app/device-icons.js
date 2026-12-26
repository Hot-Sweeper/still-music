// The icon you pick for a device (docs/device-icons.md). It belongs to the device, not to the one you pick
// it on: the home keeps them all (library.json, `icons`), so every device shows the same one. Shared by the
// app and server/home.mjs; the phone's copy is DeviceIcons.kt.

/** The home's own key. A device's key never starts with a star. */
export const HOME = '*home';

/** What can be picked, by the shared set's names, in the order shown: homes, computers, handhelds, sound, on the way, only nice. */
export const ICONS = ['home', 'house', 'village', 'castle', 'storage', 'computer', 'desktop', 'laptop', 'tablet', 'phone', 'watch', 'tv',
  'speaker', 'speaker-bluetooth', 'headphones', 'radio', 'car', 'bike', 'train', 'cafe', 'mountain', 'star', 'heart', 'gem'];

/** A device by its name, however it is written: the same computer pairs as "space-station" and plays as "Space Station". */
export const iconKey = (name) => String(name || '').toLowerCase().replace(/\.(local|lan|home)$/, '').replace(/[-_\s]+/g, ' ').replace(/^[\s*]+|\s+$/g, '').slice(0, 60);

const KEY = (k) => k === HOME || (!!k && k === iconKey(k));
// A name, so a newer app can pick what this one does not have yet; '' is automatic again.
const ICON = /^([a-z][a-z-]{0,30})?$/;
const MAX = 200;

/**
 * Takes `from` ({ key: { icon, at } }) into `into`: the newest pick of each device wins. Returns the keys
 * that changed. Anything else in there is dropped.
 */
export function mergeIcons(into, from, now = Date.now()) {
  const changed = [];
  for (const [k, v] of Object.entries(from && typeof from === 'object' && !Array.isArray(from) ? from : {}).slice(0, MAX)) {
    if (!KEY(k) || typeof v?.icon !== 'string' || !ICON.test(v.icon)) continue;
    // A clock that runs ahead must not win for years.
    const at = Math.min(+v.at || 0, now);
    const have = Object.hasOwn(into, k) ? into[k] : null;
    if (!(at > (have?.at || 0)) || (!have && Object.keys(into).length >= MAX)) continue;
    into[k] = { icon: v.icon, at };
    changed.push(k);
  }
  return changed;
}

/** What was picked for a device, or '' (automatic): `has` says which icons this app can draw. */
export const pickedIcon = (icons, key, has = () => true) => {
  const icon = Object.hasOwn(icons, key) ? icons[key].icon : '';
  return icon && has(icon) ? icon : '';
};

/**
 * The devices to pick for, each once: the home, this one, then the others by name. `paired`: GET /api/devices;
 * `open`: the Connect list, which knows better what a device is.
 */
export function iconDevices({ home, me, paired = [], open = [] }) {
  const rows = [{ key: HOME, name: home, what: 'home' }, { key: iconKey(me.name), name: me.name, what: 'this', device: me }];
  const others = new Map();
  for (const d of open) if (d.id !== me.id) others.set(iconKey(d.name), { name: d.name, device: d });
  for (const d of paired) {
    const name = d.name || d.device, key = iconKey(name);
    if (d.you || others.has(key)) continue;
    others.set(key, { name, device: { name, kind: d.kind } });
  }
  others.delete('');
  others.delete(rows[1].key);
  return [...rows.filter((r) => r.key), ...[...others].map(([key, d]) => ({ key, what: 'other', ...d })).sort((a, b) => a.name.localeCompare(b.name))];
}
