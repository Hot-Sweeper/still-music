// Inputs are the same centred, unit-length CLAP + Gemma vectors as Radio.
// One vote per song. Repeats saturate, a single accidental skip is neutral.
export function vote(plays, skips, liked) {
  return (liked ? 2 : 0) + Math.min(2, Math.log2(1 + plays) * .6)
    - Math.min(3, Math.log2(Math.max(1, skips))) * skips / Math.max(1, plays + skips);
}

// Pick distinct, strongly supported recordings in the centred audio space.
// A second sound can matter even if it is opposite the listener's average.
// Bound the per-candidate work on phones and never use a display label.
function cosine(a, b) {
  let total = 0;
  for (let i = 0; i < a.length; i++) total += a[i] * b[i];
  return total;
}
function references(votes, limit) {
  const chosen = [];
  for (const vote of votes.sort((a,b) => b.strength - a.strength || (a.id < b.id ? -1 : a.id > b.id ? 1 : 0))) {
    if (cosine(vote.v, vote.v) < .5 || chosen.some(x => cosine(x.v, vote.v) > .65)) continue;
    chosen.push(vote);
    if (chosen.length === limit) break;
  }
  return chosen;
}
function closest(v, refs) {
  let best = 0;
  for (const x of refs) best = Math.max(best, cosine(v, x.v) * Math.min(1, x.strength / 2));
  return best;
}

/* An artist counts with every song of theirs you like or play, more with more of them
   (December 2026: "the more songs I listen by the artist, the better"): the sum of their
   songs' votes plus `interest` (opening the artist's page, shared by every device), eased so
   one liked song is a nudge and a body of them a clear lean, never more than .12. */
export const artistLean = (sum) => .12 * Math.tanh(sum / 4);
/** The people on a song ("KHAOS, vultury", "A feat. B"), lower case: each one counts for the song. */
export const artistNames = (artist) => String(artist || '').toLowerCase().split(/\s*(?:,|;|&|\bfeat\.?|\bft\.)\s*/).map(n => n.trim()).filter(Boolean);
export function recommend(rows, { interest } = {}) {
  const size = rows.find(t => t.v?.length)?.v.length;
  const sum = new Float64Array(size || 0), artists = new Map();
  const liked = [], skipped = [];
  let positives = 0;
  for (const { id, v, artist, weight } of rows) {
    if (!weight || !v || v.length !== size) continue;
    if (weight > 0) positives++;
    if (Math.abs(weight) >= 1) (weight > 0 ? liked : skipped).push({ id, v, strength: Math.abs(weight) });
    for (let i = 0; i < size; i++) sum[i] += weight * v[i];
    for (const n of artistNames(artist)) artists.set(n, (artists.get(n) || 0) + weight);
  }
  const norm = Math.sqrt(sum.reduce((s, x) => s + x*x, 0));
  const seeds = references(liked, 8), avoid = references(skipped, 4);
  if (!positives || (seeds.length < 2 && !(norm > 1e-8))) return { scores: [], picks: [] };
  const scores = [], pool = [];
  for (const { id, artist, v, fresh } of rows) {
    if (!v || v.length !== size) continue;
    let dot = 0;
    for (let i = 0; i < size; i++) dot += sum[i] * v[i];
    const overall = norm > 1e-8 ? dot / norm : 0;
    let similarity = overall;
    if (seeds.length >= 2) {
      const match = closest(v, seeds), miss = closest(v, avoid);
      // A poor global fit alone cannot disqualify a close neighbour.
      if (match > .25) similarity = Math.max(overall, .75 * match + .25 * overall - .7 * miss);
    }
    let lean = 0;
    for (const n of artistNames(artist)) { const a = artistLean((artists.get(n) || 0) + (interest?.get(n) || 0)); if (Math.abs(a) > Math.abs(lean)) lean = a; }
    const score = similarity + lean;
    if (!Number.isFinite(score)) continue;
    scores.push([id, score]);
    if (fresh && similarity > .02) pool.push({ id, artist, score });
  }
  const counts = new Map(), picks = [];
  for (const { id, artist } of pool.sort((a,b) => b.score - a.score)) {
    const n = counts.get(artist) || 0;
    if (artist && n >= 2) continue;
    counts.set(artist, n + 1);
    picks.push(id);
    if (picks.length === 12) break;
  }
  return { scores, picks };
}
