import { unpackVec } from './home.js';
import { listeningProfile } from './listening-profile.js';
import { vote } from './recommend.js';
import { combine, contribution, rowsOf, sharedProfile, summary, weightOf } from './shared-profile.js';

const HOUR = 3600000;
const enc = encodeURIComponent;

// The device owns the history. Home already has its own audio vectors.
// Exploring asks the chosen music sources for artist names
// only (never votes, titles or vectors), at most once an hour, and saves nothing.
export function forYou({ store, home, mixJob, tracks, taste, changed, kept = () => false,
  context = () => new Set(), vibes = () => [], discovery = () => import('./discovery.js'),
  device = () => ({ id: '', name: '' }), words = {}, sounds = () => [] }) {
  const prefs = store.get('recommendations', {});
  const found = store.get('recommendations-found', null);
  let timer, generation = 0, lookups = 0, lastLookup = Number(found?.at) || 0;
  const state = {
    enabled: prefs?.enabled === true, remote: prefs?.remote === true, explore: prefs?.explore === true,
    scores: new Map(), picks: [], releases: [], suggestions: [], unavailable: false,
  };
  const profile = listeningProfile(store, () => state.enabled);
  // One profile per home: other devices' plays, saves and learning join this device's (docs/profile-sync.md).
  const shared = sharedProfile({ store, home, device, enabled: () => state.enabled,
    rows: () => rowsOf(votes().list), artists: () => profile.artists(), needsWords: words.needed, acceptWords: words.accept,
    changed(moved) {
      if (moved) recompute();
      else changed();
    } });
  if (state.explore && state.enabled) {
    state.releases = Array.isArray(found?.releases) ? found.releases : [];
    state.suggestions = Array.isArray(found?.suggestions) ? found.suggestions : [];
  }
  /** Turns a choice on or off. Gives back its Undo: the choices as they were, and what was learned. */
  function configure(key, on) {
    const before = { enabled: state.enabled, remote: state.remote, explore: state.explore };
    let learned;
    state[key] = on;
    const was = store.get('recommendations', {})?.enabled === true;
    if (!state.enabled) {
      state.remote = state.explore = false;
      learned = profile.clear();
      // This device's contribution leaves home too. Likes and play counts stay.
      if (was) shared.clear(true);
    }
    const { enabled, remote, explore } = state;
    store.set('recommendations', { enabled, remote, explore });
    state.scores.clear();
    state.picks = [];
    state.releases = [];
    state.suggestions = [];
    state.unavailable = false;
    store.set('recommendations-found', null);
    lastLookup = 0;
    lookups++;
    refresh();
    return () => {
      Object.assign(state, before);
      store.set('recommendations', before);
      if (state.enabled) learned?.();
      refresh();
    };
  }
  /** Something was played, saved, liked or skipped here: rank again, and tell home a moment later. */
  function refresh() {
    recompute();
    if (state.enabled) shared.soon();
  }
  function recompute() {
    clearTimeout(timer);
    const ticket = ++generation;
    if (state.enabled) timer = setTimeout(() => compute(ticket), 800);
  }
  /**
   * Every song's vote: this device's plays, skips and recent saves with what the
   * listening profile and the plugins' saves add (`local`), plus the other devices'
   * sums from home (`total`). Previews and archived songs never count.
   */
  function votes() {
    const tags = new Map();
    for (const mix of vibes()) for (const t of mix.tracks || []) tags.set(t.id, mix.id);
    const model = profile.model(id => tags.get(id));
    const library = tracks().filter(t => !t.preview && !t.web), saved = context(library);
    const saves = state.enabled ? profile.saves() : new Map();
    const list = library.map(t => {
      const { plays, skips, liked, last } = taste(t);
      // Only the bounded profile knows which skips were out of place.
      const learned = model.weight(t.id, vote(plays, 0, liked));
      // A save elsewhere is weaker than a like. It never undoes negative feedback.
      const mine = saved.has(t.id) && !skips && learned >= 0 ? Math.min(4, learned + .6) : learned;
      const local = contribution({ plays, skips, saves: saves.get(t.id) || 0, liked, learned: mine, deferred: model.deferred(t.id) });
      const other = shared.others.get(t.id);
      const total = combine(local, other);
      const weight = other ? weightOf(total, liked) : mine;
      return { id: t.id, last, weight, liked, local, total, fresh: !liked && !total.noticed && weight === 0,
        artist: (t.artist || '').trim().toLowerCase(), name: (t.artist || '').trim(), clap: t.clap, eg: t.eg };
    });
    return { model, list };
  }
  /** Interest in each artist from opening them, this device's and the others' (home's sum). */
  function interest() {
    const out = new Map();
    for (const [key, x] of profile.artists()) out.set(key, x);
    for (const [key, a] of shared.artists) out.set(key, (out.get(key) || 0) + a.interest);
    return out;
  }
  // "Less like this" for an artist holds on every device for 30 days, wherever it was said.
  const downrankedHere = profile.downranked;
  profile.downranked = artist => {
    if (downrankedHere(artist)) return true;
    const a = state.enabled && shared.artists.get(artist?.trim().toLowerCase());
    return !!a?.less && Date.now() - a.less < 30 * 24 * HOUR;
  };
  /** Your profile, from the same votes the rankers get. */
  function overview() {
    const byId = new Map(tracks().map(t => [t.id, t]));
    return summary(votes().list, { artist: id => byId.get(id)?.artist, vibes: id => sounds(byId.get(id)) });
  }
  function rank(rows, candidates = []) {
    if (state.remote) {
      const signals = rows.map(t => [t.id, t.weight, t.fresh]);
      const body = { signals, artists: [...interest()] };
      if (candidates.length) body.candidates = candidates.map(t => [t.clap, t.eg]);
      return home.call('/api/recommend', { method: 'POST', body, timeout: 30000 });
    }
    if (candidates.length) {
      rows = rows.map(t => ({ ...t, fresh: false }));
      candidates.forEach((t, i) => {
        try {
          const clap = unpackVec(t.clap), eg = unpackVec(t.eg);
          if (clap.length === 512 && eg.length === 768 && clap.every(Number.isFinite) && eg.every(Number.isFinite))
            rows.push({ id: 'preview:' + i, clap, eg, weight: 0, fresh: true });
        } catch { /* Skip malformed source data. */ }
      });
    }
    return mixJob({ type: 'recommend', rows, interest: [...interest()] });
  }
  async function compute(ticket) {
    const { model, list: rows } = votes();
    let result;
    try {
      result = await rank(rows);
    } catch { /* Leave the library usable when home is away. */ }
    if (ticket !== generation) return;
    state.unavailable = !Array.isArray(result?.scores);
    state.scores = new Map(result?.scores || []);
    state.picks = model.adjust(rows, state.scores, result?.picks || []);
    changed();
    // Nothing liked or played yet: keep the hour for when there is something to go on.
    if (!state.explore || !home.connected || Date.now() - lastLookup < HOUR || !rows.some(t => t.weight > 0)) return;
    lastLookup = Date.now();
    // A new vote does not cancel a lookup under way; changing the settings does.
    const turn = lookups, active = () => turn === lookups && state.enabled && state.explore;
    let next = null;
    try { next = await explore(rows, active); } catch { /* Sources away: try again next hour. */ }
    if (!active() || !next) return;
    const fresh = list => (Array.isArray(list) ? list : []).filter(x => x?.id && !x.have && !kept(x));
    state.releases = fresh(next.releases);
    state.suggestions = fresh(next.suggestions);
    store.set('recommendations-found', { at: lastLookup, releases: state.releases, suggestions: state.suggestions });
    changed();
  }
  async function explore(rows, active) {
    const voted = rows.filter(t => t.weight);
    if (state.remote) {
      // Every song, as for ranking, so the home centres its vectors the same way.
      return home.call('/api/discover', { method: 'POST', timeout: 90000,
        body: { signals: rows.map(t => [t.id, t.weight, t.fresh]) } });
    }
    const { discover } = await discovery();
    // Background lookups never warm previews on the home.
    return discover({
      rows: voted.map(t => ({ artist: t.name, weight: t.weight })), kept, active,
      artist: name => home.call(`/api/web/artist?name=${enc(name)}`).then(r => r?.artist),
      album: rel => home.call(`/api/web/album?${rel.id ? `id=${enc(rel.id)}` : `title=${enc(rel.title || '')}&artist=${enc(rel.artist || '')}`}`
        + `${rel.source ? `&source=${enc(rel.source)}` : ''}&background=1`).then(r => r?.album),
      search: q => home.call(`/api/web/search?q=${enc(q)}&background=1`).then(r => r?.songs || []),
      async rank(songs) {
        const ranked = await rank(rows, songs);
        return (ranked?.picks || []).filter(id => /^preview:\d+$/.test(id)).map(id => songs[Number(id.slice(8))]).filter(Boolean);
      },
    });
  }
  return Object.assign(state, { configure, refresh, profile, shared, overview });
}
