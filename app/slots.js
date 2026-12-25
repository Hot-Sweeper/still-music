/* The parts a pack's module may draw (contracts/slots.json; still-ecosystem plans/PACK-FORMAT.md,
   Modules): the section tabs, the player bar, the full player, the now playing panel and the head of
   the library. Each stands around the app's own part, which is the default and comes back on any
   failure. A module runs in the kit's sealed frame, once this device approved it, and gets only what
   the slot's contract says. Modules run only where the host declared its guard: Electron's main
   process (slot-guard.cjs).

   createSlots({ packs, frame, states, actions }) -> { set(id, el, own), soon(), live() }
   states: { id: () => state }, read only while a module shows, so an app without one pays nothing.
   actions: { id: { name: (args) => {} } }. back(id): the app's own part shows again. */

export function createSlots({ UI, packs, frame, states, actions, back }) {
  const slots = new Map(); // id -> the kit's handle
  const live = () => [...slots].filter(([, s]) => s.mode === 'module').map(([id]) => id);
  const send = (id) => { const s = slots.get(id); if (s) s.update(states[id]()); };
  let raf = 0;
  return {
    live,
    /** Makes `el` the slot `id`; `own` (or what el already holds in .st-slot-default) is the app's own part. */
    set(id, el, own) {
      if (!UI?.slot || !packs) { if (own) el.append(own); return; }
      slots.set(id, UI.slot(el, id, {
        packs, frame, fallback: own, actions: actions[id], state: states[id](),
        // A module that just became ready gets what is true now, not what was when it was asked for.
        onChange: (mode) => { if (mode === 'module') queueMicrotask(() => send(id)); else if (slots.has(id)) back?.(id); },
      }));
    },
    /** Something a slot shows changed: once a frame, and only where a module shows. */
    soon() { raf ||= requestAnimationFrame(() => { raf = 0; live().forEach(send); }); },
  };
}

/** A song as a module sees it: words of a length its contract takes. */
const words = (s, n = 200) => String(s || '').slice(0, n);
export const songFor = (t, cover = '') => (t ? { title: words(t.title), artist: words(t.artist), album: words(t.album), cover } : null);
export const nextFor = (tracks) => tracks.filter(Boolean).slice(0, 10).map((t) => ({ title: words(t.title), artist: words(t.artist) }));

/** A small picture of a cover as text (a data address), '' when it cannot be read: a frame reaches no address of ours. */
export async function coverText(url, size = 256) {
  if (!url) return '';
  try {
    const bmp = await createImageBitmap(await (await fetch(url)).blob());
    const c = new OffscreenCanvas(size, size), k = Math.max(size / bmp.width, size / bmp.height);
    c.getContext('2d').drawImage(bmp, (size - bmp.width * k) / 2, (size - bmp.height * k) / 2, bmp.width * k, bmp.height * k);
    bmp.close();
    const bytes = new Uint8Array(await (await c.convertToBlob({ type: 'image/webp', quality: .8 })).arrayBuffer());
    let bin = '';
    for (const b of bytes) bin += String.fromCharCode(b);
    const text = `data:image/webp;base64,${btoa(bin)}`;
    return text.length <= 60000 ? text : '';
  } catch { return ''; }
}
