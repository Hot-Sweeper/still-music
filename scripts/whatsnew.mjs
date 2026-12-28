// release/whatsnew.json, what the apps and the home read, made from whatsnew/<version>/notes.json.
// Each entry carries its own German ({ title, line, de: { title, line } }): that is where the apps look
// for it. Up to 0.9.30 the German stood at the top of the file, and German phones showed English.
//   node scripts/whatsnew.mjs          write it
//   node scripts/whatsnew.mjs --check  fail when it is not what the notes say
import fs from 'node:fs';

const read = (f) => fs.readFileSync(new URL(`../${f}`, import.meta.url), 'utf8');
const { version } = JSON.parse(read('still-app.json'));
const { date, en, de } = JSON.parse(read(`whatsnew/${version}/notes.json`));
const out = { version, date, summary: en.summary, de: { summary: de.summary } };
for (const group of ['new', 'changed', 'removed']) {
  const [ours, theirs] = [en[group] || [], de[group] || []];
  if (ours.length !== theirs.length) throw new Error(`whatsnew/${version}: "${group}" has ${ours.length} entries in English and ${theirs.length} in German`);
  out[group] = ours.map((item, i) => {
    const { media, ...words } = theirs[i];
    return { ...item, de: words };
  });
}
const text = `${JSON.stringify(out, null, 2)}\n`;
if (!process.argv.includes('--check')) fs.writeFileSync(new URL('../release/whatsnew.json', import.meta.url), text);
else if (read('release/whatsnew.json') !== text) {
  console.error("What's new: release/whatsnew.json is stale: run node scripts/whatsnew.mjs");
  process.exit(1);
}
