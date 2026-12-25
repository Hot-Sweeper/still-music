import { pluginIcon, supportsAccount } from './plugin-capabilities.js';
import { accountService } from './account-service.js';
import { words } from './words.js';
/* Plugins in Settings (still-ecosystem/plugins/SPEC.md). The home runs them;
   this is where you see what each may do, switch it, set it up, order the
   music sources, update, share and remove it, and add a new one.

   Built from Still's shared parts (still-ecosystem/ui): settings rows, the
   switch, .st-perms lines, .st-plugin-actions, the .st-review sheet (centred
   on the desktop, a bottom sheet on phones), the toast with Undo. Plugins
   never draw their own UI: their settings are drawn here from their schema.

   Nothing is added before the sheet has shown its name, author, what it may
   do and its fingerprint, and the person said Add. An update that asks for
   more shows what is new first. Remove happens at once with Undo. */

// Its words: strings/en.json and de.json under "plug." (words.js).

const ic = (name) => `<svg class="st-ic" aria-hidden="true"><use href="#i-${name}"/></svg>`;

export function createPluginsUI({ home, extras, esc, toast, lang = 'en', phone, haptic = () => {}, onChange = () => {}, onSignedIn = () => {} }) {
  const W = words('plug', {
    reaches: ['a', 'n'],
    runs: ['p'],
    by: ['a', 'v'],
    from: ['u'],
    updateTo: ['v'],
    updateQ: ['n'],
    versions: ['a', 'b'],
    sameVersion: ['v'],
    removed: ['n'],
    added: ['n'],
    updated: ['n', 'v'],
    back: ['n'],
    ytAs: ['n', 's'],
    ytShared: ['ago'],
    acctShared: ['ago'],
  }, lang);
  // The service's name is the account adapter's, never a plugin's own claim.
  const SERVICE = accountService?.name || '';
  for (const k of Object.keys(W)) if (typeof W[k] === 'string') W[k] = W[k].replaceAll('{s}', SERVICE);
  const loc = (v) => (v && typeof v === 'object' ? v[lang] || v.en || '' : v || '');
  const P = { list: null, loading: false, adding: false, busy: false, error: '', open: new Set(), wide: new Set(), checked: new Set(), timer: 0, review: null, acct: null, acctBusy: false, signing: false };
  // The desktop app can sign in to a source's service, or share the Still browser's sign-in (desktop/account.js).
  const desk = typeof window !== 'undefined' && window.stillDesktop?.accountStatus ? window.stillDesktop : null;
  const mark = (p) => `<span class="plug-mark" aria-hidden="true">${ic(pluginIcon(p))}</span>`;

  /* ---------------------------------------------------------------- home */

  /** Calls that carry files: straight to the home with the device token. */
  async function raw(route, { method = 'GET', body = null, type = 'application/octet-stream' } = {}) {
    const r = await fetch(`${home.conf.base}${route}`, {
      method, body,
      headers: { authorization: `Bearer ${home.conf.token}`, ...(body ? { 'content-type': type } : {}) },
    });
    if (!r.ok) throw Object.assign(new Error((await r.text()) || W.failed), { status: r.status });
    return r;
  }
  const accountPlugin = () => (P.list || []).find(p => p.enabled && supportsAccount(p)) || (P.list || []).find(supportsAccount);
  const needsRestart = () => !desk?.accountSignIn || P.stale || (P.acct && typeof P.acct.signingIn !== 'boolean');
  async function load() {
    if (!home.connected || P.loading) return;
    P.loading = true;
    try {
      const base = home.conf?.base;
      const reply = await home.call('/api/plugins');
      if (!home.connected || home.conf?.base !== base) { P.loading = false; return; }
      P.list = reply.plugins || [];
      extras?.sync(P.list);
      // A home from before plugins: nothing to show.
    } catch (err) { if (err.status === 404) P.list = null; else console.warn(err); }
    P.loading = false;
    const yt = desk && accountPlugin();
    if (yt) P.acct = await desk.accountStatus({ base: home.conf.base, token: home.conf.token, plugin: yt.id }).catch(() => null);
    paint();
    lookForUpdates();
    // Something starting or coming back: look again shortly, while the page is open.
    clearTimeout(P.timer);
    if (P.list?.some((p) => p.enabled && (p.state === 'starting' || p.state === 'crashed'))) P.timer = setTimeout(() => { if ($section()) load(); }, 2000);
  }
  /** Once a session, each plugin asks where it came from whether there is a newer version. */
  function lookForUpdates() {
    for (const p of P.list || []) {
      if (P.checked.has(p.id) || p.source?.type === 'file') continue;
      P.checked.add(p.id);
      home.call(`/api/plugins/${encodeURIComponent(p.id)}/check`, { method: 'POST' }).then((r) => { if (r.update) load(); }).catch(() => {});
    }
  }
  const changed = () => { load(); onChange(); };

  /* --------------------------------------------------------------- words */

  const list = (xs) => (xs.length < 2 ? xs.join('') : `${xs.slice(0, -1).join(', ')} ${W.and} ${xs.at(-1)}`);
  /** What a plugin may do, in words people say: [{ icon, html, cls }]. */
  function perms(m, { diff = null, wide = false } = {}) {
    const out = [];
    if (m.kind === 'music-extension' && !m.entry && !m.capabilities?.includes('context')) return out;
    const net = m.permissions?.network || [];
    const added = new Set(diff?.added?.network || []);
    if (net.length) {
      const b = (h) => `<b>${esc(h)}</b>`;
      const html = wide || net.length <= 2
        ? `${esc(W.reachesAll)} ${list(net.map(b))}`
        : `${esc(W.reaches('\u0000', net.length - 1)).replace('\u0000', b(net[0]))} <button type="button" data-plug-act="wide">${esc(W.showAll)}</button>`;
      out.push({ icon: 'globe', html, cls: added.size ? 'st-new' : '' });
    } else out.push({ icon: 'globe', html: esc(W.offline) });
    const progs = m.permissions?.programs || [];
    if (progs.length) out.push({ icon: 'computer', html: esc(W.runs('\u0000')).replace('\u0000', list(progs.map((x) => `<b>${esc(x)}</b>`))), cls: diff?.added?.programs?.length ? 'st-new' : 'st-caution' });
    const picks = (m.settings || []).some((s) => s.type === 'file');
    out.push({ icon: 'folder', html: esc(picks ? W.folderPick : W.folder), cls: diff?.added?.files?.length ? 'st-new' : '' });
    return out;
  }
  /** Only what an update adds: each new host, program or kind of file, marked new. */
  function diffLines(diff) {
    const out = [];
    const b = (x) => `<b>${esc(x)}</b>`;
    if (diff.added.network.length) out.push({ icon: 'globe', html: `${esc(W.reachesAll)} ${list(diff.added.network.map(b))}`, cls: 'st-new' });
    if (diff.added.programs.length) out.push({ icon: 'computer', html: esc(W.runs('\u0000')).replace('\u0000', list(diff.added.programs.map(b))), cls: 'st-new' });
    for (const cap of diff.added.extras || []) out.push({ icon: cap === 'theme' ? 'palette' : 'note', html: esc(cap === 'theme' ? W.themeHint : W.soundHint), cls:'st-new' });
    if (diff.added.account) out.push({ icon: 'key', html: esc(W.accountPermission), cls: 'st-new' });
    if (diff.added.files.length) out.push({ icon: 'folder', html: esc(W.folderPick), cls: 'st-new' });
    return out;
  }
  const permsHtml = (lines) => !lines.length ? '' : `<ul class="st-perms">${lines.map((l) => `<li class="${l.cls || ''}">${ic(l.icon)}<span>${l.html}</span></li>`).join('')}</ul>`;
  const short = (sha) => (sha || '').slice(0, 16).match(/.{4}/g)?.join(' ') || '';
  function stateNote(p) {
    if (p.state === 'broken') return W.broken;
    if (!p.enabled) return loc(p.description);
    if (p.state === 'changed') return W.changed;
    if (p.state === 'crashed') return W.crashed;
    if (p.state === 'starting') return W.starting;
    return loc(p.description);
  }

  /* -------------------------------------------------------------- section */

  const $section = () => document.querySelector('[data-plugins]');
  const sources = () => (P.list || []).filter((p) => p.kind === 'music-source');
  function field(p, s) {
    const v = p.values?.[s.key];
    const copy = `<span class="st-settings-copy"><strong>${esc(loc(s.title))}</strong>${s.note ? `<small>${esc(loc(s.note))}</small>` : ''}</span>`;
    const key = `data-plug-key="${esc(s.key)}"`;
    if (s.type === 'switch') {
      return `<button class="st-settings-row" type="button" role="switch" aria-checked="${!!v}" data-plug-act="switch" ${key}>${copy}<span class="st-switch" aria-hidden="true"><span class="st-switch-knob"></span></span></button>`;
    }
    if (s.type === 'choice') {
      return `<div class="st-settings-row st-info plug-choice">${copy}<div class="st-chips" role="radiogroup" aria-label="${esc(loc(s.title))}">${s.choices.map((c) => `<button class="st-chip" type="button" role="radio" aria-checked="${String(v) === c.value}" data-plug-act="choice" ${key} data-value="${esc(c.value)}">${esc(loc(c.title))}</button>`).join('')}</div></div>`;
    }
    const hidden = s.type === 'secret' || s.secret;
    const isSet = hidden ? !!v?.set : !!v;
    const ph = hidden ? (isSet ? W.set : W.notSet) : s.program ? W.pathEmpty : '';
    const input = `<input class="plug-input" ${key} ${hidden ? 'type="password" autocomplete="off"' : 'type="text"'} value="${hidden ? '' : esc(v ?? '')}" placeholder="${esc(ph)}" spellcheck="false" aria-label="${esc(loc(s.title))}">`;
    const upload = s.type === 'file' ? `<label class="st-chip plug-upload">${esc(W.upload)}<input type="file" hidden data-plug-file ${key}></label>` : '';
    const clear = hidden && isSet ? `<button class="st-chip" type="button" data-plug-act="clear" ${key}>${esc(W.clear)}</button>` : '';
    return `<div class="st-settings-row st-info plug-field">${copy}<div class="plug-input-row">${input}${upload}${clear}</div></div>`;
  }
  const ago = (at) => window.StillUI.sinceWords(at, lang);
  /** The home's copy of the account stopped working (it asked the service: server/plugins.mjs). */
  const homeEnded = (p) => p.account?.state === 'signed-out';
  /** A row's line from parts: one alone keeps its own ending (none for one sentence), two or more
      each end with a full stop (DESIGN.md, Words: full stops). */
  const sentences = (...parts) => {
    const xs = parts.filter(Boolean);
    return xs.length < 2 ? xs[0] || '' : xs.map((x) => (/[.!?…]$/.test(x) ? x : `${x}.`)).join(' ');
  };
  /**
   * A sign-in of Still Music's own (the way that keeps working): a row
   * that opens the sign-in window; once signed in, who it is, Premium, when
   * it was shared, and Sign out. Ended at the service: Sign in again.
   */
  function signInRow(p) {
    if (needsRestart() || (!p.enabled && !(P.acct?.mode === 'signin' && P.acct.plugin === p.id))) {
      return `<div class="st-settings-row st-info"><span class="st-settings-copy"><strong>${esc(W.yt)}</strong><small>${esc(needsRestart() ? W.ytRestart : W.ytEnable)}</small></span></div>`;
    }
    const a = P.acct || {};
    const own = a.mode === 'signin' && a.plugin === p.id;
    const who = own ? a.who : null;
    const ended = own && (homeEnded(p) || a.error === 'signed-out');
    const refused = own && who && !who.account;
    if (own && !P.signing) {
      const title = ended || refused ? W.ytNeeds : who?.name ? W.ytAs(who.name, SERVICE) : W.ytIn;
      const premium = who?.account && !ended ? (who.premium === true ? W.ytPremium : who.premium === false ? W.ytNoPremium : '') : '';
      const state = ended ? W.ytEnded : refused ? W.ytRefused : a.error ? W.acctAway : a.at ? W.ytShared(ago(a.at)) : '';
      const again = ended || refused ? `<button class="st-chip" type="button" data-plug-act="yt-again">${esc(W.ytAgain)}</button>` : '';
      return `<div class="st-settings-row st-info plug-field"><span class="st-settings-copy"><strong>${esc(title)}</strong><small>${esc(sentences(premium, state))}</small></span>
        <div class="plug-input-row">${again}<button class="st-chip" type="button" data-plug-act="yt-out">${esc(W.ytOut)}</button></div></div>`;
    }
    return `<button class="st-settings-row" type="button" data-plug-act="yt-in" ${P.signing ? 'aria-busy="true"' : ''}>
      <span class="st-settings-copy"><strong>${esc(W.yt)}</strong><small>${esc(P.signing ? W.ytSigning : W.ytNote)}</small></span><svg class="ic st-chevron" aria-hidden="true"><use href="#i-chevron-right"/></svg></button>`;
  }
  async function signIn(p, again = false) {
    if (P.signing) return;
    if (needsRestart()) return toast(W.ytRestart);
    if (!p.enabled) return toast(W.ytEnable);
    haptic('tick');
    P.signing = true;
    paint();
    try {
      P.acct = await desk.accountSignIn({ base: home.conf.base, token: home.conf.token, plugin: p.id, key: p.accountKey, lang, title: W.ytWindow, again });
    } catch (err) {
      if (/No handler registered/i.test(err?.message || '')) P.stale = true;
      toast(P.stale ? W.ytRestart : W.ytFailed, null, { error: true });
      return;
    } finally {
      P.signing = false;
      changed();
    }
    const a = P.acct;
    if (a?.mode === 'signin' && a.plugin === p.id && !a.error && a.who?.account) onSignedIn();
  }
  async function signOut(p) {
    haptic('tick');
    try {
      P.acct = await desk.accountSignOut({ base: home.conf.base, token: home.conf.token, plugin: p.id, key: p.accountKey });
      toast(W.ytSignedOut);
    } catch (err) { toast(err.message || W.failed, null, { error: true }); }
    changed();
  }
  /** The account from the Still browser: a switch row whose note says what it shares and how it went. */
  function accountRow(p) {
    const a = P.acct || {};
    const on = !!a.on && a.plugin === p.id;
    const own = a.mode === 'signin';
    let note = W.acctNote;
    if (own) note = W.acctOwnInUse;
    else if (!a.available) note = W.acctNoBrowser;
    else if (on) {
      const state = P.acctBusy ? W.acctChecking : a.error === 'signed-out' ? W.acctSignedOut : a.error === 'no-browser' ? W.acctNoBrowser
        : a.error ? W.acctAway : homeEnded(p) ? W.acctEnded : a.at ? W.acctShared(ago(a.at)) : '';
      // One sentence alone, two with the state after it, each with its full stop.
      note = sentences(W.acctOnNote, state);
    }
    const off = own || (!a.available && !on);
    return `<button class="st-settings-row" type="button" role="switch" aria-checked="${on}" data-plug-act="account" ${off ? 'aria-disabled="true"' : ''} ${P.acctBusy ? 'aria-busy="true"' : ''}>
      <span class="st-settings-copy"><strong>${esc(W.acct)}</strong><small>${esc(note)}</small></span><span class="st-switch" aria-hidden="true"><span class="st-switch-knob"></span></span></button>`;
  }
  async function shareAccount(p, row) {
    if (P.acctBusy || row.getAttribute('aria-disabled') === 'true') return;
    const on = row.getAttribute('aria-checked') !== 'true';
    row.setAttribute('aria-checked', on);
    haptic('tick');
    P.acctBusy = true;
    P.acct = { ...(P.acct || {}), on, plugin: p.id, error: null };
    paint();
    try {
      P.acct = await desk.accountSet({ on, base: home.conf.base, token: home.conf.token, plugin: p.id, key: p.accountKey });
    } catch (err) { toast(err.message || W.failed, null, { error: true }); }
    P.acctBusy = false;
    changed();
  }
  function contributions(p) {
    if (!extras || !p.enabled || ['changed','broken'].includes(p.state)) return '';
    return ['theme','context'].filter(cap => p.capabilities?.includes(cap)).map(cap => {
      const theme = cap === 'theme', disabled = !theme && !extras.learning();
      const note = theme ? W.themeHint : disabled ? W.learnFirst : W.soundHint;
      return `<button class="st-settings-row" type="button" role="switch" aria-checked="${extras.isOn(p,cap)}" data-plug-act="${cap}" ${disabled ? 'disabled' : ''}>
        <span class="st-settings-copy"><strong>${esc(theme ? W.themeUse : W.soundUse)}</strong><small>${esc(note)}</small></span>
        <span class="st-switch" aria-hidden="true"><span class="st-switch-knob"></span></span></button>`;
    }).join('');
  }
  function card(p, i, n) {
    const open = P.open.has(p.id);
    const src = p.kind === 'music-source' && n > 1;
    const note = src && p.enabled && p.state === 'running' ? `${stateNote(p)}` : stateNote(p);
    const upd = p.update ? `<button class="st-pill st-sm st-primary" type="button" data-plug-act="update">${ic('download')}${esc(W.updateTo(p.update.version))}</button>` : '';
    const moves = src ? `<button class="st-pill st-sm" type="button" data-plug-act="up" ${i === 0 ? 'disabled' : ''} aria-label="${esc(W.up)}" title="${esc(W.up)}">${ic('chevron-up')}</button><button class="st-pill st-sm" type="button" data-plug-act="down" ${i === n - 1 ? 'disabled' : ''} aria-label="${esc(W.down)}" title="${esc(W.down)}">${ic('chevron-down')}</button>` : '';
    return `<div class="st-settings-rows plug" data-plug="${esc(p.id)}">
      <button class="st-settings-row" type="button" role="switch" aria-checked="${!!p.enabled}" data-plug-act="toggle" ${p.state === 'broken' ? 'aria-disabled="true"' : ''}>
        ${mark(p)}<span class="st-settings-copy"><strong>${esc(p.name)}</strong><small>${esc(note)}</small></span>
        <span class="st-switch" aria-hidden="true"><span class="st-switch-knob"></span></span></button>
      ${permsHtml(perms(p, { wide: P.wide.has(p.id) }))}
      ${desk && supportsAccount(p) && (p.enabled || P.acct?.plugin === p.id) ? signInRow(p) : ''}
      ${contributions(p)}
      ${p.settings?.length ? `<button class="st-more plug-more" type="button" aria-expanded="${open}" data-plug-act="more"><span>${esc(W.settings)}</span><svg class="ic st-chevron" aria-hidden="true"><use href="#i-chevron-down"/></svg></button>
      <div class="plug-settings" ${open ? '' : 'hidden'}>${p.settings.map((s) => (desk && s.key === p.accountKey && supportsAccount(p) && (p.enabled || P.acct?.plugin === p.id) ? accountRow(p) : '') + field(p, s)).join('')}</div>` : ''}
      <div class="st-plugin-actions"><span class="st-fingerprint" title="${esc(W.fingerprint)} sha256 ${esc(p.sha256)}">${esc(p.version)} · ${esc(short(p.sha256))}</span>${upd}${moves}
        <button class="st-pill st-sm" type="button" data-plug-act="share">${ic('share')}${esc(W.share)}</button>
        <button class="st-pill st-sm st-danger" type="button" data-plug-act="remove">${ic('trash')}${esc(W.remove)}</button></div>
    </div>`;
  }
  function inner() {
    const items = P.list || [];
    const n = sources().length;
    let i = 0;
    const cards = items.map((p) => card(p, p.kind === 'music-source' ? i++ : 0, p.kind === 'music-source' ? n : 1)).join('');
    const empty = items.length ? '' : `<div class="st-settings-rows"><div class="st-settings-row st-info"><span class="st-settings-copy"><strong>${esc(W.none)}</strong><small>${esc(W.noneNote)}</small></span></div></div>`;
    const form = P.adding
      ? `<form class="st-settings-rows plug-form" data-plug-form>
          <div class="st-settings-row st-info plug-at"><input name="at" class="plug-input" placeholder="${esc(W.at)}" autocomplete="off" spellcheck="false" aria-label="${esc(W.at)}" ${P.busy ? 'disabled' : ''}>
            <button class="st-chip" type="submit" ${P.busy ? 'disabled aria-busy="true"' : ''}>${esc(P.busy ? W.looking : W.look)}</button></div>
          <div class="st-settings-row st-info plug-drop-note"><small>${esc(W.orDrop)} <label class="plug-choose">${esc(W.choose)}<input type="file" accept=".stillplugin,application/zip" hidden data-plug-pick></label></small>${P.error ? `<small class="plug-error" role="alert">${esc(P.error)}</small>` : ''}</div>
        </form>`
      : `<div class="plug-add"><button class="st-pill" type="button" data-plug-act="add">${ic('plus')}${esc(W.add)}</button></div>`;
    const hint = n > 1 ? `<p class="plug-hint">${esc(W.orderNote)}</p>` : '';
    return `<h3>${esc(W.title)}</h3>${cards}${hint}${empty}${form}`;
  }
  /** The section for the settings page (empty without a home: plugins live at home). */
  function section() {
    if (!home.connected) return '';
    if (P.list === null && !P.loading) setTimeout(load, 0);
    return `<section class="st-settings-group st-drop st-trusted plug-section" data-plugins>${P.list ? inner() : `<h3>${esc(W.title)}</h3>`}</section>`;
  }
  function paint() {
    const el = $section();
    if (!el || !P.list) return;
    const focus = document.activeElement?.closest?.('[data-plugins]') ? document.activeElement : null;
    const keep = focus?.matches('input') ? { name: focus.name, key: focus.dataset.plugKey, plug: focus.closest('[data-plug]')?.dataset.plug, value: focus.value } : null;
    const button = focus?.closest('button[data-plug-act]');
    const owner = button?.closest('[data-plug]')?.dataset.plug;
    el.innerHTML = inner();
    window.StillUI.trusted(el);
    if (button && owner) {
      const next = [...el.querySelectorAll('button[data-plug-act]')].find(b =>
        b.closest('[data-plug]')?.dataset.plug === owner && b.dataset.plugAct === button.dataset.plugAct &&
        b.dataset.plugKey === button.dataset.plugKey && b.dataset.value === button.dataset.value);
      next?.focus({ preventScroll: true });
    }
    if (keep) {
      const sel = keep.name ? `input[name="${keep.name}"]` : `[data-plug="${CSS.escape(keep.plug || '')}"] input[data-plug-key="${CSS.escape(keep.key || '')}"]`;
      const again = el.querySelector(sel);
      if (again) { again.value = keep.value; again.focus(); }
    }
  }

  /* -------------------------------------------------------------- actions */

  const byId = (id) => (P.list || []).find((p) => p.id === id);
  const route = (id, sub = '') => `/api/plugins/${encodeURIComponent(id)}${sub ? `/${sub}` : ''}`;
  async function toggle(p, row) {
    if (p.state === 'broken') return;
    const on = !p.enabled;
    row.setAttribute('aria-checked', on);
    p.enabled = on;
    if (!on) extras?.sync(P.list);
    haptic('tick');
    try { await home.call(route(p.id), { method: 'PUT', body: { enabled: on } }); } catch (err) { toast(err.message || W.failed, null, { error: true }); }
    changed();
  }
  async function saveValue(id, key, value, { quiet = false } = {}) {
    try {
      const r = await home.call(route(id, 'settings'), { method: 'PUT', body: { values: { [key]: value } } });
      const at = P.list.findIndex((x) => x.id === id);
      if (at >= 0 && r.plugin) P.list[at] = r.plugin;
      if (!quiet) toast(W.saved);
      paint();
      onChange();
    } catch (err) { paint(); toast(err.message || W.failed, null, { error: true }); }
  }
  async function move(id, by) {
    const ids = sources().map((p) => p.id);
    const at = ids.indexOf(id), to = at + by;
    if (at < 0 || to < 0 || to >= ids.length) return;
    [ids[at], ids[to]] = [ids[to], ids[at]];
    // The new order shows at once; the home follows.
    const others = P.list.filter((p) => !ids.includes(p.id));
    P.list = [...ids.map(byId), ...others];
    paint();
    document.querySelector(`[data-plug="${CSS.escape(id)}"] [data-plug-act="${by < 0 ? 'up' : 'down'}"]`)?.focus();
    try { await home.call('/api/plugins/order', { method: 'PUT', body: { ids: P.list.map((p) => p.id) } }); } catch (err) { toast(err.message || W.failed, null, { error: true }); }
    onChange();
  }
  async function share(p) {
    try {
      const r = await raw(route(p.id, 'export'));
      const blob = await r.blob();
      const a = document.createElement('a');
      a.href = URL.createObjectURL(blob);
      a.download = `${p.id}-${p.version}.stillplugin`;
      document.body.append(a);
      a.click();
      a.remove();
      setTimeout(() => URL.revokeObjectURL(a.href), 10000);
    } catch (err) { toast(err.message || W.failed, null, { error: true }); }
  }
  async function remove(p) {
    // Gone at once; the home keeps it ten minutes for Undo.
    P.list = P.list.filter((x) => x.id !== p.id);
    paint();
    try { await home.call(route(p.id), { method: 'DELETE' }); } catch (err) { toast(err.message || W.failed, null, { error: true }); return load(); }
    onChange();
    toast(W.removed(p.name), { label: W.undo, run: async () => {
      try { await home.call(route(p.id, 'restore'), { method: 'POST' }); toast(W.back(p.name)); } catch (err) { toast(err.message || W.failed, null, { error: true }); }
      changed();
    } }, { bold: p.name });
  }
  async function update(p) {
    const u = p.update;
    if (!u) return;
    // An update that asks for nothing new goes ahead; one that asks for more is shown first.
    if (!u.diff?.grew) return applyUpdate(p, u.token);
    openReview({ token: u.token, manifest: { ...p, version: u.version }, sha256: u.sha256, installed: { version: p.version }, diff: u.diff, source: p.source }, { update: true });
  }
  async function applyUpdate(p, token) {
    try {
      const r = await home.call(route(p.id, 'update'), { method: 'POST', body: { token } });
      toast(W.updated(r.plugin.name, r.plugin.version), null, { bold: r.plugin.name });
    } catch (err) { toast(err.message || W.failed, null, { error: true }); }
    changed();
  }

  /* --------------------------------------------------------------- adding */

  async function lookAt(input) {
    P.busy = true;
    P.error = '';
    paint();
    try {
      const look = input instanceof Blob
        ? await (await raw('/api/plugins/preview', { method: 'POST', body: input })).json()
        : await home.call('/api/plugins/preview', { method: 'POST', body: { url: String(input).trim() } });
      P.busy = false;
      paint();
      openReview(look);
    } catch (err) {
      P.busy = false;
      P.error = err.message || W.failed;
      paint();
    }
  }
  function takeFile(file) {
    if (!file) return;
    if (!/\.(stillplugin|zip)$/i.test(file.name)) { P.adding = true; P.error = W.notPlugin; return paint(); }
    P.adding = true;
    lookAt(file);
  }

  /* ---------------------------------------------------------------- sheet */

  function sheetEls() {
    let scrim = document.querySelector('.plug-scrim');
    let box = document.querySelector('.plug-review');
    if (!box) {
      scrim = Object.assign(document.createElement('div'), { className: 'st-scrim plug-scrim' });
      box = Object.assign(document.createElement('div'), { className: 'st-review plug-review' });
      box.setAttribute('role', 'dialog');
      box.setAttribute('aria-modal', 'true');
      box.setAttribute('aria-labelledby', 'plug-review-title');
      scrim.addEventListener('click', closeReview);
      document.body.append(scrim, box);
    }
    return { scrim, box };
  }
  /** Shows a plugin before it is added (or updated): who made it, what it may do, its fingerprint. */
  function openReview(look, { update = false } = {}) {
    const m = look.manifest;
    const isUpdate = update || !!look.installed;
    const diff = isUpdate ? look.diff : null;
    const { scrim, box } = sheetEls();
    P.review = { look, update: isUpdate, back: document.activeElement };
    const grew = isUpdate && diff?.grew;
    const lines = grew ? diffLines(diff) : perms(m, { wide: true });
    if (!grew) for (const cap of ['theme','context']) if (m.capabilities?.includes(cap))
      lines.push({ icon: cap === 'theme' ? 'palette' : 'note', html: esc(cap === 'theme' ? W.themeUse : W.soundHint) });
    if (!grew && m.settings?.some(s => s.type === 'file' && (s.account || (s.secret && s.key === 'cookies'))))
      lines.push({ icon: 'key', html: esc(W.accountPermission) });
    const gone = isUpdate && diff ? [...diff.removed.network.map((h) => `${W.reachesAll} <b>${esc(h)}</b>`), ...diff.removed.programs.map((x) => esc(W.runs('\u0000')).replace('\u0000', `<b>${esc(x)}</b>`))] : [];
    const by = isUpdate && look.installed ? (look.installed.version === m.version ? W.sameVersion(m.version) : W.versions(look.installed.version, m.version)) : W.by(m.author, m.version);
    const from = look.source?.url ? W.from(look.source.url) : W.fromFile;
    box.classList.toggle('st-as-sheet', !!phone?.());
    box.innerHTML = `<div class="st-review-body">
        <h2 id="plug-review-title">${mark(m)}${esc(isUpdate ? W.updateQ(m.name) : m.name)}</h2>
        <p class="st-review-by">${esc(by)}</p>
        <p class="st-review-what">${esc(loc(m.description))}</p>
        <p class="st-review-label">${esc(grew ? W.mayNew : W.may)}</p>
        ${permsHtml(lines)}
        ${gone.length ? `<p class="st-review-label">${esc(W.noLonger)}</p>${permsHtml(gone.map((html) => ({ icon: 'close', html, cls: 'st-gone' })))}` : ''}
        ${m.permissions?.programs?.length && (!isUpdate || diff?.added?.programs?.length) ? `<p class="st-review-note">${W.programsNote}</p>` : ''}
        <p class="st-review-by plug-from">${esc(from)}</p>
      </div>
      <div class="st-review-foot"><span class="st-fingerprint" title="sha256 ${esc(look.sha256)}">sha256 ${esc(short(look.sha256))}</span>
        <button class="st-pill" type="button" data-plug-act="cancel">${esc(W.cancel)}</button>
        <button class="st-pill st-primary" type="button" data-plug-act="confirm">${esc(isUpdate ? (look.installed?.version === m.version ? W.replace : W.update) : W.addIt)}</button></div>`;
    window.StillUI.trusted(box, { sheet: true }); // what you read before you trust it always looks like Still
    requestAnimationFrame(() => {
      scrim.classList.add('st-show');
      box.classList.add('st-open');
      box.querySelector('[data-plug-act="confirm"]').focus({ preventScroll: true });
    });
  }
  function closeReview() {
    const { scrim, box } = sheetEls();
    scrim.classList.remove('st-show');
    box.classList.remove('st-open');
    const back = P.review?.back;
    P.review = null;
    if (back?.isConnected) back.focus({ preventScroll: true });
  }
  async function confirmReview() {
    const r = P.review;
    if (!r) return;
    const { look } = r;
    closeReview();
    haptic('confirm');
    try {
      if (r.update && look.manifest.id && byId(look.manifest.id) && !look.installed?.same && look.token) {
        const res = await home.call(route(look.manifest.id, 'update'), { method: 'POST', body: { token: look.token } });
        toast(W.updated(res.plugin.name, res.plugin.version), null, { bold: res.plugin.name });
      } else {
        const res = await home.call('/api/plugins/install', { method: 'POST', body: { token: look.token } });
        toast(W.added(res.plugin.name), null, { bold: res.plugin.name });
      }
      P.adding = false;
      P.error = '';
    } catch (err) { toast(err.message || W.failed, null, { error: true }); }
    changed();
  }

  /* --------------------------------------------------------------- events */

  // A slid switch (app.js grabSwitches) flips its row with 'still-flip', handled like the row's click.
  const onAct = (e) => {
    const b = e.target.closest?.('[data-plug-act]');
    if (!b) return;
    const act = b.dataset.plugAct;
    if (act === 'cancel') return closeReview();
    if (act === 'confirm') return confirmReview();
    if (act === 'add') { P.adding = true; P.error = ''; paint(); return $section()?.querySelector('input[name="at"]')?.focus(); }
    const p = byId(b.closest('[data-plug]')?.dataset.plug);
    if (!p) return;
    if (act === 'toggle') return toggle(p, b);
    if (act === 'theme' || act === 'context') {
      haptic('tick');
      extras?.toggle(p, act, P.list);
      paint();
      return;
    }
    if (act === 'more') { P.open.has(p.id) ? P.open.delete(p.id) : P.open.add(p.id); return paint(); }
    if (act === 'wide') { P.wide.add(p.id); return paint(); }
    if (act === 'switch') { const on = b.getAttribute('aria-checked') !== 'true'; b.setAttribute('aria-checked', on); haptic('tick'); return saveValue(p.id, b.dataset.plugKey, on, { quiet: true }); }
    if (act === 'choice' && b.getAttribute('aria-checked') === 'true') return;
    if (act === 'choice') return saveValue(p.id, b.dataset.plugKey, b.dataset.value, { quiet: true });
    if (act === 'clear') return saveValue(p.id, b.dataset.plugKey, null);
    if ((act === 'account' || act.startsWith('yt-')) && !supportsAccount(p)) return;
    if (act === 'account' && !p.enabled && !P.acct?.on) return;
    if (act === 'account' && desk) return shareAccount(p, b);
    if (act === 'yt-in' && desk) return signIn(p);
    if (act === 'yt-again' && desk) return signIn(p, true);
    if (act === 'yt-out' && desk) return signOut(p);
    if (act === 'up') return move(p.id, -1);
    if (act === 'down') return move(p.id, 1);
    if (act === 'share') return share(p);
    if (act === 'remove') return remove(p);
    if (act === 'update') return update(p);
  };
  document.addEventListener('keydown', e => {
    const b = e.target.closest?.('[data-plug-act="choice"]');
    if (!b || !['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown'].includes(e.key)) return;
    e.preventDefault();
    const buttons = [...b.parentElement.querySelectorAll('[role="radio"]')];
    const step = e.key === 'ArrowRight' || e.key === 'ArrowDown' ? 1 : -1;
    const next = buttons[(buttons.indexOf(b) + step + buttons.length) % buttons.length];
    next.focus();
    next.click();
  });
  document.addEventListener('click', onAct);
  document.addEventListener('still-flip', onAct);
  // Text settings apply when you leave the field or press Enter; nothing to save.
  document.addEventListener('change', (e) => {
    const t = e.target;
    if (!t.closest?.('[data-plugins]')) return;
    if (t.matches('[data-plug-pick]')) return takeFile(t.files?.[0]);
    const id = t.closest('[data-plug]')?.dataset.plug;
    if (t.matches('[data-plug-file]') && t.files?.[0]) {
      raw(route(id, `files/${encodeURIComponent(t.dataset.plugKey)}`), { method: 'PUT', body: t.files[0] })
        .then(() => { toast(W.saved); changed(); }).catch((err) => toast(err.message || W.failed, null, { error: true }));
      return;
    }
    if (t.matches('input.plug-input[data-plug-key]') && id) {
      const s = byId(id)?.settings.find((x) => x.key === t.dataset.plugKey);
      if ((s?.type === 'secret' || s?.secret) && !t.value) return;
      saveValue(id, t.dataset.plugKey, t.value.trim() || null);
    }
  });
  document.addEventListener('keydown', (e) => {
    if (P.review && e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); closeReview(); }
    if (e.key === 'Enter' && e.target.matches?.('input.plug-input[data-plug-key]')) e.target.blur();
  }, true);
  document.addEventListener('submit', (e) => {
    const form = e.target.closest?.('[data-plug-form]');
    if (!form) return;
    e.preventDefault();
    const at = new FormData(form).get('at');
    if (at && !P.busy) lookAt(at);
  });
  // A .stillplugin dropped anywhere on the section.
  let depth = 0;
  document.addEventListener('dragenter', (e) => {
    const s = e.target.closest?.('[data-plugins]');
    if (!s || !e.dataTransfer?.types?.includes('Files')) return;
    depth++;
    s.classList.add('st-drop-on');
  });
  document.addEventListener('dragleave', (e) => {
    const s = e.target.closest?.('[data-plugins]');
    if (!s) return;
    if (--depth <= 0) { depth = 0; s.classList.remove('st-drop-on'); }
  });
  document.addEventListener('dragover', (e) => { if (e.target.closest?.('[data-plugins]')) { e.preventDefault(); e.stopPropagation(); } }, true);
  document.addEventListener('drop', (e) => {
    const s = e.target.closest?.('[data-plugins]');
    if (!s) return;
    e.preventDefault();
    e.stopPropagation();
    depth = 0;
    s.classList.remove('st-drop-on');
    takeFile(e.dataTransfer?.files?.[0]);
  }, true);

  /** The sign-in window, from outside Settings (a song the service keeps for signed-in adults). False where there is none. */
  async function signInSource(id) {
    if (!desk) return false;
    if (!P.list) await load();
    const p = byId(id);
    if (!supportsAccount(p) || !p.enabled) { toast(W.ytEnable); return false; }
    await signIn(p);
    return true;
  }
  return { section, load, paint, signInSource, get list() { return P.list; }, reviewOpen: () => !!P.review };
}
