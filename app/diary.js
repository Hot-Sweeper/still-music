// Every touch, kept (docs/signals.md, "The diary"; December 2026: "it should really collect data, every
// single interaction, every little one"). One row a touch, [at, kind, song or null, details or null], in a
// database of its own on this device: the library's is left alone, so an older version still opens it. Only
// while Learn what I like is on; turned off, everything is deleted. Never sent anywhere.
const NAME = 'still-music-diary', DAY = 864e5;
/** Kept this long and this many: about 100 bytes a row. */
export const DAYS = 400, ROWS = 300000;

const done = (tx) => new Promise((res, rej) => { tx.oncomplete = res; tx.onerror = tx.onabort = () => rej(tx.error || new Error('diary')); });
const asked = (r) => new Promise((res, rej) => { r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error); });

/** `on()`: learning is on. `idb`: the window's database. Without one it keeps nothing and says so with 0 rows. */
export function createDiary({ on = () => true, idb = globalThis.indexedDB, now = Date.now, wait = 4000 } = {}) {
  let waiting = [], timer = 0, opened = null, last = 0, count = 0;
  function open() {
    return opened ||= new Promise((res, rej) => {
      if (!idb) return rej(new Error('no database'));
      const r = idb.open(NAME, 1);
      r.onupgradeneeded = () => r.result.createObjectStore('rows');
      r.onsuccess = () => res(r.result);
      r.onerror = () => rej(r.error);
    });
  }
  // The key is the time, a hair later for rows of the same millisecond, so rows lie in order.
  const keyOf = (at) => (last = at > last ? at : last + .01);
  async function flush() {
    clearTimeout(timer);
    timer = 0;
    if (!waiting.length) return;
    const rows = waiting;
    waiting = [];
    try {
      const tx = (await open()).transaction('rows', 'readwrite'), s = tx.objectStore('rows');
      for (const [k, row] of rows) s.put(row, k);
      await done(tx);
      count += rows.length;
    } catch (err) { console.warn('diary', err); }
  }
  return {
    /** One touch. `x` is small plain data. */
    note(kind, id = null, x = null) {
      if (!on()) return;
      const at = now();
      waiting.push([keyOf(at), [at, kind, id, x]]);
      if (waiting.length >= 200) flush(); else timer ||= setTimeout(flush, wait);
    },
    flush,
    /** The rows since `at`, oldest first, only `kinds` when given. */
    async since(at, kinds = null) {
      await flush();
      const db = await open(), rows = await asked(db.transaction('rows').objectStore('rows').getAll(IDBKeyRange.lowerBound(at)));
      return kinds ? rows.filter((r) => kinds.has(r[1])) : rows;
    },
    /** Once a start: old rows go, and the count is known. */
    async tidy() {
      const db = await open(), s = () => db.transaction('rows', 'readwrite').objectStore('rows');
      await asked(s().delete(IDBKeyRange.upperBound(now() - DAYS * DAY)));
      count = await asked(s().count());
      if (count > ROWS) {
        const keys = await asked(s().getAllKeys(null, count - ROWS));
        await asked(s().delete(IDBKeyRange.upperBound(keys.at(-1))));
        count = ROWS;
      }
      // A clock set back never puts new rows before old ones.
      const end = await asked(s().openKeyCursor(null, 'prev'));
      last = Math.max(last, end?.key || 0);
      return count;
    },
    get rows() { return count + waiting.length; },
    /** Learning was turned off: nothing stays. */
    async forget() {
      clearTimeout(timer); timer = 0; waiting = []; count = 0;
      try { const tx = (await open()).transaction('rows', 'readwrite'); tx.objectStore('rows').clear(); await done(tx); } catch (err) { console.warn('diary', err); }
    },
  };
}
