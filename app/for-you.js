import { unpackVec } from './home.js';
import { listeningProfile } from './listening-profile.js';
import { mergeFound } from './discovery.js';
import { songsSeen } from './match.js';
import { vote } from './recommend.js';
import { combine, contribution, rowsOf, sharedProfile, summary, weightOf } from './shared-profile.js';

const HOUR = 3600000, EVERY = 4 * HOUR, ASK = 10 * 60000;
const enc = encodeURIComponent;

// The device owns the history. Home already has its own audio vectors.
// Exploring asks the chosen music sources for artist names
// only (never votes, titles or vectors), every few hours, and saves nothing.
// The home looks for them by itself, or the computer chosen in Settings does and tells
// the home (server/suggestions.mjs): either way every device shows the same full row.
export function forYou({ store, home, mixJob, tracks, taste, changed, kept = () => false,
  context = () => new Set(), vibes = () => [], discovery = () => import('./discovery.js'),
  device = () => ({ id: '', name: '' }), finds = false, words = {}, sounds = () => [] }) {
  const prefs = store.get('recommendations', {});
  const found = store.get('recommendations-found', null);
  let timer, again, generation = 0, lookups = 0, lastLookup = Number(found?.at) || 0, lastAsk = 0, looking = null;
  const state = {
    enabled: prefs?.enabled === true, remote: prefs?.remote === true, explore: prefs?.explore === true,
    scores: new Map(), picks: [], releases: [], suggestions: [], unavailable: false,
    // Who looks for new songs: 'home' or a computer's id; '' while the home is one that does not do this yet.
    finder: '', finders: [],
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
    const wanted = state.enabled && state.explore;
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
    lastLookup = lastAsk = 0;
    lookups++;
    // The home stops looking when no device wants it.
    if (wanted && !(state.enabled && state.explore)) noMore();
    refresh();
    return () => {
      Object.assign(state, before);
      store.set('recommendations', before);
      lastAsk = 0;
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
      return { id: t.id, title: t.title, last, weight, liked, local, total, fresh: !liked && !total.noticed && weight === 0,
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
    await news(rows);
  }
  /** The library's songs in any version: none of them is new. One answer per state of the library. */
  let mine = { list: null };
  function known(song) {
    const list = tracks();
    if (mine.list !== list || mine.n !== list.length) mine = { list, n: list.length, seen: songsSeen(list.filter(t => !t.preview && !t.web)) };
    return mine.seen.has(song);
  }
  function show(next, old) {
    const { releases, suggestions } = mergeFound(next, old, { gone: x => !!kept(x) || known(x) });
    const moved = JSON.stringify([releases, suggestions]) !== JSON.stringify([state.releases, state.suggestions]);
    Object.assign(state, { releases, suggestions });
    store.set('recommendations-found', { at: lastLookup, releases, suggestions });
    return moved;
  }
  /** What the home has ready; null from one that is away or does not look by itself yet. */
  async function ask(body) {
    const { id, name } = device();
    if (!id) return null;
    const r = await (body ? home.call('/api/suggestions', { method: 'POST', body: { device: id, ...body }, timeout: 15000 })
      : home.call(`/api/suggestions?device=${enc(id)}&name=${enc(name || '')}${finds ? '&finds=1' : ''}`)).catch(err => {
      // An older home has no such page. One that is away says nothing about who looks.
      if (err?.status === 404 && !body) Object.assign(state, { finder: '', finders: [] });
      return null;
    });
    return r?.v ? r : null;
  }
  function noMore() {
    Object.assign(state, { finder: '', finders: [] });
    const { id } = device();
    if (id && home.connected) home.call('/api/suggestions?device=' + enc(id), { method: 'DELETE' })?.catch?.(() => {});
  }
  function heard(r) {
    const moved = state.finder !== r.finder || JSON.stringify(state.finders) !== JSON.stringify(r.finders);
    Object.assign(state, { finder: r.finder, finders: Array.isArray(r.finders) ? r.finders : [] });
    // The home is at it: its answer comes over the live line, or is asked for once more.
    clearTimeout(again);
    if (r.looking) again = setTimeout(() => pull(), 30000);
    return moved;
  }
  /** New songs to show: from the home when it looks (or has another computer look), else looked for here. */
  function news(rows, force = false) {
    // One at a time; one begun before the settings changed ends on its own, and this one follows it.
    if (looking && looking.turn !== lookups) { const next = () => news(rows, force); return looking.then(next, next); }
    if (!looking) {
      const run = lookForNews(rows, force).finally(() => { if (looking === run) looking = null; });
      looking = Object.assign(run, { turn: lookups });
    }
    return looking;
  }
  async function lookForNews(rows, force) {
    if (!state.explore || !home.connected) return;
    // A new vote does not cancel a lookup under way; changing the settings does.
    const turn = lookups, active = () => turn === lookups && state.enabled && state.explore;
    let since = lastLookup;
    if (force || !lastAsk || Date.now() - lastAsk >= ASK) {
      const r = await ask();
      if (!active()) return;
      lastAsk = Date.now();
      if (r) {
        const moved = heard(r);
        if (r.at) since = Math.max(since, r.at);
        if ((r.at && show(r)) || moved) changed();
      }
    }
    if (state.finder && state.finder !== device().id) return;
    // Nothing liked or played yet: keep the turn for when there is something to go on.
    if (Date.now() - since < EVERY || !rows.some(t => t.weight > 0)) return;
    lastLookup = Date.now();
    let next = null;
    try { next = await explore(rows, active); } catch { /* Sources away: try again later. */ }
    if (!active()) return;
    // No source answered: again in half an hour, with the row as it was.
    if (!next?.releases?.length && !next?.suggestions?.length) { lastLookup -= EVERY - HOUR / 2; return; }
    show(next, state);
    changed();
    if (state.finder) await ask({ found: { releases: state.releases, suggestions: state.suggestions } });
  }
  /** Said on the live line, or now and then: is there anything new? */
  function pull() {
    if (state.enabled && state.explore && home.connected) return news(votes().list, true).catch(() => {});
  }
  /** Who looks from now on: 'home', or a computer that has said it can. */
  let choosing = 0;
  async function choose(finder) {
    const before = state.finder, mine = ++choosing;
    state.finder = finder;
    changed();
    const r = await ask({ finder });
    // A later choice made meanwhile is the one that counts.
    if (mine !== choosing) return !!r;
    if (r) heard(r);
    else state.finder = before;
    changed();
    if (r && finder === device().id) pull();
    return !!r;
  }
  // Left open for days, this computer still looks in time and still shows what others found.
  setInterval(() => { if (Date.now() - lastAsk >= HOUR / 2) pull(); }, ASK)?.unref?.();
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
      rows: voted.map(t => ({ artist: t.name, weight: t.weight })), kept, known, active,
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
  return Object.assign(state, { configure, refresh, profile, shared, overview, known, pull, choose });
}
