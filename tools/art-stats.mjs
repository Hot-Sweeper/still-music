// Variety and reach of the cover grammar, from plans only (no drawing): node tools/art-stats.mjs [real.json]
//   real.json: [{ id, f: features }] (a library's feature records). Without it, synthetic songs only.
// Prints: family shares over the library (the variety guard: none should pass about 10 %), how many
// distinct combinations the plans reach, and the grammar's size.
import fs from 'fs';
import { planOf } from '../app/soundart.js';
import { FAMILY, TEXTURES } from '../app/art/registry.js';
import { FORMS } from '../app/art/forms.js';
import { BLOCK } from '../app/art/index.js';

const pct = (n, d) => ((100 * n) / d).toFixed(1).padStart(5) + ' %';
function shares(plans, key) {
  const m = new Map();
  for (const p of plans) { const k = key(p); m.set(k, (m.get(k) || 0) + 1); }
  return [...m].sort((a, b) => b[1] - a[1]);
}
const look = (p) => (p.form ? `${p.family}/${p.form}` : p.family);
const combo = (p) => [look(p), p.backdrop || '-', p.lightInfo?.mood || '-', p.comp.kind, p.optic || '-', p.texture || '-', p.light ? 'L' : 'D'].join(' ');

// Synthetic: random vibes around archetypes, many seeds.
const { ARCHETYPES } = await import('./art-archetypes.mjs');
const synth = [];
let i = 0;
for (const [name, a] of Object.entries(ARCHETYPES)) for (let k = 0; k < 160; k++) {
  const jit = (x, s) => Math.max(0, Math.min(1, x + (((i * 7919 + k * 104729) % 1000) / 1000 - 0.5) * s));
  synth.push({ seed: `syn:${name}:${k}`, words: a.words.map(([w, s], j) => [w, s * (0.7 + 0.6 * (((k * 31 + j * 17) % 100) / 100))]), energy: jit(a.energy, 0.3), feel: { ...a.feel, punch: a.feel.punch * (0.7 + 0.6 * (((k * 13) % 100) / 100)) } });
  i++;
}
const real = process.argv[2] ? JSON.parse(fs.readFileSync(process.argv[2])) : [];
const realPlans = real.map((s) => planOf(s.f));
const synthPlans = synth.map((f) => planOf(f));

const report = (title, plans) => {
  if (!plans.length) return;
  console.log(`\n${title}: ${plans.length} songs`);
  const fam = shares(plans, (p) => p.family);
  console.log('families', fam.length, ' top:', fam.slice(0, 8).map(([k, n]) => `${k} ${pct(n, plans.length).trim()}`).join(', '));
  console.log('  least:', fam.slice(-5).map(([k, n]) => `${k} ${pct(n, plans.length).trim()}`).join(', '));
  const looks = shares(plans, look);
  console.log('base looks (family or material/form)', looks.length, ' top:', looks.slice(0, 5).map(([k, n]) => `${k} ${pct(n, plans.length).trim()}`).join(', '));
  console.log('full combinations (look, backdrop, light, composition, optic, texture, ground)', shares(plans, combo).length);
  console.log('textured', pct(plans.filter((p) => p.texture).length, plans.length), ' compositions:', shares(plans, (p) => p.comp.kind).map(([k, n]) => `${k} ${pct(n, plans.length).trim()}`).join(', '));
  console.log('optics', pct(plans.filter((p) => p.optic).length, plans.length), ':', shares(plans, (p) => p.optic || 'none').map(([k, n]) => `${k} ${pct(n, plans.length).trim()}`).join(', '));
  console.log('palettes:', shares(plans, (p) => p.pal.name).slice(0, 8).map(([k, n]) => `${k} ${pct(n, plans.length).trim()}`).join(', '), ' light grounds', pct(plans.filter((p) => p.light).length, plans.length));
};
report('Real library', realPlans);
report('Synthetic songs', synthPlans);
const all = [...realPlans, ...synthPlans];
const reached = new Set(all.map(look));
console.log(`\nReached base looks overall: ${reached.size}; full combinations reached: ${new Set(all.map(combo)).size}`);

// The grammar's size: what the tables and restrictions allow (whether or not a song asked for it yet).
let looks = 0, layouts = 0;
for (const [name, F] of Object.entries(FAMILY)) {
  if (F.object) {
    const forms = (F.forms || FORMS).filter((f) => !BLOCK.has(`${name}+${f}`));
    looks += forms.length;
    layouts += forms.length * (F.backdrops || []).filter((b) => b !== 'floor').length * 5 * F.comps.length;
  } else { looks += 1; layouts += F.comps.length; }
}
const tex = Object.keys(TEXTURES).length;
const { OPTICS } = await import('../app/art/optics/index.js');
const opt = Object.keys(OPTICS).length;
console.log(`Grammar: ${Object.keys(FAMILY).length} families, ${looks} base looks, ${layouts} look x backdrop x light x composition layouts, ${opt} optics (${layouts * (opt + 1)} layouts with or without an optic), ${tex} textures.`);

// The lone object guard: no object cover may sit as one form in the middle of a ground, and none may
// use the soft backdrops it used to float on. Checked over every plan above plus 4000 extra seeds.
const { OBJECT_COMPS } = await import('../app/art/objects.js');
const extra = Array.from({ length: 4000 }, (_, k) => planOf({ seed: `guard:${k}`, words: [], energy: ((k * 37) % 100) / 100 }));
const lone = [...all, ...extra].filter((p) => FAMILY[p.family].object && (!OBJECT_COMPS.includes(p.comp.kind) || ['mesh', 'studio', 'split', 'floor', 'rays'].includes(p.backdrop)));
console.log(`Lone object guard: ${lone.length} of ${all.length + extra.length} plans break it${lone.length ? ': ' + lone.slice(0, 5).map((p) => `${p.family}/${p.form}/${p.comp.kind}/${p.backdrop}`).join(', ') : ''}.`);
