// The kit pin without the ecosystem (a checkout elsewhere): every file in app/vendor/still must
// match its sha256 in KIT.json, and nothing else may sit there (still-ecosystem/kit/sync.mjs check).
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';

const app = path.resolve(process.argv[2] || '.');
const web = path.join(app, JSON.parse(fs.readFileSync(path.join(app, 'still-app.json'), 'utf8')).kits.web);
const kit = JSON.parse(fs.readFileSync(path.join(web, 'KIT.json'), 'utf8'));
const walk = (dir) => fs.readdirSync(dir, { withFileTypes: true }).flatMap((d) => (d.isDirectory() ? walk(path.join(dir, d.name)) : [path.relative(web, path.join(dir, d.name)).split(path.sep).join('/')]));
const lines = [];
for (const [f, want] of Object.entries(kit.files)) {
  const file = path.join(web, f);
  if (!fs.existsSync(file)) lines.push(`${f} is missing from the kit copy`);
  else if (crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex') !== want) lines.push(`${f} was edited in the app: change it in still-ecosystem/ui and sync instead`);
}
for (const f of walk(web)) if (f !== 'KIT.json' && !(f in kit.files)) lines.push(`${f} is not part of the kit`);
for (const l of lines) console.error(l);
process.exit(lines.length ? 1 : 0);
