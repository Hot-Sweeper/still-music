// The rules of Base, the layout people know from other music apps (DESIGN.md, Base). Pure: app.js draws with them.
import { searchable, lookThrough } from './match.js';

/** When a song came in, as a list says it: "today", "3 days ago", and after four weeks the date. */
// One answer per day and language: a list of 3,000 songs asked a new formatter for every row (December 2026).
const ADDED = new Map();
export function addedOn(at, lang, now = Date.now()) {
  if (!at) return '';
  const day = (t) => new Date(t).setHours(0, 0, 0, 0);
  const today = day(now), on = day(at), key = `${lang}|${today}|${on}`;
  let said = ADDED.get(key);
  if (said === undefined) {
    const days = Math.round((today - on) / 864e5);
    said = days >= 0 && days < 28 ? new Intl.RelativeTimeFormat(lang, { numeric: 'auto' }).format(-days, 'day')
      : new Date(at).toLocaleDateString(lang, { day: 'numeric', month: 'short', year: 'numeric' });
    if (ADDED.size > 5000) ADDED.clear();
    ADDED.set(key, said);
  }
  return said;
}

/** The rows a list's own search leaves, in the list's order, each with its place in the whole list (`at`).
    `say(row)`: what a row is found by. */
export function within(rows, q, say) {
  if (!q.trim()) return rows;
  return lookThrough(searchable(rows.map((r, at) => ({ ...r, at })), say), q).sort((a, b) => a.at - b.at);
}

/** The one thing a search most likely meant: { kind, x }, or null. `kinds`: [kind, searchable(...)] in the order that
    decides between equals. A name that is what was typed beats one that starts with it, and that beats any other match. */
export function topOf(q, kinds) {
  const typed = searchable([q.trim()], (s) => [s])[0].name;
  let best = null;
  for (const [kind, texts] of kinds) {
    const x = lookThrough(texts, q)[0];
    if (!x) continue;
    // lookThrough puts names that start with the first word on top, but not the exact one before its longer kin.
    const same = texts.find((t) => t.name === typed);
    const name = texts.find((t) => t.x === x).name;
    const rank = same ? 2 : name.startsWith(typed) ? 1 : 0;
    if (!best || rank > best.rank) best = { kind, x: same?.x ?? x, rank };
  }
  return best && { kind: best.kind, x: best.x };
}
