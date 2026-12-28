// Chromium rounds an SVG root's paint origin on the window's layout grid, before device scaling.
// A CSS disc keeps its fractional origin. Move their common parent onto that grid, never the glyph
// alone: equal centres then remain equal at fractional device scales and under a centred press.
export function controlOffset(origin, zoom = 1) {
  return (Math.round(origin * zoom) - origin * zoom) / zoom;
}

export function centreControls(desktop) {
  const controls = new Set(), dirty = new Set(), offsets = new WeakMap(), frames = new WeakMap(), labels = new WeakMap();
  const anchors = new WeakMap(), watched = new WeakSet(), moving = new WeakSet();
  const selector = '.lib-sort,.ib,.pb,.ra,.cover.icon,.toast-badge,.tlike,.top-control,.st-settings-close,.st-icon-btn,.st-ink-only,.st-switch,.menu svg,.st-review svg,.toast svg';
  const textSelector = '.chip,.st-chip,.btn,.st-pill,.toast-act,.cover,.count,.badge,.explicit,.xp';
  // Repeated rows already use the same CSS grid. Never enter their DOM, even on a full pass.
  const repeated = '.tracks,.lib-list,.tr,.li,.mrow-w,.mrow';
  const navigation = '.li[href="#/liked"],.li[href="#/songs"],.li[href="#/wanted"],.li-add';
  const inRows = node => node.closest(repeated) && !node.closest(navigation);
  const volatile = '.time,.np-times,.mark-host,.mark-bars,.eq,.np-bg,.np-art,.np-titles,.p-meta,.mq,.range';
  const changingClass = /^(on|off|playing|current|starting|busy|pop|unpop|bar-open|gear-keep|live|live-mark|mark-still|bars-rest|bars-cover|side-entering|side-closing)$/;
  const classKey = value => (value || '').split(/\s+/).filter(c => c && !changingClass.test(c)).join(' ');
  const resting = () => document.hidden || document.documentElement.classList.contains('bars-rest');
  let frame = 0, full = false, fontEpoch = 0;
  const root = document.documentElement;
  const fontStyle = () => [...root.style].filter(p => /font|type|density|gap|control/.test(p)).map(p => `${p}:${root.style.getPropertyValue(p)}`).join(';');
  let rootClass = classKey(root.className), type = fontStyle();
  const zoomValue = () => desktop?.layoutZoom?.() || 1;
  function collect(node, into = dirty) {
    if (node?.nodeType !== 1 || !node.matches('.lib-list') && inRows(node)) return;
    function visit(el) {
      if (el.hidden || el.inert) return;
      if (el.matches('.lib-list')) {
        // Visit only the fixed collection links and Add, independent of playlist length.
        let child = el.firstElementChild;
        for (let i = 0; i < 3 && child; i++, child = child.nextElementSibling) if (child.matches(navigation)) visit(child);
        if (el.lastElementChild?.matches('.li-add')) visit(el.lastElementChild);
        return;
      }
      if (el.matches(volatile) || el.matches(repeated) && !el.matches(navigation)) return;
      if (el.matches('input.switch')) el.classList.add('st-switch');
      const text = el.matches(textSelector) && (!el.children.length || el.firstElementChild?.classList.contains('st-ink-label')) && el.textContent.trim();
      if (el.matches(selector) || text) { controls.add(el); into.add(el); return; }
      if (el.matches('svg,.cover,canvas,img')) return;
      for (let child = el.firstElementChild; child; child = child.nextElementSibling) visit(child);
    }
    visit(node);
  }
  function queue() {
    if (resting()) { if (frame) cancelAnimationFrame(frame); frame = 0; return; }
    if (!frame && (full || dirty.size)) {
      // Let the page's own render complete its layout first. A read here must not lay out 2,000 rows.
      frame = requestAnimationFrame(function afterLayout() { frame = requestAnimationFrame(measure); });
    }
  }
  function refresh(fonts = false) {
    if (fonts) fontEpoch++;
    const zoom = String(zoomValue());
    if (root.style.getPropertyValue('--st-layout-zoom') !== zoom) root.style.setProperty('--st-layout-zoom', zoom);
    full = true; queue();
  }
  function unchanged(box) {
    const prior = anchors.get(box);
    if (!prior) return false;
    const r = box.getBoundingClientRect();
    return Math.abs(r.x + r.width / 2 - prior[0]) < .02 && Math.abs(r.y + r.height / 2 - prior[1]) < .02;
  }
  function ended(target) {
    if (target?.nodeType !== 1 || target.closest(repeated + ',' + volatile)) return;
    const box = target.closest(selector);
    if (box) { if (controls.has(box) && !unchanged(box)) dirty.add(box); }
    else for (const control of controls) if (control.isConnected && target.contains(control) && !unchanged(control)) dirty.add(control);
    queue();
  }
  // Observe only a control's own geometry animations, never document.getAnimations().
  function watch(target) {
    for (const a of target.getAnimations()) {
      if (watched.has(a) || a.playState !== 'running' || !a.effect?.getKeyframes().some(f => 'transform' in f || 'scale' in f || 'translate' in f)) continue;
      watched.add(a); moving.add(target);
      a.finished.catch(() => {}).then(() => { moving.delete(target); ended(target); });
    }
  }
  function measure() {
    frame = 0;
    if (resting()) return;
    if (full) { for (const box of controls) if (!box.isConnected) controls.delete(box); collect(document.body); full = false; }
    const boxes = [...dirty]; dirty.clear();
    const zoom = zoomValue(), origin = value => Math.round(value * zoom * 64) / (zoom * 64);
    const prepare = [], resets = [], eligible = [], contexts = new Set();
    // Wrap and trim new labels before reading any geometry. Interleaving these writes with
    // getBoundingClientRect would lay the same shelf out again for each label.
    const text = boxes.filter(box => box.isConnected && !box.closest('[hidden],[inert]') && box.matches(textSelector) &&
      (box.firstElementChild?.classList.contains('st-ink-label') || !box.children.length && box.textContent.trim())).map(box => {
      const c = getComputedStyle(box);
      return [box, `${fontEpoch}:${box.textContent}:${c.fontFamily}:${c.fontSize}:${c.fontWeight}:${c.fontStyle}:${c.letterSpacing}`];
    });
    for (const [box, key] of text) if (labels.get(box) !== key) { window.StillUI?.inkLabel?.(box); labels.set(box, key); }
    for (const box of boxes) {
      if (!box.isConnected) { controls.delete(box); continue; }
      if (box.closest('[hidden],[inert]') || box.matches(':active')) continue;
      const context = box.closest('.tile,.quick,.top-card,.hero,.np,.toast,.st-sheet,.top-control');
      if (context) contexts.add(context);
      const before = box.getBoundingClientRect();
      if (!before.width || !before.height) continue;
      const c = getComputedStyle(box);
      const glyph = box.matches('svg,.st-switch') ? box : box.querySelector('svg,.st-switch-knob,.st-ink-label');
      if (!glyph) continue;
      if (!['none', '1'].includes(c.scale)) continue;
      const mode = c.position === 'absolute'
        ? box.matches('.tlike') ? 'left-top' : box.matches('.tile .fab,.toast-badge,.np-meta .ib') ? 'right-bottom' : null
        : ['static', 'relative'].includes(c.position) ? 'relative' : null;
      if (!mode) continue;
      eligible.push({ box, glyph, mode, before });
      if (!glyph.matches('svg')) continue;
      const key = `${zoom}:${fontEpoch}:${classKey(box.getAttribute('class'))}:${c.width}:${c.height}`;
      let saved = frames.get(glyph);
      if (saved?.key === key && glyph.hasAttribute('data-native-viewport') && glyph.style.width === saved.appliedWidth) continue;
      if (!saved || !glyph.hasAttribute('data-native-viewport')) {
        if ((glyph.getAttribute('viewBox') || '').trim() !== '0 0 24 24') continue;
        saved = { width: glyph.style.width, height: glyph.style.height };
      } else resets.push([glyph, saved]);
      prepare.push([glyph, saved, key]);
    }
    for (const context of contexts) watch(context);
    // A brand new SVG already has its original viewport. Reset changed old ones in one write batch.
    for (const [svg, saved] of resets) {
      if (saved.width) svg.style.width = saved.width; else svg.style.removeProperty('width');
      if (saved.height) svg.style.height = saved.height; else svg.style.removeProperty('height');
      svg.setAttribute('viewBox', '0 0 24 24');
    }
    const sizes = prepare.map(([svg, saved, key]) => { const c = getComputedStyle(svg); return [svg, saved, key, parseFloat(c.width), parseFloat(c.height)]; });
    for (const [svg, saved, key, w, h] of sizes) {
      if (!(w > 0) || Math.abs(w - h) > .05) continue;
      const size = Math.round(w * zoom) / zoom, vb = 24 * size / w, edge = (24 - vb) / 2;
      svg.style.width = svg.style.height = `${size}px`;
      svg.setAttribute('viewBox', `${edge} ${edge} ${vb} ${vb}`);
      for (const use of svg.querySelectorAll(':scope > use')) { use.setAttribute('width', '24'); use.setAttribute('height', '24'); }
      svg.dataset.nativeViewport = '';
      frames.set(svg, { ...saved, key, appliedWidth: svg.style.width });
    }
    const updates = [], movingContexts = [...contexts].filter(p => moving.has(p));
    for (const item of eligible) {
      const { box, glyph, mode } = item;
      if (moving.has(box) || movingContexts.some(p => p.contains(box))) continue;
      const before = box.matches('svg') && prepare.length ? box.getBoundingClientRect() : item.before;
      const r = glyph.getBoundingClientRect();
      if (!r.width || !r.height) continue;
      const old = box.hasAttribute('data-centred') && box.style.getPropertyValue('--centre-x') ? offsets.get(box) || [0, 0] : [0, 0];
      const x = `${controlOffset(origin(r.x - old[0]), zoom)}px`, y = `${controlOffset(origin((glyph.matches('.st-ink-label') ? r.bottom : r.y) - old[1]), zoom)}px`;
      if (box.dataset.centred !== mode || box.style.getPropertyValue('--centre-x') !== x || box.style.getPropertyValue('--centre-y') !== y) updates.push({ box, x, y, mode, before, old });
      else anchors.set(box, [before.x + before.width / 2, before.y + before.height / 2]);
    }
    for (const { box, x, y, mode } of updates) {
      box.dataset.centred = mode; box.style.setProperty('--centre-x', x); box.style.setProperty('--centre-y', y);
    }
    for (const { box, before, old } of updates) {
      const after = box.getBoundingClientRect();
      offsets.set(box, [old[0] + after.x - before.x, old[1] + after.y - before.y]);
      anchors.set(box, [after.x + after.width / 2, after.y + after.height / 2]);
    }
    observer.takeRecords();
  }
  const observer = new MutationObserver(records => {
    if (records.some(r => r.removedNodes.length)) for (const box of controls) if (!box.isConnected) controls.delete(box);
    for (const r of records) {
      const target = r.target.nodeType === 1 ? r.target : r.target.parentElement;
      if (!target) continue;
      if (target.matches('.lib-list') && r.type === 'childList') {
        for (const node of r.addedNodes) if (node.nodeType === 1 && node.matches(navigation)) collect(node);
        continue;
      }
      if (inRows(target) || target.closest(volatile)) continue;
      // A glyph's paths can morph or be replaced without moving its viewport. Keep a new
      // sprite use in the existing 24 grid, but never schedule layout for a paint-only change.
      if (r.type !== 'attributes' && target instanceof SVGElement) {
        if (target.matches('svg[data-native-viewport]')) for (const use of r.addedNodes) if (use.nodeType === 1 && use.localName === 'use') {
          use.setAttribute('width', '24'); use.setAttribute('height', '24');
        }
        continue;
      }
      if (r.type === 'attributes') {
        if (r.oldValue === target.getAttribute(r.attributeName)) continue;
        if (r.attributeName === 'class') {
          if (classKey(r.oldValue) === classKey(target.getAttribute('class'))) continue;
          if (target.id === 'app') { refresh(); continue; }
          if (!controls.has(target) && !target.matches('.np,.st-settings,.st-more')) continue;
        }
        if (r.attributeName.startsWith('data-') && r.attributeName !== 'data-centred') { refresh(); continue; }
        collect(target);
      } else {
        const box = target.closest(selector + ',' + textSelector);
        if (box) collect(box.closest('.lib-filter') || box.closest('.st-chips,.btns,.actions,.p-ctl,.np-ctl') || box);
        for (const node of r.addedNodes || []) collect(node);
      }
    }
    queue();
  });
  observer.observe(document.body, { childList: true, subtree: true, characterData: true, attributes: true, attributeOldValue: true,
    attributeFilter: ['class','hidden','inert','open','data-centred','data-player','data-lib-side','data-side-side','data-lib-view'] });
  const resize = new ResizeObserver(() => refresh());
  for (const id of ['lib','view','side','player']) { const el = document.getElementById(id); if (el) resize.observe(el); }
  resize.observe(document.body);
  window.addEventListener('resize', () => refresh());
  window.addEventListener('hashchange', () => refresh());
  document.addEventListener('visibilitychange', () => refresh());
  document.fonts.addEventListener('loadingdone', () => refresh(true));
  new MutationObserver(() => {
    const next = classKey(root.className), nextType = fontStyle();
    if (next !== rootClass || nextType !== type) { rootClass = next; type = nextType; refresh(true); }
    else if (!resting() && (full || dirty.size)) queue();
    else if (resting()) queue();
  }).observe(root, { attributes: true, attributeFilter: ['style','class'] });
  document.addEventListener('transitionend', e => {
    if (['transform','scale','translate'].includes(e.propertyName)) ended(e.target);
  });
  document.addEventListener('animationstart', e => {
    if (!e.target.closest(repeated + ',' + volatile) && (e.target.closest(selector) || e.target.matches('.tile,.quick,.top-card,.hero,.np,.toast,.st-sheet'))) watch(e.target);
  });
  const watchScale = () => {
    refresh(true);
    matchMedia(`(resolution: ${devicePixelRatio}dppx)`).addEventListener('change', watchScale, { once: true });
  };
  watchScale(); desktop?.onSize?.(() => refresh(true));
  const cue = target => {
    const box = target.closest?.('[data-cmd="prev"],[data-cmd="next"],[data-cmd="back"],[data-cmd="forward"]');
    if (box) directionCue(box, matchMedia('(prefers-reduced-motion: reduce)').matches);
  };
  document.addEventListener('pointerdown', e => { if (e.button === 0) cue(e.target); });
  document.addEventListener('keydown', e => { if (!e.repeat && ['Enter',' '].includes(e.key)) cue(e.target); });
  refresh();
}

const cues = new WeakMap();
/** Each press starts one complete cue. Release never strands it; another press replaces it. */
export function directionCue(box, reduced = false) {
  const svg = box?.querySelector('svg.ic');
  if (!svg || box.disabled) return;
  cues.get(svg)?.cancel();
  if (reduced) return;
  const x = ['prev', 'back'].includes(box.dataset.cmd) ? -1.5 : 1.5;
  const ease = getComputedStyle(document.documentElement).getPropertyValue('--ease-out').trim();
  const cue = svg.animate([{ translate: '0px 0px' }, { translate: `${x}px 0px`, offset: .35 }, { translate: '0px 0px' }], { duration: 240, easing: ease || 'ease-out' });
  cues.set(svg, cue);
  cue.onfinish = () => { cue.cancel(); if (cues.get(svg) === cue) cues.delete(svg); };
}
