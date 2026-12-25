// A pack of one's own, mixed from the looks Still brings along (still-ui.js, Mix your own).
//
// A mix is an ordinary pack: its parts are copied out of the looks they come from, so it needs
// nothing beside it, goes to the other devices like any pack, can be shared as a file, and every
// app checks it as it checks any other. What it was mixed from stands in its mix.json (the recipe),
// so it can be opened again and changed.
//
//   recipe  { v: 1, colours: { from, pick }, accent, letters, size, corners, spacing, icons,
//             picture, movement, covers: { style, colors } }
//           from, letters, icons, picture, movement: the id of a look, or '' for Still's own
//           pick: the look's own choices about colour, { wall: 'ochre' }
//   mixPack(recipe, { id, name, author, version, made }, donors) -> Map of the pack's files
//           donors: Map id -> { manifest, files } of the looks the recipe names
import * as StillPacks from './still-packs.js';

export const MIX_ID = 'still.theme.mix-';
export const RECIPE = 'mix.json';
export const isMix = (id) => String(id).startsWith(MIX_ID);
export const EMPTY = Object.freeze({ v: 1, colours: { from: '', pick: {} }, accent: null, letters: '', size: 1, corners: 1, spacing: 'regular', icons: '', picture: '', movement: '', covers: { style: 'every', colors: 'song' } });
export const CORNERS = [0, 0.4, 0.7, 1, 1.3];
export const SPACING = ['compact', 'regular', 'roomy'];
export const SIZES = [1, 1.1, 1.2];
const obj = (v) => v != null && typeof v === 'object' && !Array.isArray(v);
const copy = (v) => JSON.parse(JSON.stringify(v));

