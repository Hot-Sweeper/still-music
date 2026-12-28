// Extended manual audit: three real screenshots isolate glyph ink from its own surface, including
// text and native input thumbs. Used by the broad walk; the quick regression stays in centre.test.mjs.
import { pixels } from './centre-pixels.mjs';

export async function auditPage(app, label, attempt = 0) {
  await app.run(async () => { await document.fonts.ready; for (const a of document.getAnimations()) { try { a.finish(); } catch { a.cancel(); } } });
  await app.send('DOM.enable'); await app.send('CSS.enable');
  const { root } = await app.send('DOM.getDocument');
  const { nodeIds } = await app.send('DOM.querySelectorAll', { nodeId: root.nodeId, selector: label.startsWith('cover-') ? 'button:not(.tile .fab):not(.tile .tlike),.tile,.tr,.ib,input[type="range"]' : 'button,.tile,.tr,.ib,[role="button"],input[type="range"]' });
  await Promise.all(nodeIds.map((nodeId) => app.send('CSS.forcePseudoState', { nodeId, forcedPseudoClasses: ['hover'] }).catch(() => {})));
  await app.run(() => new Promise((r) => requestAnimationFrame(() => requestAnimationFrame(r))));
  const items = await app.run(() => {
    const rect = (r) => ({ x: r.x, y: r.y, width: r.width, height: r.height });
    const visible = (e) => { const r = e.getBoundingClientRect(), c = getComputedStyle(e); if (!(r.width > 3 && r.height > 3 && r.x >= 0 && r.y >= 0 && r.right <= innerWidth && r.bottom <= innerHeight && c.visibility !== 'hidden' && +c.opacity > .9 && !e.closest('[hidden]'))) return false;
      const owner = e.closest('button,a,input,[role=button],[role=switch]');
      return [[r.x+r.width/2,r.y+Math.min(1/devicePixelRatio,r.height/4)],[r.x+r.width/2,r.bottom-Math.min(1/devicePixelRatio,r.height/4)]].every(([x,y])=>{const hit=document.elementFromPoint(x,y);return hit && (e.contains(hit)||hit===owner||hit===e||hit.contains(e)&&hit!==document.body&&hit!==document.documentElement)}); };
    const nodes = [...document.querySelectorAll('button,span,small,b,input,.st-switch,[role=button],.top-control,.menu svg,.st-review svg,.toast svg')].filter(visible);
    const out = [];
    for (const e of nodes) {
      const r = e.getBoundingClientRect(), c = getComputedStyle(e), text = e.textContent.trim(), slot = e.matches('svg');
      if (slot && e.parentElement.closest('[data-ink-audit]')) continue;
      if (r.width > 340 && !e.matches('input[type="range"]') || r.height > 340 || e.querySelector('img,canvas,input,button') || e.matches('input:not([type="range"]):not([type="checkbox"])')) continue;
      const svg = slot ? [e] : [...e.querySelectorAll('svg')].filter(visible), input = e.matches('input[type="range"]') ? 'slider' : e.matches('input[type="checkbox"],.st-switch') ? 'switch' : '';
      if (svg.length > 1 || (svg.length && text) || (!svg.length && !input && (!text || text.length > 24))) continue;
      const pseudo = getComputedStyle(e, '::before');
      const pseudoShape = !['none', 'normal'].includes(pseudo.content) && (pseudo.backgroundImage !== 'none' || !/(?:rgba\([^)]*, 0\)|transparent)/.test(pseudo.backgroundColor));
      if (!input && !slot && !pseudoShape && c.backgroundImage === 'none' && /(?:rgba\([^)]*, 0\)|transparent)/.test(c.backgroundColor) && (!parseFloat(c.borderWidth) || /(?:rgba\([^)]*, 0\)|transparent)/.test(c.borderColor))) continue;
      const id = out.length; e.dataset.inkAudit = id;
      const knob = e.querySelector('.st-switch-knob');
      const glyph = svg[0] || knob || e.querySelector(':scope > .st-ink-label');
      out.push({ id, kind: slot ? 'slot' : input || (svg.length ? 'svg' : 'text'), name: `${e.tagName}.${e.className} ${text || svg[0]?.querySelector('use')?.getAttribute('href') || e.getAttribute('aria-label') || ''}`.slice(0, 150),
        rect: rect(r), glyph: rect(glyph?.getBoundingClientRect() || r), checked: e.checked || e.getAttribute('aria-checked') === 'true' || e.parentElement.getAttribute('aria-checked') === 'true',
        font: c.font, family: c.fontFamily, fontSize: c.fontSize, weight: c.fontWeight, lineHeight: c.lineHeight, html: e.outerHTML.slice(0, 900), style: e.getAttribute('style'), opacity: e.style.getPropertyValue('opacity'), opacityPriority: e.style.getPropertyPriority('opacity'), glyphStyle: glyph?.getAttribute('style'), dpr: devicePixelRatio });
    }
    window.__inkAuditItems = out;
    return out;
  });
  const shot = async () => pixels((await app.send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: false })).data);
  const settle = () => app.run(() => new Promise((r) => requestAnimationFrame(() => requestAnimationFrame(r))));
  await settle(); const a = await shot();
  await app.run(() => {
    const style = document.createElement('style'); style.id = 'ink-audit-hide';
    style.textContent = '[data-ink-audit].st-switch{--st-knob-alpha:0!important}[data-ink-audit]{-webkit-text-fill-color:transparent!important}svg[data-ink-audit],[data-ink-audit] svg,[data-ink-audit] .st-switch-knob{visibility:hidden!important}input[data-ink-audit]::-webkit-slider-thumb,input[data-ink-audit].switch::before{opacity:0!important}';
    document.head.append(style);
  });
  await settle(); const b = await shot();
  await app.run(() => { for (const e of document.querySelectorAll('[data-ink-audit]')) e.style.setProperty('opacity', '0', 'important'); });
  await settle(); const c = await shot();
  const bounds = (first, second, rect, dpr, positive = false) => {
    let l = Infinity, t = Infinity, r = -Infinity, b = -Infinity, mass = 0, sx = 0, sy = 0, most = 0;
    for (let y = Math.max(0, Math.floor(rect.y * dpr)); y < Math.min(first.height, Math.ceil((rect.y + rect.height) * dpr)); y++) for (let x = Math.max(0, Math.floor(rect.x * dpr)); x < Math.min(first.width, Math.ceil((rect.x + rect.width) * dpr)); x++) { const d = first.at(x, y) - second.at(x, y); most = Math.max(most, positive ? d : Math.abs(d)); }
    for (let y = Math.max(0, Math.floor(rect.y * dpr)); y < Math.min(first.height, Math.ceil((rect.y + rect.height) * dpr)); y++) for (let x = Math.max(0, Math.floor(rect.x * dpr)); x < Math.min(first.width, Math.ceil((rect.x + rect.width) * dpr)); x++) {
      const delta = first.at(x, y) - second.at(x, y), clip = Math.max(0,Math.min(x+1,(rect.x+rect.width)*dpr)-Math.max(x,rect.x*dpr))*Math.max(0,Math.min(y+1,(rect.y+rect.height)*dpr)-Math.max(y,rect.y*dpr)), w = (positive ? Math.max(0, delta) : Math.abs(delta)) * clip;
      if (w <= Math.max(1, most * .1)) continue;
      l = Math.min(l, x); t = Math.min(t, y); r = Math.max(r, x + 1); b = Math.max(b, y + 1); mass += w; sx += (x + .5) * w; sy += (y + .5) * w;
    }
    if (!mass) return null;
    const cx = sx / mass, cy = sy / mass;
    const contour = (axis) => {
      const samples = [], start = axis === 0 ? Math.max(0, Math.floor(rect.x * dpr)) : Math.max(0, Math.floor(rect.y * dpr));
      const end = axis === 0 ? Math.min(first.width, Math.ceil((rect.x + rect.width) * dpr)) : Math.min(first.height, Math.ceil((rect.y + rect.height) * dpr));
      for (let i = start; i < end; i++) {
        let v = 0;
        for (let j = -1; j <= 1; j++) { const x = axis === 0 ? i : Math.round(cx - .5) + j, y = axis === 1 ? i : Math.round(cy - .5) + j; const d = first.at(x,y) - second.at(x,y); v += positive ? Math.max(0,d) : Math.abs(d); }
        samples.push(v / 3);
      }
      const peak = Math.max(...samples); const firstAt = samples.findIndex((v) => v > peak * .005); let lastAt = samples.length - 1; while (samples[lastAt] <= peak * .005) lastAt--;
      return [start + firstAt + 1 - samples[firstAt] / peak, start + lastAt + samples[lastAt] / peak];
    };
    const h = contour(0), v = contour(1);
    return { box: [l,t,r,b], contour: [h[0],v[0],h[1],v[1]], centre: [(l+r)/2,(t+b)/2], mass: [cx,cy] };
  };
  const stable = await app.run(items => items.every(item => { const e=document.querySelector(`[data-ink-audit="${item.id}"]`);if(!e)return false;const r=e.getBoundingClientRect();return ['x','y','width','height'].every(k=>Math.abs(r[k]-item.rect[k])<.001); }), items);
  const measured = items.map((item) => {
    const inkRect = item.kind === 'text' ? {...item.glyph, x:item.rect.x, width:item.rect.width} : ['svg','slot'].includes(item.kind) ? item.glyph : item.rect;
    const foreground = bounds(a, b, inkRect, item.dpr, item.kind === 'switch');
    const surface = item.kind === 'slot' ? { box: [item.rect.x,item.rect.y,item.rect.x+item.rect.width,item.rect.y+item.rect.height].map(v=>v*item.dpr), centre: [(item.rect.x+item.rect.width/2)*item.dpr,(item.rect.y+item.rect.height/2)*item.dpr] } : bounds(b, c, item.rect, item.dpr);
    if (!foreground || !surface) return { ...item, page: label, unmeasured: !foreground ? 'no isolated foreground' : 'no isolated surface' };
    const delta = foreground.centre.map((x, i) => x - surface.centre[i]);
    let gaps;
    if (item.kind === 'switch') {
      const f = foreground.contour, s = surface.contour;
      gaps = { top: f[1] - s[1], bottom: s[3] - f[3], end: item.checked ? s[2] - f[2] : f[0] - s[0] };
    }
    const off = item.kind === 'switch' ? Math.max(...Object.values(gaps)) - Math.min(...Object.values(gaps)) > .5001 : item.kind === 'slider' ? Math.abs(delta[1]) > .5001 : delta.some((v) => Math.abs(v) > .5001);
    return { ...item, page: label, foreground, surface, delta, gaps, off };
  });
  await app.run(() => {
    document.querySelector('#ink-audit-hide')?.remove();
    for (const item of __inkAuditItems) { const e = document.querySelector(`[data-ink-audit="${item.id}"]`); if (!e) continue; if (item.opacity) e.style.setProperty('opacity', item.opacity, item.opacityPriority); else e.style.removeProperty('opacity'); e.removeAttribute('data-ink-audit'); }
  });
  await Promise.all(nodeIds.map((nodeId) => app.send('CSS.forcePseudoState', { nodeId, forcedPseudoClasses: [] }).catch(() => {})));
  if (!stable && attempt < 2) return auditPage(app, label, attempt + 1);
  return measured.map(row => ({...row, stable}));
}
