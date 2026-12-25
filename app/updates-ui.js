/* Settings, Updates, and What's new: Music's side of them. The kit draws and words both
   (StillUI.settingsPage, updateState, whatsNew); this says what they show.

   Updates live on the computer only (desktop/updates.js). Tap the version to check; "Update ready"
   carries up to three lines of notes, the live state and Restart to update; a failed check offers Try
   again. The previous build can be gone back to: it comes at the next start, with Undo until then, and
   nothing stops playing. The web app a home serves is as new as the home: it has no source of its own.

   What's new is release/whatsnew.json: from the checkout on the desktop, from the home
   (/app/whatsnew.json) on the web. Shown once after a real update, never at the very first start;
   the row in Settings opens it again. */
import { w, words } from './words.js';

// Its words: strings/en.json and de.json under "upd." (words.js).

export function createUpdatesUI({ desk, store, lang = 'en', phone = () => false, toast = () => {}, onChange = () => {} }) {
  const W = words('upd', { pinned: ['b'], comesBack: ['b'] }, lang);
  const UNDO = w('t.undo', {}, lang);
  const api = desk?.updates || null;
  let state = null;
  let notes = null;

  const take = (v) => { state = v; onChange(); };
  async function check() {
    if (state?.checking) return;
    take({ ...(state || {}), checking: true, unreachable: false });
    take(await api.check().catch(() => ({ ...(state || {}), checking: false, unreachable: true })));
  }

  /** The build goes back to, by name when it has another one than the running. */
  const named = (b) => (b?.version && b.version !== state?.version ? b.version : '');
  async function goBack() {
    try { take(await api.goBack()); } catch (err) {
      console.warn('go back', err);
      return toast(W.backFailed, null, { error: true });
    }
    toast(W.comesBack(named(state.goingBack)), { label: UNDO, run: stay });
  }
  const stay = () => api.stay().then(take);

  /** What the shared row shows for the state now, as the kit's states (StillUI.updateState words them). Progress only when the updater reports some (the Git one has none). */
  function row() {
    if (!api) return null;
    const s = state || {};
    const b = s.version ?? '', onRestart = () => api.restart();
    if (s.pinned) return { title: W.pinned(s.previous?.version !== s.version ? b : ''), note: W.pinnedNote, label: W.newest, onAction: () => api.toNewest() };
    // Two builds may carry one version: then it is "the previous version".
    if (s.goingBack) return { state: 'back', version: named(s.goingBack), onRestart, ...(named(s.goingBack) ? {} : { title: W.goingBack }) };
    if (s.checking) return { state: 'checking' };
    if (s.ready) {
      const coming = { version: s.ready.version !== s.version ? s.ready.version : '', notes: s.ready.notes || [] };
      if (typeof s.progress === 'number' && s.progress < 1) return { ...coming, state: 'downloading', progress: s.progress };
      return { ...coming, state: 'ready', auto: s.auto && !!s.ready.clean, onRestart, ...(s.ready.clean ? {} : { note: W.unclean }) };
    }
    // "Up to date" and the tick only after a check that worked since the start.
    return { state: s.unreachable ? 'unreachable' : s.checked ? 'current' : '', onCheck: check };
  }

  const version = () => state?.version || notes?.version || APP.version; // eslint-disable-line no-undef
  const previous = () => (state?.previous && !state.pinned && !state.goingBack ? state.previous : null);

  /** StillUI.settingsPage's updates. */
  const page = () => ({
    row: row(),
    auto: { on: state?.auto !== false, onChange: (on) => api.setAuto(on).then(take) },
    ...(notes ? { onWhatsNew: show } : {}),
    ...(previous() ? { back: { version: previous().version, run: goBack } } : {}),
  });
  /** Two builds may carry one version: then Go back does not name it. */
  const labels = () => (previous()?.version === version() ? { backLine: () => W.backSame } : {});
  /** What a change of needs the page built again for (settings-page.js). */
  const shape = () => [!!api, version(), !!notes, state?.auto !== false, previous()?.version || ''].join();

  function show() {
    const mark = document.createElement('span');
    window.StillUI.logo(mark);
    window.StillUI.whatsNew(notes, { phone: phone(), lang, picture: mark });
  }

  /** The notes in the language of the app, their pictures where they are. */
  async function read() {
    if (api) return api.whatsNew?.().catch(() => null);
    if (!/^https?:$/.test(location.protocol)) return null;
    try {
      const url = new URL('/app/whatsnew.json', location.href);
      const r = await fetch(url, { cache: 'no-cache' });
      if (!r.ok) return null;
      const n = await r.json();
      for (const item of [...(n.new || []), ...(n.changed || [])]) if (item?.media?.src) item.media.src = new URL(item.media.src, url).href;
      return n;
    } catch { return null; }
  }
  async function init() {
    if (api) {
      api.onState?.(take);
      state = await api.state().catch(() => null);
    }
    const n = await read();
    if (n?.version) {
      notes = { app: 'Still Music', ...n };
      if (lang === 'de') for (const item of [...(n.new || []), ...(n.changed || []), ...(n.removed || [])]) for (const field of ['title', 'line', 'was', 'now']) if (typeof item.de?.[field] === 'string') item[field] = item.de[field];
    }
    onChange();
    // Once after a real update: a first start has nothing to compare with. Up to 0.9.24 the kit kept what was seen.
    let seen = store.get('whatsnew', null);
    try { seen ??= localStorage.getItem('still-whatsnew-still-music'); } catch {}
    store.set('whatsnew', version());
    if (notes && window.StillUI.whatsNew.after(seen, version())) show();
  }

  return { init, page, labels, shape, version, playing: (on) => api?.playing(on) };
}