/** What stands in a mix.json as a whole recipe: anything odd or missing reads as Still's own. */
export function readRecipe(raw) {
  let r = raw;
  if (typeof raw === 'string' || raw instanceof Uint8Array) { try { r = JSON.parse(typeof raw === 'string' ? raw : new TextDecoder().decode(raw)); } catch { r = null; } }
  const from = (v) => (typeof v === 'string' && /^still\.theme\.[a-z0-9]+$/.test(v) ? v : '');
  const out = copy(EMPTY);
  if (!obj(r)) return out;
  if (obj(r.colours)) out.colours = { from: from(r.colours.from), pick: obj(r.colours.pick) ? Object.fromEntries(Object.entries(r.colours.pick).filter(([, v]) => ['string', 'boolean', 'number'].includes(typeof v)).slice(0, 8)) : {} };
  if (/^#[0-9a-f]{6}$/i.test(r.accent)) out.accent = r.accent.toLowerCase();
  for (const k of ['letters', 'icons', 'picture', 'movement']) out[k] = from(r[k]);
  if (SIZES.includes(r.size)) out.size = r.size;
  if (typeof r.corners === 'number' && r.corners >= 0 && r.corners <= 1.5) out.corners = r.corners;
  if (SPACING.includes(r.spacing)) out.spacing = r.spacing;
  if (obj(r.covers)) out.covers = { style: typeof r.covers.style === 'string' ? r.covers.style : 'every', colors: r.covers.colors === 'pack' ? 'pack' : 'song' };
  return out;
}

/* ----- reading a look */
const optionOf = (m, key) => (m.options || []).find((o) => o.key === key);
const picked = (m, pick, key) => (Object.prototype.hasOwnProperty.call(pick, key) ? pick[key] : optionOf(m, key)?.default);
const holds = (m, pick, e) => !e.when || picked(m, pick, e.when.option) === e.when.is;
const plain = (m, pick, v) => (obj(v) && typeof v.option === 'string' ? picked(m, pick, v.option) : Array.isArray(v) ? v : obj(v) ? Object.fromEntries(Object.entries(v).map(([k, x]) => [k, plain(m, pick, x)])) : v);
/** The entries of one part that count with these choices, their options filled in, `when` gone, `for` kept. */
const entries = (m, part, pick = {}) => (m?.[part] || []).filter((e) => holds(m, pick, e)).map(({ when, ...e }) => ({ ...plain(m, pick, e), ...(e.for ? { for: e.for } : {}) }));

/** The colour choices of a look: its usual one first, then each of its own. [{ pick, title }], title null for the usual one. */
export function colourChoices(m) {
  const out = [{ pick: {}, title: null }];
  const about = new Set((m.look || []).filter((e) => e.when && e.colors).map((e) => e.when.option));
  for (const o of m.options || []) if (about.has(o.key)) for (const c of o.choices || []) if (c.value !== o.default) out.push({ pick: { [o.key]: c.value }, title: c.title });
  return out;
}
/** Whether a look has something of its own for a part of a mix. */
export function hasPart(m, part) {
  if (part === 'letters') return (m.look || []).some((e) => String(e.type?.font || '').startsWith('fonts/'));
  if (part === 'icons') return (m.images || []).some((e) => Object.keys(e.files || {}).some((k) => k.startsWith('icons/')));
  if (part === 'picture') return (m.images || []).some((e) => Object.keys(e.files || {}).some((k) => k.startsWith('background/')));
  return (m.look || []).some((e) => e[part === 'movement' ? 'motion' : 'colors']);
}
/** The picture a look puts behind the first page in one theme, as a path in it, or null. */
export function pictureOf(m, context) {
  const all = entries(m, 'images').flatMap((e) => Object.entries(e.files || {}).filter(([k]) => k.startsWith('background/')).map(([, path]) => ({ path, contexts: e.contexts })));
  return (all.find((x) => x.contexts?.includes(context)) || all[0])?.path || null;
}

/** An accent as somebody chose it, moved just far enough towards white or black to be read on this ground. */
export function readableOn(accent, ground) {
  const bg = StillPacks.parseColor(ground), want = StillPacks.parseColor(accent);
  const dark = StillPacks.contrast([255, 255, 255, 1], bg) > StillPacks.contrast([0, 0, 0, 1], bg);
  const hex = (c) => `#${c.slice(0, 3).map((x) => Math.round(x).toString(16).padStart(2, '0')).join('')}`;
  for (let t = 0; t <= 1; t += 0.05) {
    const c = [0, 1, 2].map((i) => want[i] + ((dark ? 255 : 0) - want[i]) * t).concat(1);
    if (StillPacks.contrast(c, bg) >= 4.8) return hex(c);
  }
  return dark ? '#ffffff' : '#000000';
}

/** The looks a recipe takes something from. */
export const donorsOf = (r) => [...new Set([r.colours.from, r.letters, r.icons, r.picture, r.movement])].filter(Boolean);

/** The mix as a pack: Map of its files, still-pack.json among them. A look that is not there counts as Still's own. */
export function mixPack(recipe, { id, name, author, version = '1.0.0', made }, donors = new Map()) {
  const r = readRecipe(recipe), files = new Map();
  const at = (from) => donors.get(from) || null;
  const look = [], images = [], settings = [];
  const take = (d, path) => { const b = d.files.get(path); if (b) files.set(path, b); return !!b; };

  const c = at(r.colours.from);
  if (c) {
    for (const e of entries(c.manifest, 'look', r.colours.pick)) if (e.colors) look.push({ ...(e.for ? { for: e.for } : {}), colors: e.colors });
    // How far a song's colours may light the page belongs to the colours: a look of one colour turns that off.
    for (const e of entries(c.manifest, 'settings', r.colours.pick)) {
      const values = Object.fromEntries(Object.entries(e.values || {}).filter(([k]) => /\.coverLight$/.test(k)));
      if (Object.keys(values).length) settings.push({ ...(e.for ? { for: e.for } : {}), values });
    }
  }
  if (r.accent) {
    const own = Object.assign({}, StillPacks.STILL_PACK.look[0].colors);
    const ground = (cx) => look.reduce((v, e) => e.colors?.[cx]?.['still-canvas'] || v, own[cx]?.['still-canvas']);
    const tint = (hex, a) => `rgba(${StillPacks.parseColor(hex).slice(0, 3).join(', ')}, ${a})`;
    const mine = (cx) => { const a = readableOn(r.accent, ground(cx)); return { 'still-accent': a, 'still-soul-fill': tint(a, cx === 'light' ? 0.12 : 0.15), 'still-soul-edge': tint(a, 0.4) }; };
    look.push({ colors: { dark: mine('dark'), oled: (({ 'still-accent': a }) => ({ 'still-accent': a, 'still-soul-fill': tint(a, 0.15), 'still-soul-edge': tint(a, 0.4) }))({ 'still-accent': readableOn(r.accent, '#000000') }), light: mine('light') } });
  }

  const l = at(r.letters), type = { scale: r.size };
  if (l) {
    // Its own size only where the letters are drawn small (Clay): a look made to be large (Clear) lends its letters, not that.
    for (const e of entries(l.manifest, 'look')) if (e.type) {
      if (String(e.type.font || '').startsWith('fonts/') && take(l, e.type.font)) {
        type.font = e.type.font;
        if (e.type.fontBold && take(l, e.type.fontBold)) type.fontBold = e.type.fontBold; else delete type.fontBold;
      }
      if (e.type.scale > 1 && e.type.scale < 1.08) type.scale = Math.min(1.2, Math.round(r.size * e.type.scale * 100) / 100);
    }
    const licence = 'fonts/licence.json';
    if (type.font) take(l, licence);
  }
  look.push({ type, shape: { radius: r.corners, density: r.spacing } });

  const mv = at(r.movement);
  if (mv) for (const e of entries(mv.manifest, 'look')) {
    const press = Object.fromEntries(Object.entries(e.shape || {}).filter(([k]) => ['pressScale', 'rowPressScale', 'liftScale'].includes(k)));
    if (e.motion || e.feel || Object.keys(press).length) look.push({ ...(e.motion ? { motion: e.motion } : {}), ...(Object.keys(press).length ? { shape: press } : {}), ...(e.feel ? { feel: e.feel } : {}) });
  }

  const pictures = (from, want) => {
    const d = at(from);
    if (d) for (const e of entries(d.manifest, 'images')) {
      const its = Object.fromEntries(Object.entries(e.files || {}).filter(([k, p]) => k.startsWith(want) && take(d, p)));
      if (Object.keys(its).length) images.push({ ...e, files: its });
    }
  };
  pictures(r.icons, 'icons/');
  pictures(r.picture, 'background/');
  settings.push({ for: { apps: ['still-music'] }, values: { 'covers.style': r.covers.style, 'covers.colors': r.covers.colors } });

  const manifest = { format: 1, id, name, version, ...(made ? { made } : {}), author, look, ...(settings.length ? { settings } : {}), ...(images.length ? { images } : {}) };
  const text = (v) => new TextEncoder().encode(`${JSON.stringify(v, null, 2)}\n`);
  files.set(RECIPE, text(r));
  files.set('still-pack.json', text(manifest));
  return files;
}

/** Another roll: every part that is not kept gets something else. rnd: 0 to 1. choices: what there is, by part. */
export function roll(recipe, choices, kept = new Set(), rnd = Math.random) {
  const r = copy(recipe);
  const any = (list, now) => { const rest = list.filter((x) => JSON.stringify(x) !== JSON.stringify(now)); return rest.length ? copy(rest[Math.min(rest.length - 1, Math.floor(rnd() * rest.length))]) : now; };
  for (const [part, list] of Object.entries(choices)) if (!kept.has(part) && list.length) r[part] = any(list, r[part]);
  if (choices.colours && !kept.has('colours')) r.accent = null;
  return r;
}
