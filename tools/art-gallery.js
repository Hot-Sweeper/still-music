// Still Music cover gallery: every family, synthetic songs, before and after, colour inspiration,
// real songs and timings, each drawn as one contact sheet. Open tools/art-gallery.html through a
// static server bound to 127.0.0.1 (or let tools/art-shots.cjs render it headless to JPEG).
//
// URL parameters (all optional):
//   sections  comma list: families, synthetic, before, inspire, real, sample, list, curated, liked, timing
//   family    one family name: 24 of its variants at 256 px and 40 px (for working on one family)
//   data      URL of real feature records [{ id, title, artist, covered, near, f }]
//   covers    URL of { id: base64 48x48 RGB } for the neighbours' real covers
//   before    URL of the old engine (a module exporting paint), for the before and after sheet

import { paint, planOf } from '../app/soundart.js';
import { FAMILY } from "../app/art/registry.js";
import { FAMILY_VIBE } from '../app/art/vibe.js';
import { FORMS } from '../app/art/forms.js';

const q = new URLSearchParams(location.search);
const OUT = (window.SHEETS = []);
const log = (s) => { (window.LOG ||= []).push(s); console.log(s); };

// ---------------------------------------------------------------- synthetic songs
import { ARCHETYPES } from './art-archetypes.mjs';
const NAMES = Object.keys(ARCHETYPES);
const song = (name, i) => ({ seed: `synthetic:${name}:${i}`, ...ARCHETYPES[name] });

// ---------------------------------------------------------------- sheets
function sheet(title, rows, opts = {}) {
  // rows: [{ label, items: [{ canvas, label }] }]; tiles drawn at their own size.
  const pad = 14, lab = opts.labels === false ? 0 : 30, head = 46;
  let H = head, Wd = 0;
  for (const r of rows) {
    const w = r.items.reduce((a, it) => a + it.canvas.width + pad, pad + (r.label ? 120 : 0));
    const h = Math.max(...r.items.map((it) => it.canvas.height)) + lab + pad;
    r.h = h; H += h; Wd = Math.max(Wd, w);
  }
  const c = document.createElement('canvas');
  c.width = Math.max(Wd, 400); c.height = H + pad;
  const x = c.getContext('2d');
  x.fillStyle = '#0b0b0b'; x.fillRect(0, 0, c.width, c.height);
  x.fillStyle = '#eef0ee'; x.font = '600 20px Inter, system-ui, sans-serif';
  x.fillText(title, pad, 30);
  let y = head;
  x.font = '11px Inter, system-ui, sans-serif';
  for (const r of rows) {
    let X = pad;
    if (r.label) { x.fillStyle = '#eef0ee'; x.font = '600 13px Inter, system-ui, sans-serif'; x.fillText(r.label, X, y + 16); X += 120; x.font = '11px Inter, system-ui, sans-serif'; }
    for (const it of r.items) {
      x.drawImage(it.canvas, X, y);
      if (lab && it.label) {
        x.fillStyle = '#8d8d8d';
        const lines = String(it.label).split('\n');
        lines.slice(0, 2).forEach((l, k) => x.fillText(l.slice(0, Math.floor(it.canvas.width / 6)), X, y + it.canvas.height + 13 + k * 12));
      }
      X += it.canvas.width + pad;
    }
    y += r.h;
  }
  document.body.append(Object.assign(document.createElement('h2'), { textContent: title }), c);
  OUT.push({ name: opts.file || title.toLowerCase().replace(/[^a-z0-9]+/g, '-'), canvas: c });
  return c;
}
const toCanvas = (oc) => { const c = document.createElement('canvas'); c.width = oc.width; c.height = oc.height; c.getContext('2d').drawImage(oc, 0, 0); return c; };
const tile = (f, size, options, label) => {
  const r = paint(f, size, options);
  return { canvas: toCanvas(r.canvas), label: label ?? shortPlan(r.plan) };
};
const shortPlan = (P) => `${P.family}${P.form ? ' ' + P.form : ''}${P.optic ? ' ~' + P.optic : ''}${P.texture ? '+' + P.texture : ''} ${P.comp.kind}\n${P.pal.name}${P.light ? ' light' : ''}`;
const fromRGB = (b64, n = 48) => {
  const s = atob(b64), c = document.createElement('canvas'); c.width = c.height = n;
  const x = c.getContext('2d'), img = x.createImageData(n, n);
  for (let i = 0; i < n * n; i++) { img.data[i * 4] = s.charCodeAt(i * 3); img.data[i * 4 + 1] = s.charCodeAt(i * 3 + 1); img.data[i * 4 + 2] = s.charCodeAt(i * 3 + 2); img.data[i * 4 + 3] = 255; }
  x.putImageData(img, 0, 0);
  return c;
};
const scaled = (c, n) => { const o = document.createElement('canvas'); o.width = o.height = n; const x = o.getContext('2d'); x.imageSmoothingQuality = 'high'; x.drawImage(c, 0, 0, n, n); return o; };
const swatches = (cols, w = 96, h = 96) => {
  const c = document.createElement('canvas'); c.width = w; c.height = h;
  const x = c.getContext('2d');
  let y = 0;
  for (const [r, g, b, wt] of cols) { const hh = Math.max(4, Math.round(wt * h)); x.fillStyle = `rgb(${r},${g},${b})`; x.fillRect(0, y, w, hh); y += hh; }
  return c;
};

