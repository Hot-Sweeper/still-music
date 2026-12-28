// Android's system notification glyphs use the same path as the synced web kit.
import fs from 'node:fs';
import { fileURLToPath } from 'node:url';
import { ICONS } from '../app/vendor/still/icons/still-icons.js';

const check = process.argv.includes('--check');
for (const name of ['gem', 'gem-filled', 'download']) {
  const file = fileURLToPath(new URL(`../android/app/src/main/res/drawable/ic_${name.replaceAll('-', '_')}.xml`, import.meta.url));
  const original = fs.readFileSync(file, 'utf8');
  const next = original.replace(/android:pathData="[^"]*"/, `android:pathData="${ICONS[name].d}"`);
  if (check && next !== original) throw new Error(`${file}: notification path differs from the shared glyph; run scripts/sync-kit.sh`);
  if (!check && next !== original) fs.writeFileSync(file, next);
}
