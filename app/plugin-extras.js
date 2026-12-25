// Contributions are data. Only the host chooses which settings and CSS properties they affect.
const roles = ['canvas', 'surface', 'text', 'muted', 'accent'];
function luminance(hex) {
  const values = hex.slice(1).match(/../g).map(pair => {
    const x = parseInt(pair,16) / 255;
    return x <= .04045 ? x / 12.92 : ((x + .055) / 1.055) ** 2.4;
  });
  return .2126 * values[0] + .7152 * values[1] + .0722 * values[2];
}
export function palettes(input) {
  if (!input || typeof input !== 'object' || Array.isArray(input)) return null;
  const out = {};
  for (const [mode, colors] of Object.entries(input)) {
    if (!['dark','light','oled'].includes(mode) || !colors || Object.keys(colors).length !== roles.length) return null;
    if (!roles.every(k => typeof colors[k] === 'string' && /^#[\da-f]{6}$/i.test(colors[k]))) return null;
    if (mode === 'oled' && colors.canvas !== '#000000') return null;
    for (const bg of [colors.canvas, colors.surface]) {
      const a = luminance(bg) + .05;
      for (const fg of [colors.text, colors.muted, colors.accent]) {
        const b = luminance(fg) + .05;
        if ((mode === 'light' ? a / b : b / a) < 4.5) return null;
      }
    }
    out[mode] = Object.fromEntries(roles.map(k => [k, colors[k]]));
  }
  return Object.keys(out).length ? out : null;
}

const tokens = { canvas:['--still-canvas'], surface:['--panel','--surface','--still-pill','--still-pill-strong','--still-soul-fill'],
  text:['--still-text','--still-title-lit'], muted:['--still-muted','--faint','--still-title-rest'], accent:['--still-accent'] };
export function applyPalette(root, theme) {
  const colors = palettes(theme)?.[root.dataset.theme];
  for (const [role, names] of Object.entries(tokens)) for (const name of names) {
    if (colors) root.style.setProperty(name, colors[role]);
    else root.style.removeProperty(name);
  }
}

// Only exact library matches influence the listener's vote. A clip's duration
// is optional. Do not retain free text, URLs, social identities or timestamps.
const clean = x => typeof x === 'string' && x.length <= 160 && !/[\x00-\x1f]/.test(x) ? x.trim() : '';
const key = (title, artist) => [title, artist].map(x => x.trim().normalize('NFKC').toLowerCase().replace(/\s+/gu, ' ')).join('\n');
export function savedSounds(reply) {
  if (!Array.isArray(reply?.sounds) || reply.sounds.length > 200) return [];
  const seen = new Set(), out = [];
  for (const x of reply.sounds) {
    const title = clean(x?.title), artist = clean(x?.artist);
    if (!title || !artist || (x.duration != null && !(Number.isFinite(x.duration) && x.duration > 0 && x.duration <= 86400))) continue;
    const k = key(title,artist);
    if (seen.has(k)) continue;
    seen.add(k);
    out.push({title,artist,...(x.duration == null ? {} : {duration:x.duration})});
  }
  return out;
}
export function contextMatches(tracks, sounds) {
  const matches = new Set();
  if (!sounds.length) return matches;
  const byName = new Map();
  for (const t of tracks) {
    if (t.preview || !t.title || !t.artist) continue;
    const k = key(t.title, t.artist);
    if (!byName.has(k)) byName.set(k, []);
    byName.get(k).push(t);
  }
  for (const x of sounds) {
    const candidates = (byName.get(key(x.title,x.artist)) || []).filter(t => !x.duration || Math.abs(t.duration - x.duration) <= 5);
    if (candidates.length === 1) matches.add(candidates[0].id);
  }
  return matches;
}

// Device choices are tied to the paired home and to the exact package reviewed.
// Keep just one provider per feature. Replacing a provider revokes the old one.
export function pluginExtras({home, store, root, learning, changed, failed}) {
  const identity = p => JSON.stringify([home.conf?.base, p.id, p.sha256]);
  const selected = feature => store.get('plugin-' + feature, null);
  const isOn = (p, feature) => selected(feature) === identity(p);
  let theme, sounds = [], revision = 0, owner, retry = 0, listRevision = 0;
  let nextCheck = 0, lastBase;
  function stopLearning() {
    store.set('plugin-context', null);
    if (owner) clearContext();
  }
  const apply = () => applyPalette(root, theme);
  function clearContext() {
    revision++;
    owner = null;
    retry = 0;
    sounds = [];
    changed();
  }
  async function sync(list) {
    if (!Array.isArray(list)) return;
    listRevision++;
    const find = cap => list.find(p => p.enabled && !['changed','broken','off'].includes(p.state)
      && p.capabilities?.includes(cap) && isOn(p,cap));
    const style = find('theme');
    if (!style && selected('theme')) store.set('plugin-theme', null);
    theme = style?.theme;
    apply();
    const p = learning() && find('context');
    if (!p) {
      if (selected('context') || owner) stopLearning();
      return;
    }
    const key = identity(p);
    if (owner === key && Date.now() < retry) return;
    if (owner !== key) clearContext();
    owner = key;
    const ticket = ++revision;
    retry = Date.now() + 3600000;
    try {
      const result = await home.call('/api/plugins/' + encodeURIComponent(p.id) + '/context',
        {method:'POST', body:{sha256:p.sha256}, timeout:12000});
      if (ticket !== revision || !home.connected || !learning() || !isOn(p,'context')) return;
      sounds = savedSounds(result);
      changed();
    } catch {
      if (ticket !== revision) return;
      sounds = [];
      retry = Date.now() + 300000;
      changed();
      failed();
    }
  }
  function toggle(p, feature, list) {
    if (!p.enabled || !p.capabilities?.includes(feature) || !['theme','context'].includes(feature)) return;
    if (feature === 'context' && !learning()) return;
    store.set('plugin-' + feature, isOn(p,feature) ? null : identity(p));
    return sync(list);
  }
  async function refresh() {
    if (!home.connected || (!selected('context') && !selected('theme'))) return;
    const base = home.conf?.base;
    if (base === lastBase && Date.now() < nextCheck) return;
    lastBase = base;
    nextCheck = Date.now() + 60000;
    const request = ++listRevision;
    try {
      const result = await home.call('/api/plugins');
      if (request === listRevision && home.connected && base === home.conf?.base) await sync(result.plugins);
    } catch { /* Offline. Recheck on the next home sync. */ }
  }
  return { isOn, learning, stopLearning, apply, toggle, sync, refresh, matches: tracks => contextMatches(tracks, sounds) };
}
