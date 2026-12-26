// Bring your music over (#/bring): paste a Spotify profile link, see its playlists, pick the ones to keep.
// A pile of copied songs (Liked songs, which Spotify shows to nobody) joins them as one more thing to pick.
// Reading is server/links.mjs, at home or, without one, in the desktop app (DESK.bringLook, bringRead);
// nothing is signed in to. With a home the playlists are made there (server/imports.mjs) and their songs come
// in the background; without one they are made here and their missing songs show as missing.
import { words } from './words.js';

const LINK = /(?:open|play)\.spotify\.com\/|music\.apple\.com\/|spotify:(?:user|playlist|album|track):/i;
/** Does this text hold something to bring over? */
export const canBring = (text) => LINK.test(text || '');
const SONGS = 'songs'; // the pasted songs' place among the picked refs
const AT_ONCE = 3;

/** What to pick at first: a person's own playlists that are not here yet, and links pasted one by one. */
export const firstPicks = (lists, isHere) => lists.filter((l) => l.by == null && !isHere(l.ref)).map((l) => l.ref);

/** Adds `more` to a playlist's items, each song once. `keyOf` names a song. */
export function joined(items, more, keyOf) {
  const have = new Set(items.map(keyOf));
  return [...items, ...more.filter((x) => { const k = keyOf(x); return !have.has(k) && have.add(k); })];
}

/**
 * app: { S, T, esc, icon, iconCover, home, DESK, render, putAll, load, uid, songOf, matchKey, like, sync, jobs, canSave, act }
 * Returns { view(), look(text), click(e), text } for app.js.
 */
