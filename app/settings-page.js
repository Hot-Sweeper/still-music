/* Settings: the kit's one page (StillUI.settingsPage; still-ecosystem DESIGN.md, The Settings page) with
   Music's own groups in front, and the pages its longer groups open. The kit names, orders and draws
   everything shared; app.js says what Music's own rows are, as data:

     { key, kind, title, note, … }
       switch   on, set(on), off          chips   choices, value, set(value)
       slider   min, max, step, value, usual, format, set(value)
       action   run(), busy, icon         info    only reports
       update   the kit's update row (icon, label, onAction, checking, …)
       own      make(): an element of Music's own, paint(el)

   A group is { id, title, rows: () => specs, fixed }. `fixed`: kit elements that stand first. Whatever
   changes, paint() asks every group again and changes in place only what differs, so a row under the
   finger, the focus and the scroll stay. Nothing here knows what a row is about. */

const say = (row, sel, text) => {
  const el = row.querySelector(sel);
  if (el && text != null && el.textContent !== text) el.textContent = text;
};

const KINDS = {
  switch: {
    make: (UI, s, now) => UI.switchRow({ title: s.title, note: s.note, checked: s.on, disabled: s.off, onChange: (on) => now().set(on) }),
    paint(el, s) {
      if (!el.querySelector('.st-dragging')) el.setAttribute('aria-checked', String(!!s.on));
      if (s.off) el.setAttribute('aria-disabled', 'true'); else el.removeAttribute('aria-disabled');
    },
  },
  action: {
    make(UI, s, now) {
      const el = UI.actionRow({ title: s.title, note: s.note, run: () => now().run() });
      if (s.icon) { el.lastElementChild.outerHTML = s.icon; el.classList.add('set-works'); }
      return el;
    },
    paint(el, s, was) {
      el.toggleAttribute('data-busy', !!s.busy);
      if (s.icon && s.icon !== was.icon) el.lastElementChild.outerHTML = s.icon;
    },
  },
  info: { make: (UI, s) => UI.infoRow({ title: s.title, note: s.note }) },
  chips: {
    make: (UI, s, now) => UI.chipsRow({ title: s.title, note: s.note, choices: s.choices, value: s.value, onChange: (v) => now().set(v) }),
    paint(el, s, was) { if (s.value !== was.value) el.setValue(s.value); },
  },
  slider: {
    make: (UI, s, now) => UI.sliderRow({ title: s.title, note: s.note, min: s.min, max: s.max, step: s.step, value: s.value, defaultValue: s.usual, format: s.format, onChange: (v) => now().set(v) }),
    paint(el, s, was) { if (s.value !== was.value) el.setValue(s.value); },
  },
  update: { make: (UI, s) => UI.updateRow(s), paint(el, s) { el.setUpdate(s); } },
  own: { make: (UI, s) => s.make(), paint(el, s) { s.paint?.(el); } },
};

/**
 * UI: window.StillUI. host(): where the open page stands. main(): what settingsPage takes, with Music's
 * groups, theme rows and more rows as { rows: () => specs }. pages[name](): a page of its own as
 * { title, groups, el, trusted } (el: a whole element, such as the Packs page; trusted: always in Still's
 * own look, whatever pack is on), or null when there is nothing on it now.
 */
export function createSettings({ UI, host, main, pages, back, backLabel, gone }) {
  let live = []; // the groups on screen: { id, title, rows, map, box, head }
  let shape = '', open = null, page = null;

  const row = (spec) => {
    const r = { kind: spec.kind, spec };
    r.el = KINDS[spec.kind].make(UI, spec, () => r.spec);
    r.el.dataset.row = spec.key;
    KINDS[spec.kind].paint?.(r.el, spec, spec);
    return r;
  };
  const change = (r, spec) => {
    const was = r.spec;
    r.spec = spec;
    if (spec.kind !== 'own' && spec.kind !== 'update') {
      say(r.el, 'strong', spec.title);
      if (was.note !== spec.note) say(r.el, 'small', spec.note);
    }
    KINDS[spec.kind].paint?.(r.el, spec, was);
  };
  /** A group's rows for the kit, watched from now on. */
  const watch = (g) => {
    const map = new Map(g.rows().filter(Boolean).map((s) => [s.key, row(s)]));
    live.push({ ...g, map });
    return [...(g.fixed?.() || []), ...[...map.values()].map((r) => r.el)];
  };
  const group = (g) => ({ id: g.id, title: g.title, rows: watch(g) });
  /** What only a new build can show: which page it is and which groups have anything in them. */
  const shapeOf = (sub, d) => [sub, d.shape || '', ...[...(d.groups || []), d.theme, d.more].filter(Boolean).map((g) => `${g.id}:${g.fixed || g.rows().some(Boolean) ? 1 : 0}`)].join('|');
  const data = (sub) => (sub ? pages[sub]?.() : main());

  function build(sub, d) {
    live = [];
    page = null;
    if (d.el) return d.el();
    const groups = d.groups.map(group).filter((g) => g.rows.length);
    if (!sub) return (page = UI.settingsPage({ ...d.page, groups, theme: { rows: watch(d.theme) }, more: watch(d.more) }));
    const el = UI.settings({ title: d.title, closeLabel: backLabel, onClose: back, groups });
    if (d.trusted) UI.trusted(el.querySelector('.st-settings-body'));
    if (d.tail) el.querySelector('.st-settings-body').append(d.tail());
    return el;
  }

  /** Puts the page of this address on screen, or brings the one that is there up to date. */
  function mount(sub = '') {
    const at = host();
    if (!at) return;
    const d = data(sub);
    if (!d) return gone();
    const now = shapeOf(sub, d);
    if (at.firstElementChild && open === sub && shape === now) return paint(d);
    [open, shape] = [sub, now];
    at.replaceChildren(build(sub, d));
  }
  function paint(d = null) {
    if (!host()?.firstElementChild) return;
    d ||= data(open);
    if (!d) return gone();
    if (shapeOf(open, d) !== shape) return mount(open);
    if (d.page?.updates.row) page.updateRow.setUpdate(d.page.updates.row);
    const fresh = [...(d.groups || []), d.theme, d.more].filter(Boolean);
    for (const g of live) {
      const want = fresh.find((x) => x.id === g.id);
      if (want) follow(g, want.rows().filter(Boolean));
    }
  }
  function follow(g, specs) {
    const first = [...g.map.values()][0]?.el;
    if (first) { g.box = first.parentElement; g.head = first.previousElementSibling; }
    if (!g.box) return;
    const next = new Map();
    for (const s of specs) {
      const has = g.map.get(s.key);
      if (has?.kind === s.kind) { change(has, s); next.set(s.key, has); } else next.set(s.key, row(s));
    }
    for (const [k, r] of g.map) if (next.get(k) !== r) r.el.remove();
    let at = g.head ? g.head.nextElementSibling : g.box.firstElementChild;
    for (const r of next.values()) {
      if (at === r.el) at = at.nextElementSibling;
      else g.box.insertBefore(r.el, at);
    }
    g.map = next;
  }
  return { mount, paint: () => paint(), get page() { return page; } };
}
