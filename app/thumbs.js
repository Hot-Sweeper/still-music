// Small copies of the covers songs carry (December 2026). A row shows its cover about 42 px wide, but
// a song's own picture is often 1,000 px or more, and every row seen kept it decoded at full size: a
// long list scrolled once held a gigabyte. Each small copy is made once, the first time a row asks for
// it, while the page has nothing else to do, and kept in a database of its own (the library's is left
// alone, so an older version still opens it). Until it is made, the row shows the song's own picture.
// Kept as bytes, not as pictures (Blobs): every Blob held open costs the app's main process a handle, and
// 2,000 of them were 55 MB there. A row's picture is made from the bytes when a row first shows it.
const NAME = 'still-music-thumbs';

const asked = (r) => new Promise((res, rej) => { r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error); });
const done = (tx) => new Promise((res, rej) => { tx.oncomplete = res; tx.onerror = tx.onabort = () => rej(tx.error || new Error('thumbs')); });

/** `px`: the width of the copies. `idle(fn)`: runs fn when the page has time. */
export function createThumbs({ px = 128, idb = globalThis.indexedDB, idle = (fn) => setTimeout(fn, 50) } = {}) {
  // song id -> { n: size of the picture it was made from, bytes (null: the picture is small already), url once shown }
  const have = new Map(), want = new Map();
  let db = null, running = false;

  async function ready() {
    try {
      db = await new Promise((res, rej) => {
        const r = idb.open(NAME, 1);
        r.onupgradeneeded = () => r.result.createObjectStore('thumbs', { keyPath: 'id' });
        r.onsuccess = () => res(r.result);
        r.onerror = () => rej(r.error);
      });
      for (const e of await asked(db.transaction('thumbs').objectStore('thumbs').getAll())) {
        if (e.px === px && 'bytes' in e) have.set(e.id, { n: e.n, bytes: e.bytes, url: null });
      }
    } catch { db = null; }
  }

  /** The small copy of a song's own picture, or null while there is none (it is asked for). */
  function url(t) {
    const cover = t?.cover;
    if (!db || !(cover instanceof Blob)) return null;
    const e = have.get(t.id);
    if (e && e.n === cover.size) return e.bytes ? (e.url ||= URL.createObjectURL(new Blob([e.bytes], { type: 'image/webp' }))) : null;
    want.set(t.id, cover);
    if (!running) { running = true; idle(work); }
    return null;
  }

  async function make(cover) {
    const bmp = await createImageBitmap(cover);
    try {
      if (bmp.width <= px * 1.5) return null;
      const h = Math.max(1, Math.round(bmp.height * px / bmp.width));
      const c = new OffscreenCanvas(px, h), g = c.getContext('2d');
      g.imageSmoothingQuality = 'high';
      g.drawImage(bmp, 0, 0, px, h);
      return await (await c.convertToBlob({ type: 'image/webp', quality: .86 })).arrayBuffer();
    } finally { bmp.close(); }
  }

  // One at a time, and only while the page has time: each needs the whole picture drawn once.
  async function work(deadline) {
    const made = [];
    for (const [id, cover] of [...want]) {
      if (made.length && !(deadline?.timeRemaining?.() > 12 && made.length < 4)) break;
      want.delete(id);
      try {
        const bytes = await make(cover);
        const old = have.get(id)?.url;
        if (old) URL.revokeObjectURL(old);
        have.set(id, { n: cover.size, bytes, url: null });
        made.push({ id, px, n: cover.size, bytes });
      } catch {}
    }
    if (made.length && db) {
      try { const tx = db.transaction('thumbs', 'readwrite'); for (const e of made) tx.objectStore('thumbs').put(e); await done(tx); } catch {}
    }
    if (want.size) idle(work); else running = false;
  }

  /** Copies of songs no longer in the library go. */
  async function keepOnly(ids) {
    if (!db) return;
    const gone = [...have.keys()].filter((id) => !ids.has(id));
    if (!gone.length) return;
    for (const id of gone) { const u = have.get(id)?.url; if (u) URL.revokeObjectURL(u); have.delete(id); }
    try { const tx = db.transaction('thumbs', 'readwrite'); for (const id of gone) tx.objectStore('thumbs').delete(id); await done(tx); } catch {}
  }

  return { ready, url, keepOnly, get size() { return have.size; } };
}