export function createBring(app) {
  const { S, T, esc, icon, home, DESK } = app;
  const B = words('bring', { of: ['name'], go: ['n'], again: ['n'], running: ['n', 'of'], done: ['n'], songs: ['n', 'have'], by: ['name'] });
  const st = { busy: false, error: '', name: '', profile: false, lists: [], songs: [], on: new Set(), get: true, marks: new Map(), running: false };

  const isHere = (ref) => S.playlists.find((p) => p.imports?.some((i) => i.ref === ref));
  const able = () => home.connected || !!DESK?.bringLook;
  const onPage = () => location.hash.startsWith('#/bring');
  const draw = () => { if (onPage()) app.render(); };

  /* ------------------------------------------------------------ reading */

  /** The home reads; one that is older than this page, or none, leaves it to the desktop app. */
  async function ask(text) {
    if (home.connected) {
      try { return await home.call('/api/import/look', { method: 'POST', body: { text } }); }
      catch (err) { if (!(DESK?.bringLook && (err.status === 404 || !err.status))) throw err; }
    }
    const got = await DESK.bringLook(text);
    if (got.error) throw Object.assign(new Error(got.error), { code: got.code });
    return got;
  }
  async function look(text) {
    text = String(text || '').trim();
    if (!text || st.busy) return;
    if (!onPage()) location.hash = '#/bring';
    if (/spotify\.link\//i.test(text)) { st.error = B.short; return draw(); }
    if (!canBring(text)) { st.error = B.noLink; return draw(); }
    if (!able()) { st.error = T.linkConnect; return draw(); }
    st.busy = true;
    st.error = '';
    draw();
    try {
      const got = await ask(text);
      if (got.profile) { st.profile = true; st.name = got.name || st.name; }
      const known = new Set(st.lists.map((l) => l.ref));
      const fresh = got.lists.filter((l) => !known.has(l.ref));
      st.lists.push(...fresh);
      for (const ref of firstPicks(fresh, isHere)) st.on.add(ref);
      if (got.songs.length) {
        st.songs = [...new Set([...st.songs, ...got.songs])];
        st.marks.delete(SONGS);
        st.on.add(SONGS);
      }
      const field = document.getElementById('bringField');
      if (field) field.value = '';
    } catch (err) {
      console.warn('bring over', err);
      st.error = { 'no-link': B.noLink, 'no-profile': B.noProfile, 'not-public': B.notPublic }[err.code] || B.away;
    }
    st.busy = false;
    draw();
  }

  /* ----------------------------------------------------------- bringing */

  /** Made at home: there at once, its songs come in the background. */
  async function atHome(want) {
    const r = await home.call('/api/import', { method: 'POST', body: { ...want, get: st.get && app.canSave() }, timeout: 120000 });
    if (!r.playlist) return null;
    await app.putAll('playlists', [{ ...r.playlist, pushed: r.playlist.updated }]);
    return r.playlist;
  }
  /** Made here, for a computer without a home. */
  async function atDesk(want, l) {
    const got = await DESK.bringRead(want);
    if (got.error) throw new Error(got.error);
    const now = Date.now();
    const items = got.items.map(({ title, artist, album, seconds }) => ({ title, artist, album, ...(seconds ? { seconds } : {}) }));
    const old = isHere(l.ref);
    const pl = old ? { ...old, items: joined(old.items, items, (x) => app.matchKey(x.title, x.artist)), updated: now }
      : { id: app.uid(), name: got.name, source: l.source, items: joined([], items, (x) => app.matchKey(x.title, x.artist)), created: now, updated: now, imports: [{ ref: l.ref, source: l.source, url: l.url, name: got.name, at: now }] };
    if (got.cover && !pl.art) pl.art = new Blob([got.cover.bytes], { type: got.cover.type });
    await app.putAll('playlists', [pl]);
    if (l.like) app.like(pl.items.map(app.songOf).filter(Boolean).map((t) => t.id));
    return pl;
  }
  const songsList = () => ({ ref: `Spotify:songs:${B.liked.toLowerCase()}`, url: '', source: 'Spotify', name: B.liked, total: st.songs.length, like: true });
  const listOf = (ref) => (ref === SONGS ? songsList() : st.lists.find((l) => l.ref === ref));

  async function bring(refs) {
    if (st.running || !refs.length) return;
    st.running = true;
    for (const ref of refs) st.marks.set(ref, { state: 'waiting' });
    draw();
    const todo = [...refs];
    let shown = 0;
    const show = async () => { if (Date.now() - shown < 1200) return draw(); shown = Date.now(); await app.load(); app.render(); };
    await Promise.all(Array.from({ length: AT_ONCE }, async () => {
      while (todo.length) {
        const ref = todo.shift(), l = listOf(ref);
        st.marks.set(ref, { state: 'coming' });
        draw();
        const want = ref === SONGS ? { songs: st.songs, name: l.name, like: true } : { url: l.url };
        try {
          const pl = home.connected ? await atHome(want) : await atDesk(want, l);
          st.marks.set(ref, { state: 'here', id: pl?.id });
        } catch (err) {
          console.warn('bring over', l.name, err);
          st.marks.set(ref, { state: 'failed' });
        }
        await show().catch(console.warn);
      }
    }));
    st.running = false;
    for (const [ref, m] of st.marks) if (m.state === 'here') st.on.delete(ref);
    await app.load();
    app.render();
    app.sync();
    app.jobs();
  }

  /* ------------------------------------------------------------ drawing */

  const field = () => `<div class="bring-field home-search st-search"><label for="bringField">${icon('link')}</label><input id="bringField" type="text" inputmode="url" autocomplete="off" autocapitalize="off" spellcheck="false" placeholder="${esc(B.place)}" aria-label="${esc(B.place)}" aria-describedby="bringSays">
      <button type="button" class="st-search-action" data-bring="look" ${st.busy ? 'aria-busy="true" disabled' : ''}>${st.busy ? icon('loading') : ''}${esc(B.look)}</button></div>
    <p class="bring-says" id="bringSays" role="status">${esc(st.error || (st.busy ? B.looking : ''))}</p>`;

  const how = (glyph, title, note, action = '') => `<${action ? 'button type="button"' : 'div'} class="bring-how" ${action}>${icon(glyph)}<span><b>${esc(title)}</b><small>${esc(note)}</small></span></${action ? 'button' : 'div'}>`;
  /** What can be pasted here that was not yet. */
  function help(any) {
    const rows = [st.profile && st.lists.length ? '' : how('playlist', B.howLists, B.howListsNote), st.songs.length ? '' : how('gem', B.howLiked, B.howLikedNote), any ? '' : how('import', B.howFile, B.howFileNote, 'data-act="import"')];
    return !st.marks.size && rows.some(Boolean) ? `<div class="bring-help">${rows.join('')}</div>` : '';
  }

  function tile(ref, l) {
    const m = st.marks.get(ref), here = m?.state === 'here' ? m.id : isHere(l.ref)?.id, on = st.on.has(ref);
    const says = m?.state === 'failed' ? B.failed : m?.state === 'coming' ? B.coming : m?.state === 'waiting' ? B.waiting : !m && here && !on ? B.here
      : [l.total != null ? T.songsCount(l.total) : '', l.by ? B.by(l.by) : ''].filter(Boolean).join(', ');
    const cov = ref === SONGS ? app.iconCover('gem-filled', 'md', 'liked') : l.cover ? `<span class="cover md"><img src="${esc(l.cover)}" alt="" loading="lazy" referrerpolicy="no-referrer"></span>` : app.iconCover('playlist', 'md');
    const inner = `<span class="tile-cov">${cov}<span class="bring-mark" aria-hidden="true">${icon(m?.state === 'coming' ? 'loading' : 'check')}</span></span><span class="t">${esc(l.name)}</span><span class="a">${esc(says)}</span>`;
    // Brought over: the tile is the playlist now.
    if (m?.state === 'here' && m.id) return `<a class="tile bring-tile is-here" data-key="${esc(ref)}" href="#/playlist/${esc(m.id)}" title="${esc(l.name)}">${inner}</a>`;
    return `<button type="button" class="tile bring-tile ${m ? `is-${m.state}` : ''}" data-key="${esc(ref)}" data-bring-pick="${esc(ref)}" aria-pressed="${on}" ${st.running ? 'disabled' : ''} title="${esc(l.name)}">${inner}</button>`;
  }
  function group(title, refs) {
    if (!refs.length) return '';
    const open = refs.filter((r) => st.marks.get(r)?.state !== 'here');
    const all = open.every((r) => st.on.has(r));
    return `<div class="sec-row"><h2 class="sec">${esc(title)}</h2>${open.length > 1 && !st.running ? `<button type="button" class="sec-all" data-bring-all="${esc(open.join(' '))}" data-on="${!all}">${esc(all ? B.none : B.all)}</button>` : ''}</div>
      <div class="shelf bring-grid">${refs.map((r) => tile(r, listOf(r))).join('')}</div>`;
  }

  function bar() {
    const picked = [...st.on].filter((r) => r === SONGS ? st.songs.length : listOf(r));
    const marks = [...st.marks.values()], here = marks.filter((m) => m.state === 'here').length;
    if (st.running) return `<div class="bring-bar" role="status"><span class="bring-line"><b>${esc(B.running(here, marks.length))}</b><small>${esc(B.runningNote)}</small></span></div>`;
    if (picked.length) {
      const get = app.canSave()
        ? `<button type="button" class="bring-get" role="switch" aria-checked="${st.get}" data-bring="get"><span class="bring-line"><b>${esc(B.get)}</b><small>${esc(st.get ? B.getNote : B.getOff)}</small></span><span class="st-switch" aria-hidden="true"><span class="st-switch-knob"></span></span></button>`
        : `<span class="bring-line"><small>${esc(B.missing)}</small></span>`;
      const again = picked.every((r) => st.marks.get(r)?.state === 'failed');
      return `<div class="bring-bar">${get}<button type="button" class="btn primary" data-bring="go">${esc(again ? B.again(picked.length) : B.go(picked.length))}</button></div>`;
    }
    if (here) {
      const c = tally(), coming = app.canSave() && st.get;
      const next = c.have || app.canSave() ? `<a class="btn primary" href="#/">${esc(B.home)}</a>` : `<button type="button" class="btn primary" data-act="add">${esc(T.addMusic)}</button>`;
      return `<div class="bring-bar" role="status"><span class="bring-line"><b>${esc(B.done(here))}</b><small>${esc(`${B.songs(c.n, c.have)} ${c.have === c.n ? '' : coming ? B.rest : B.missing}`.trim())}</small></span>${next}</div>`;
    }
    return '';
  }
  /** How many of the songs that came over are here already. */
  function tally() {
    let n = 0, have = 0;
    for (const m of st.marks.values()) {
      const pl = m.state === 'here' && S.playlists.find((p) => p.id === m.id);
      for (const it of pl ? pl.items : []) { n++; if (app.songOf(it)) have++; }
    }
    return { n, have };
  }

  function view() {
    const own = st.lists.filter((l) => l.by == null).map((l) => l.ref), theirs = st.lists.filter((l) => l.by != null).map((l) => l.ref);
    const any = own.length || theirs.length || st.songs.length;
    return `<div class="bring ${any ? 'has-lists' : ''}">
      <header class="bring-head"><h1>${esc(B.title)}</h1><p class="sub">${esc(B.note)}</p></header>
      ${field()}
      ${st.profile && !st.lists.length ? `<p class="sub bring-none">${esc(B.empty)}</p>` : ''}
      ${help(any)}
      ${any ? group(st.name ? B.of(st.name) : B.yours, [...(st.songs.length ? [SONGS] : []), ...own]) + group(B.follow, theirs) : ''}
      ${bar()}
    </div>`;
  }

  /** Clicks on the page; true when it was one of its own. */
  function click(e) {
    const pick = e.target.closest('[data-bring-pick]');
    if (pick) { const r = pick.dataset.bringPick; if (!st.on.delete(r)) st.on.add(r); draw(); return true; }
    const all = e.target.closest('[data-bring-all]');
    if (all) { for (const r of all.dataset.bringAll.split(' ')) all.dataset.on === 'true' ? st.on.add(r) : st.on.delete(r); draw(); return true; }
    const b = e.target.closest('[data-bring]')?.dataset.bring;
    if (b === 'look') { const f = e.target.closest('.st-search')?.querySelector('input'); f?.value.trim() ? look(f.value) : f?.focus(); return true; }
    if (b === 'get') { st.get = !st.get; draw(); return true; }
    if (b === 'go') { void bring([...st.on].filter((r) => listOf(r))); return true; }
    return false;
  }

  document.addEventListener('paste', (e) => {
    // A link pasted in the field, or anywhere on this page, is looked at right away.
    const text = e.clipboardData?.getData('text') || '';
    if (e.target.id !== 'bringField' && (!onPage() || e.target.closest?.('input, textarea'))) return;
    if (!canBring(text)) return;
    e.preventDefault();
    const f = document.getElementById('bringField');
    if (f) f.value = text.split(/\s+/).find((x) => LINK.test(x)) || '';
    void look(text);
  });
  document.addEventListener('keydown', (e) => {
    if (e.target.id !== 'bringField') return;
    if (e.key === 'Enter') { e.preventDefault(); void look(e.target.value); }
    if (e.key === 'Escape') { if (e.target.value) e.target.value = ''; else e.target.blur(); }
  });
  return { view, look, click, field, able, B };
}