// A synthetic song that suits a family: the archetype whose vibe scores it highest, varied by seed.
function suited(fam, k) {
  const row = FAMILY_VIBE[fam];
  const ranked = NAMES.map((n) => {
    const P = planOf(song(n, 0));
    let s = 0;
    for (const a in row) if (P.V[a] != null && typeof P.V[a] === 'number') s += row[a] * (['E', 'T', 'Pn', 'Br'].includes(a) ? P.V[a] - 0.5 : P.V[a]);
    return [n, s];
  }).sort((a, b) => b[1] - a[1]);
  return song(ranked[k % 4][0], k);
}

// ---------------------------------------------------------------- sections
async function families() {
  const fams = Object.keys(FAMILY);
  for (let i = 0; i < fams.length; i += 6) {
    const rows = fams.slice(i, i + 6).map((fam) => {
      const items = [];
      for (let k = 0; k < 4; k++) items.push(tile(suited(fam, k), 256, { family: fam }));
      const small = [];
      for (let k = 0; k < 4; k++) small.push(tile(suited(fam, k), 40, { family: fam }, ''));
      return { label: fam, items: [...items, ...small] };
    });
    sheet(`Families ${i / 6 + 1}: 256 px and 40 px`, rows, { file: `families-${i / 6 + 1}` });
    await new Promise((r) => setTimeout(r));
  }
}
async function oneFamily(fam) {
  const F = FAMILY[fam];
  const rows = [];
  if (F.object) {
    // every form, then every composition, backdrop and light mood the material allows
    const forms = F.forms || FORMS;
    for (let r = 0; r < forms.length; r += 8) rows.push({ items: forms.slice(r, r + 8).map((form, k) => { const n = NAMES[(r + k * 3) % NAMES.length]; return tile(song(n, r + k), 200, { family: fam, form }, `${form}  (${n})\n${shortPlan(planOf(song(n, r + k), { family: fam, form })).split('\n')[1]}`); }) });
    rows.push({ items: F.comps.map((comp, k) => tile(song(NAMES[(k * 5) % NAMES.length], 40 + k), 200, { family: fam, comp }, comp)) });
    rows.push({ items: F.backdrops.filter((b) => b !== 'floor').map((backdrop, k) => tile(song(NAMES[(k * 7 + 2) % NAMES.length], 60 + k), 200, { family: fam, backdrop, comp: F.comps[0] }, 'on ' + backdrop)) });
    rows.push({ items: ['soft', 'side', 'rim', 'sun', 'neon'].map((lightMood, k) => tile(song(NAMES[(k * 3 + 1) % NAMES.length], 70 + k), 200, { family: fam, lightMood, comp: F.comps[0] }, lightMood + ' light')) });
    rows.push({ items: (F.ground === 'any' ? [true, false] : [F.ground === 'light']).flatMap((light) => [0, 1, 2].map((k) => tile(song(NAMES[(k * 11 + 4) % NAMES.length], 80 + k), 200, { family: fam, light, comp: F.comps[0] }, light ? 'light ground' : 'dark ground'))) });
  } else {
    for (let r = 0; r < 4; r++) {
      const items = [];
      for (let k = 0; k < 6; k++) { const n = NAMES[(r * 6 + k) % NAMES.length]; items.push(tile(song(n, r), 256, { family: fam }, `${n}\n${shortPlan(planOf(song(n, r), { family: fam })).split('\n')[0]}`)); }
      rows.push({ items });
    }
    rows.push({ items: (F.comps || []).map((comp, k) => tile(song(NAMES[(k * 5) % NAMES.length], 40 + k), 200, { family: fam, comp }, comp)) });
  }
  const small = [];
  for (let k = 0; k < 24; k++) small.push(tile(song(NAMES[k % NAMES.length], Math.floor(k / NAMES.length)), 40, { family: fam }, ''));
  rows.push({ items: small });
  sheet(`Family: ${fam}`, rows, { file: `family-${fam}` });
  const big = [0, 1].map((k) => tile(song(NAMES[((q.get('k') | 0) + k * 13) % NAMES.length], k), 700, { family: fam }));
  sheet(`Family: ${fam} at 700 px`, [{ items: big }], { file: `family-${fam}-700` });
}
async function oneTexture(tex) {
  const fams = Object.keys(FAMILY);
  const rows = [];
  for (let r = 0; r < 3; r++) rows.push({ items: fams.slice(r * 8, r * 8 + 8).map((fam, k) => tile(song(NAMES[(r * 8 + k) % NAMES.length], 90 + k), 200, { family: fam, texture: tex }, `${fam} + ${tex}`)) });
  rows.push({ items: fams.slice(0, 16).map((fam, k) => tile(song(NAMES[k % NAMES.length], 90 + k), 40, { family: fam, texture: tex }, '')) });
  sheet(`Texture: ${tex}`, rows, { file: `texture-${tex}` });
  sheet(`Texture: ${tex} at 700 px`, [{ items: [tile(song(NAMES[3], 91), 700, { family: fams[0], texture: tex })] }], { file: `texture-${tex}-700` });
}
async function oneOptic(opt) {
  // every family through one optic (forced on, so it shows wherever it fits), then 40 px and 700 px
  const fams = Object.keys(FAMILY);
  const rows = [];
  for (let r = 0; r < 4; r++) rows.push({ items: fams.slice(r * 9, r * 9 + 9).map((fam, k) => tile(song(NAMES[(r * 9 + k) % NAMES.length], 70 + k), 200, { family: fam, optic: opt }, `${fam}${planOf(song(NAMES[(r * 9 + k) % NAMES.length], 70 + k), { family: fam, optic: opt }).optic === opt ? '' : ' (does not fit)'}`)) });
  rows.push({ items: fams.slice(0, 16).map((fam, k) => tile(song(NAMES[k % NAMES.length], 70 + k), 40, { family: fam, optic: opt }, '')) });
  sheet(`Optic: ${opt}`, rows, { file: `optic-${opt}` });
  sheet(`Optic: ${opt} at 700 px`, [{ items: [0, 1].map((k) => tile(song(NAMES[5 + k], 71 + k), 700, { family: fams[(q.get('k') | 0) + k * 7] || fams[0], optic: opt })) }], { file: `optic-${opt}-700` });
}
async function synthetic() {
  const rows = [];
  for (let r = 0; r < 6; r++) {
    const items = [];
    for (let k = 0; k < 10; k++) { const i = r * 10 + k, n = NAMES[i % NAMES.length]; items.push(tile(song(n, Math.floor(i / NAMES.length) + 1), 200, {}, `${n}\n${shortPlan(planOf(song(n, Math.floor(i / NAMES.length) + 1))).replace('\n', ' ')}`)); }
    rows.push({ items });
  }
  sheet('60 synthetic songs', rows, { file: 'synthetic' });
}
async function loadData() {
  if (!q.get('data')) return null;
  const songs = await (await fetch(q.get('data'))).json();
  const covers = q.get('covers') ? await (await fetch(q.get('covers'))).json() : {};
  return { songs, covers };
}
const realLabel = (s) => `${(s.artist || '').slice(0, 18)}: ${(s.title || '').slice(0, 22)}`;
function pickReal(songs, n, salt = 0) {
  // spread over the words: round robin over each song's top word, deterministic order by id
  const by = new Map();
  for (const s of [...songs].sort((a, b) => (a.id < b.id ? -1 : 1))) { const w = s.f.words[0]?.[0] || '-'; if (!by.has(w)) by.set(w, []); by.get(w).push(s); }
  const lists = [...by.values()], out = [];
  for (let i = salt; out.length < n && i < salt + 400; i++) for (const l of lists) { if (l[i % l.length] && !out.includes(l[i % l.length])) out.push(l[i % l.length]); if (out.length >= n) break; }
  return out;
}
async function before(data) {
  if (!q.get('before')) return log('before: no old engine given');
  const old = await import(q.get('before'));
  const list = data ? pickReal(data.songs.filter((s) => !s.covered), 12, 3) : NAMES.slice(0, 12).map((n) => ({ f: song(n, 9), title: n, artist: '' }));
  const rows = [];
  for (let r = 0; r < 2; r++) {
    const set = list.slice(r * 6, r * 6 + 6);
    rows.push({ label: 'before', items: set.map((s) => { const { inspire, feel, ...f } = s.f; const c = old.paint(f, 220); return { canvas: toCanvas(c.canvas), label: `${realLabel(s)}\n${c.style}` }; }) });
    rows.push({ label: 'after', items: set.map((s) => tile(s.f, 220, {}, `${s.f.words.slice(0, 2).map((w) => w[0]).join(', ')}\n${shortPlan(planOf(s.f)).replace('\n', ' ')}`)) });
  }
  sheet('Before and after: the same 12 songs', rows, { file: 'before-after' });
}
async function inspire(data) {
  if (!data) return log('inspire: no data');
  const list = pickReal(data.songs.filter((s) => !s.covered && s.f.inspire), 8, 1);
  const rows = list.map((s) => {
    const nb = s.near.map((n) => ({ canvas: scaled(fromRGB(data.covers[n.id]), 120), label: `sim ${n.sim}` }));
    const { inspire: _, ...plain } = s.f;
    return {
      items: [
        ...nb,
        { canvas: swatches(s.f.inspire, 60, 120), label: 'colours' },
        tile(s.f, 180, {}, `with their colours\n${shortPlan(planOf(s.f)).replace('\n', ' ')}`),
        tile(plain, 180, {}, 'without'),
      ],
    };
  });
  sheet('Colour from the real covers of the 3 nearest songs', rows, { file: 'inspire' });
}
async function real(data) {
  if (!data) return log('real: no data');
  const list = pickReal(data.songs.filter((s) => !s.covered), 48, 0);
  const rows = [];
  for (let r = 0; r < 6; r++) rows.push({ items: list.slice(r * 8, r * 8 + 8).map((s) => tile(s.f, 200, {}, `${realLabel(s)}\n${shortPlan(planOf(s.f)).replace('\n', ' ')}`)) });
  sheet('48 real songs (no artwork of their own)', rows, { file: 'real' });
  // and a wall at thumbnail size: 160 songs at 40 px
  const wall = pickReal(data.songs, 160, 5);
  const wr = [];
  for (let r = 0; r < 8; r++) wr.push({ items: wall.slice(r * 20, r * 20 + 20).map((s) => tile(s.f, 40, {}, '')) });
  sheet('160 real songs at 40 px', wr, { file: 'real-40', labels: false });
}
// A wide sample of the grammar: many songs at 96 px, no labels (the variety at a glance).
function sampleSongs(data, n) {
  const out = data ? pickReal(data.songs.filter((s) => !s.covered), Math.min(n, 300), 7).map((s) => s.f) : [];
  for (let k = 0; out.length < n; k++) out.push(song(NAMES[k % NAMES.length], 200 + Math.floor(k / NAMES.length)));
  return out;
}
async function sample(data) {
  const list = sampleSongs(data, 400);
  for (let part = 0; part < 2; part++) {
    const rows = [];
    const idx = q.has('idx');
    for (let r = 0; r < 10; r++) rows.push({ items: list.slice(part * 200 + r * 20, part * 200 + r * 20 + 20).map((f, k) => tile(f, 96, {}, idx ? String(part * 200 + r * 20 + k) : '')) });
    sheet(`400 covers at 96 px (${part + 1} of 2)`, rows, { file: `sample-400-${part + 1}`, labels: idx });
    await new Promise((r) => setTimeout(r));
  }
}
// 48 close ups at 512 px: one song per distinct look, the first that reaches it (or pick=i,j,... into the sample).
// The favourites (December 2026): the curated sheets lean on these.
const LIKED = ['origami', 'painting', 'blocks', 'risegrid', 'pixelscape', 'pixel', 'galaxy', 'milkyway'].filter((f) => FAMILY[f]);
async function curated(data) {
  const list = sampleSongs(data, 1200);
  let chosen = [];
  if (q.get('pick')) chosen = q.get('pick').split(',').map((i) => list[+i]).filter(Boolean).map((f) => [f, {}]);
  else {
    // half from the liked families (each forced on songs that suit it), half the best spread of the rest
    LIKED.forEach((fam) => { for (let k = 0; k < 3; k++) chosen.push([suited(fam, k), { family: fam }]); });
    const seen = new Set(LIKED);
    list.forEach((f, i) => { const P = planOf(f); const k = P.form ? P.family + '/' + P.form : P.family; if (chosen.length < 48 && (!seen.has(P.family) || (!seen.has(k) && i % 3 === 0))) { seen.add(P.family); seen.add(k); chosen.push([f, {}]); } });
  }
  chosen = chosen.slice(0, 48);
  for (let part = 0; part < 4; part++) {
    const rows = [];
    for (let r = 0; r < 3; r++) rows.push({ items: chosen.slice(part * 12 + r * 4, part * 12 + r * 4 + 4).map(([f, o]) => tile(f, 512, o, shortPlan(planOf(f, o)).replace('\n', ' '))) });
    sheet(`48 close ups at 512 px (${part + 1} of 4)`, rows, { file: `curated-512-${part + 1}` });
    await new Promise((r) => setTimeout(r));
  }
}
async function liked(data) {
  // the favourite families, six songs each, then twenty songs as the engine picks for them
  const rows = LIKED.map((fam) => ({ label: fam, items: [0, 1, 2, 3, 4, 5].map((k) => tile(suited(fam, k), 220, { family: fam }, shortPlan(planOf(suited(fam, k), { family: fam })).split('\n')[0])) }));
  sheet('Liked families', rows, { file: 'liked' });
  const list = sampleSongs(data, 400);
  const pick = Array.from({ length: 20 }, (_, k) => list[(k * 97 + 13) % list.length]);
  sheet('Twenty songs as drawn', [0, 1].map((r) => ({ items: pick.slice(r * 10, r * 10 + 10).map((f) => tile(f, 220)) })), { file: 'random-20' });
}
async function listed(data) {
  const list = sampleSongs(data, 400), ids = (q.get('ids') || '').split(',').filter(Boolean).map(Number), size = +(q.get('size') || 200);
  const rows = [];
  for (let r = 0; r < ids.length; r += 10) rows.push({ items: ids.slice(r, r + 10).map((i) => tile(list[i], size, {}, `#${i} ${shortPlan(planOf(list[i])).replace('\n', ' ')}`)) });
  sheet(q.get('title') || 'Listed covers', rows, { file: q.get('file') || 'listed' });
}
async function timing() {
  const fams = Object.keys(FAMILY);
  const w = new Worker(new URL('./art-timing-worker.js', import.meta.url), { type: 'module' });
  const res = await new Promise((r) => { w.onmessage = (e) => r(e.data); w.postMessage({ fams, songs: fams.map((f) => suited(f, 0)) }); });
  w.terminate();
  window.TIMING = res;
  const pre = document.createElement('pre');
  pre.textContent = res.map((x) => `${x.fam.padEnd(10)} 256: ${x.t256.toFixed(1)} ms   700: ${x.t700.toFixed(1)} ms   40: ${x.t40.toFixed(1)} ms`).join('\n');
  document.body.append(pre);
  log(pre.textContent);
}

const want = new Set((q.get('sections') || 'families,synthetic,before,inspire,real,sample,curated,timing').split(','));
(async () => {
  try {
    if (q.get('family')) await oneFamily(q.get('family'));
    else if (q.get('texture')) await oneTexture(q.get('texture'));
    else if (q.get('optic')) await oneOptic(q.get('optic'));
    else {
      const data = await loadData();
      if (want.has('families')) await families();
      if (want.has('synthetic')) await synthetic();
      if (want.has('before')) await before(data);
      if (want.has('inspire')) await inspire(data);
      if (want.has('real')) await real(data);
      if (want.has('sample')) await sample(data);
      if (want.has('list')) await listed(data);
      if (want.has('curated')) await curated(data);
      if (want.has('liked')) await liked(data);
      if (want.has('timing')) await timing();
    }
  } catch (err) { log('ERROR ' + (err.stack || err)); }
  window.DONE = true;
})();
