// Phone and computer together (Settings, Your devices): this computer as the home (desktop/home-host.js), and
// the code a phone scans to join a home. The phone's own camera opens the home's page (server/download.html),
// which installs the app or opens it with this home named; the app there asks before it connects.
import { qrSvg } from './qr.js';

const LOCAL = /^http:\/\/(127\.0\.0\.1|localhost)[:/]/;
const ELASTIC = { omega: 20, zeta: .56 }; // looser than Still's TEAR: this one is a small celebration
const DOT = 4.3; // one dot of the code, about
const WATCH_MS = 1500;

/**
 * NATIVE: the computer's bridge. home: app/home.js. W: the words `join.*`. ui: { ask (StillUI.ask), esc,
 * toast, icon }. connect(home): joins it as if found; paint(): the settings page again.
 */
export function createJoin({ NATIVE, home, W, ui, connect, paint }) {
  const here = { on: false, running: false, busy: false, error: '' };
  const canHost = !!NATIVE?.homeHere;
  if (canHost) {
    NATIVE.homeHere().then((v) => { Object.assign(here, v); paint(); }).catch(() => {});
    NATIVE.onHomeHere((v) => { Object.assign(here, v); paint(); });
  }
  async function host() {
    if (here.busy) return;
    Object.assign(here, { busy: true, error: '' });
    paint();
    const r = await NATIVE.homeHere(true).catch((e) => ({ trouble: 'start', said: e.message }));
    here.busy = false;
    if (r.trouble) { here.error = r.trouble === 'taken' ? W.taken : W.failed; return paint(); }
    here.on = !!r.own;
    await connect({ base: r.base, name: r.name });
    if (home.connected) phone();
  }
  const isHere = () => here.on && home.connected && LOCAL.test(home.conf.base);

  /** Where the phone goes: { page, login } or { trouble, … }. */
  async function address() {
    if (!LOCAL.test(home.conf.base)) return { page: `${home.conf.base}/app` };
    if (!NATIVE?.homeAddress) return { trouble: 'none' };
    const r = await NATIVE.homeAddress().catch((e) => ({ trouble: 'other', said: e.message }));
    return r.trouble ? r : { page: r.page || `${r.url}/app`, login: r.login };
  }
  const names = async () => (await home.call('/api/devices', { timeout: 6000 })).devices;

  /**
   * The sheet with the code. The title names the next step and the bright button is that step; nothing has to be
   * tried again by hand: it looks by itself whether Tailscale is there now, and whether the phone has joined.
   */
  function phone() {
    const { esc, icon } = ui;
    let open = true, timer = 0, known = null, shown = '';
    const s = ui.ask({ title: W.phone, yes: W.close, onAnswer: () => { open = false; clearTimeout(timer); } });
    const body = s.el.querySelector('.st-review-body'), foot = s.el.querySelector('.st-review-foot');
    s.el.classList.add('join-sheet');
    body.setAttribute('aria-live', 'polite');
    const later = (fn, ms) => { clearTimeout(timer); timer = setTimeout(() => open && fn(), ms); };

    /** One state. With a picture (the code, then its tick) it is a card: picture, words, a round close. Without
        one, the words and a row of buttons, where the bright one is the next step. */
    function show(key, { title, line, note = '', pic, picClass = '', rows = '', act }) {
      if (shown === key) return;
      shown = key;
      const card = pic != null;
      s.el.classList.toggle('is-card', card);
      const words = `<div class="join-words"><h2>${esc(title)}</h2><p>${esc(line)}</p>${note ? `<p>${esc(note)}</p>` : ''}</div>`;
      body.innerHTML = card ? `<div class="join-pic ${picClass}">${pic}</div>${words}` : `${words}${rows}`;
      foot.innerHTML = card ? `<button class="st-icon-btn join-close" type="button" data-first aria-label="${esc(W.close)}" title="${esc(W.close)}">${icon('close')}</button>`
        : `<button class="st-pill" type="button">${esc(W.close)}</button>${act?.run ? `<button class="st-pill st-primary" type="button" data-act="step" data-first>${esc(act.name)}</button>` : ''}`;
      const across = picClass === 'is-code' && body.querySelector('svg').viewBox.baseVal.width;
      if (across) {
        // A dot is a whole number of the screen's pixels, so all of them come out the same.
        const px = window.devicePixelRatio || 1;
        s.el.style.setProperty('--across', across);
        s.el.style.setProperty('--dot', `${Math.max(1, Math.round(DOT * px)) / px}px`);
      }
      const step = foot.querySelector('[data-act=step]');
      // The kit's foot closes on every button; a step stays here.
      step?.addEventListener('click', (e) => { e.stopPropagation(); act.run(step); });
      (step || foot.querySelector('button')).focus({ preventScroll: true });
    }
    /** The card's size and its tile's, in px. */
    const shape = () => {
      const pic = s.el.querySelector('.join-pic');
      return { width: s.el.offsetWidth, tile: pic.offsetWidth, round: s.el.classList.contains('is-done') ? pic.offsetWidth / 2 : 6 * parseFloat(s.el.style.getPropertyValue('--dot')) };
    };
    /** From one shape to the other on one spring: tile, card and close button keep their common centre all the way. */
    function spring(from, to) {
      const set = (p) => {
        const at = (k) => from[k] + (to[k] - from[k]) * p;
        s.el.style.width = `${at('width')}px`;
        s.el.style.setProperty('--tile', `${at('tile')}px`);
        // Rounder as it gets smaller, ahead of the size: it is a circle well before it is small.
        const share = (v) => v.round / v.tile, early = Math.min(1, Math.max(0, p) * 1.7);
        s.el.style.setProperty('--tile-r', `${at('tile') * Math.min(.5, share(from) + (share(to) - share(from)) * early)}px`);
      };
      set(0);
      s.el.classList.add('is-moving');
      // It takes a breath first (the speed it starts with goes the other way).
      window.StillUI.spring(0, 100, -450, ELASTIC, (x) => set(x / 100), () => { s.el.classList.remove('is-moving'); s.el.style.width = ''; for (const k of ['--tile', '--tile-r']) s.el.style.removeProperty(k); });
    }
    const row = (ic, title, line) => `<div class="st-settings-row st-info join-row"><span class="join-ic">${icon(ic)}</span><span><strong>${esc(title)}</strong><small>${esc(line)}</small></span></div>`;
    const go = (page) => () => window.open(page, '_blank', 'noopener');

    function trouble(r) {
      const page = /^https:\/\//.test(r.url || '') ? r.url : '';
      const both = (line) => `<div class="join-rows">${row('computer', W.thisComputer, line)}${row('phone', W.yourPhone, W.phoneToo)}</div>`;
      if (r.trouble === 'none') show('none', { title: W.noneTitle, line: W.none, rows: both(W.noneHere), act: { name: W.getTailscale, run: go('https://tailscale.com/download') } });
      else if (r.trouble === 'login') show(`login${page}`, { title: W.loginTitle, line: W.login, rows: both(W.loginHere), act: page && { name: W.signIn, run: go(page) } });
      else if (r.trouble === 'off') show('off', { title: W.offTitle, line: W.off, rows: both(W.offHere) });
      else if (r.trouble === 'https') show('https', { title: W.httpsTitle, line: W.https, act: { name: W.openPage, run: go(page) } });
      else if (r.trouble === 'rights') {
        show('rights', { title: W.rightsTitle, line: W.rights, rows: `<code class="join-run">${esc(r.run)}</code>`,
          act: { name: W.copy, run: (b) => navigator.clipboard.writeText(r.run).then(() => { b.textContent = W.copied; }) } });
      } else return show('other', { title: W.failedTitle, line: r.trouble === 'taken' ? W.taken : r.said ? W.said(r.said) : W.failed, act: { name: W.again, run: () => { shown = ''; start(); } } });
      // Done outside this window: it goes on from here by itself.
      later(start, r.trouble === 'https' ? 6000 : 2500);
    }
    async function start() {
      clearTimeout(timer);
      if (!shown) show('asking', { title: W.scanTitle, line: W.scan, pic: '', picClass: 'is-waiting' });
      const r = await address();
      if (!open) return;
      if (r.trouble) return trouble(r);
      show('code', { title: W.scanTitle, line: W.scan, note: r.login ? W.needsAs(r.login) : W.needs, pic: `<span role="img" aria-label="${esc(W.codeLabel)}" title="${esc(r.page)}">${qrSvg(r.page)}</span>`, picClass: 'is-code' });
      watch();
    }
    async function watch() {
      try {
        const now = await names();
        if (!open) return;
        if (!known) known = new Set(now.map((d) => `${d.device}|${d.at}`));
        const came = now.find((d) => !d.you && !known.has(`${d.device}|${d.at}`));
        if (came) {
          // The code is drawn into the middle of its tile, which turns green (app.css).
          const still = matchMedia('(prefers-reduced-motion: reduce)').matches;
          body.querySelector('.is-code').classList.add('is-going');
          await new Promise((r) => setTimeout(r, still ? 0 : 240));
          if (!open) return;
          const was = shape();
          show('joined', { title: W.joined(came.device), line: W.joinedNote, picClass: 'is-in',
            pic: '<svg viewBox="0 0 24 24" aria-hidden="true"><path class="code-tick" pathLength="1" d="m6 12.6 4 4 8-8.4"/></svg>' });
          s.el.classList.add('is-done');
          if (!still) spring(was, shape());
          return window.StillUI?.haptic?.('confirm');
        }
      } catch { /* away for a moment, or a home that does not tell yet: the code works all the same */ }
      later(watch, WATCH_MS);
    }
    start();
    return s;
  }

  return {
    here, canHost, isHere, phone, host,
    /** Off, once the Undo of it has gone (app.js, leftForGood). */
    stop: async () => { here.on = false; await NATIVE.homeHere(false).catch(() => {}); paint(); },
    phoneRow: () => ({ key: 'home-phone', kind: 'action', title: W.phone, note: W.phoneNote, run: phone, icon: ui.icon('phone') }),
    hostRow: () => ({ key: 'home-host', kind: 'action', title: W.here, note: here.error || (here.busy ? W.starting : W.hereNote), run: host, icon: ui.icon('computer'), busy: here.busy }),
  };
}
