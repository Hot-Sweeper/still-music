// The link from this device to Still Music home (server/home.mjs) on the
// tailnet. Connecting asks the home for a token; the home checks the
// Tailscale login itself, so there is nothing to type.
//
// On the computer every request goes through the main process (no Origin,
// no CORS); in a browser opened from the home itself it is same-origin. The
// phone app (android/) is native and talks to the home itself. NATIVE is the
// computer's bridge when it is there.

export const HEARD = ['duration', 'loud', 'peakDb', 'edges', 'feel', 'peaks', 'clap', 'eg', 'name', 'heardFailed'];
const VECTORS = ['clap', 'eg', 'name'];

/** Float32 vectors travel as base64, a quarter of the size of JSON numbers. */
export function packVec(v) {
  if (!v) return v;
  const f = v instanceof Float32Array ? v : Float32Array.from(v);
  let s = '';
  const b = new Uint8Array(f.buffer, f.byteOffset, f.byteLength);
  for (let i = 0; i < b.length; i += 0x8000) s += String.fromCharCode(...b.subarray(i, i + 0x8000));
  return btoa(s);
}
export function unpackVec(s) {
  if (typeof s !== 'string') return s;
  const bin = atob(s);
  const b = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) b[i] = bin.charCodeAt(i);
  return new Float32Array(b.buffer);
}
export const packTrack = (t) => Object.fromEntries(Object.entries(t).map(([k, v]) => [k, VECTORS.includes(k) ? packVec(v) : v]));
export const unpackTrack = (t) => Object.fromEntries(Object.entries(t).map(([k, v]) => [k, VECTORS.includes(k) ? unpackVec(v) : v]));

export function createHome({ NATIVE, store }) {
  let conf = store.get('home', null);
  const keep = () => store.set('home', conf);

  async function request(base, route, { method = 'GET', token, body, timeout } = {}) {
    if (NATIVE?.homeFetch) {
      const r = await NATIVE.homeFetch(base, route, { method, token, body, timeout });
      if (r.status >= 400) throw Object.assign(new Error(r.json?.error || r.text || `home said ${r.status}`), { status: r.status, code: r.json?.code });
      return r.json;
    }
    const r = await fetch(`${base}${route}`, {
      method,
      headers: { ...(token ? { authorization: `Bearer ${token}` } : {}), ...(body ? { 'content-type': 'application/json' } : {}) },
      body: body ? JSON.stringify(body) : undefined,
      ...(timeout ? { signal: AbortSignal.timeout(timeout) } : {}),
    });
    if (!r.ok) {
      const text = await r.text();
      let said = null;
      try { said = JSON.parse(text); } catch {}
      throw Object.assign(new Error(said?.error || text), { status: r.status, code: said?.code });
    }
    return r.json();
  }
  async function hello(base) {
    if (NATIVE?.homeHello) return NATIVE.homeHello(base);
    try {
      const j = await (await fetch(`${base}/api/hello`)).json();
      return j?.app === 'still-music-home' ? { base, name: j.name, songs: j.songs } : null;
    } catch { return null; }
  }
  /** An address as typed: "ares", "ares.tail….ts.net", with or without port. */
  function bases(text) {
    const t = text.trim().replace(/\/+$/, '');
    if (/^https?:\/\//.test(t)) return [t];
    const host = t.includes(':') ? t : `${t}:4747`;
    return [`https://${host}`, `http://${host}`];
  }

  return {
    get conf() { return conf; },
    get connected() { return !!conf?.token; },
    /** Homes on your own tailnet devices (computer), the ones used before (phone), or the page's own home (browser). */
    async find() {
      if (NATIVE?.homeFind) return NATIVE.homeFind(store.get('home-last', []));
      const own = location.protocol.startsWith('http') ? await hello(location.origin) : null;
      return { tailscale: null, homes: own ? [own] : [] };
    },
    async findAt(text) {
      for (const b of bases(text)) { const h = await hello(b); if (h) return h; }
      return null;
    },
    async connect(home) {
      const device = (await NATIVE?.deviceName?.()) || navigator.userAgentData?.platform || 'browser';
      const r = await request(home.base, '/api/pair', { method: 'POST', body: { device } });
      conf = { base: home.base, name: r.name || home.name, token: r.token, rev: 0, at: 0 };
      keep();
      // Remembered, so the phone (no `tailscale status` there) finds it again.
      store.set('home-last', [home.base, ...store.get('home-last', []).filter((b) => b !== home.base)].slice(0, 4));
      return conf;
    },
    leave() { conf = null; keep(); },
    /** Undo of leaving: the home still knows this device. */
    back(was) { conf = was; keep(); },
    call(route, opts = {}) { return request(conf.base, route, { ...opts, token: conf.token }); },
    setRev(rev) { conf.rev = rev; conf.at = Date.now(); keep(); },
    songUrl: (id) => `${conf.base}/api/songs/${id}?t=${encodeURIComponent(conf.token)}`,
    /** A found song, streamed through the home before anyone keeps it. */
    previewUrl: (id) => `${conf.base}/api/web/stream/${id}?t=${encodeURIComponent(conf.token)}`,
    /** `px`: the size it shows at; the home sends a small copy instead of the original. */
    coverUrl: (id, px) => `${conf.base}/api/songs/${id}/cover?t=${encodeURIComponent(conf.token)}${px ? `&s=${px}` : ''}`,
    /** A song's drawn cover (no artwork), at the size it shows at; `at` names this drawing, so a new one is fetched anew. */
    drawnUrl: (id, px, at) => `${conf.base}/api/songs/${id}/drawn?t=${encodeURIComponent(conf.token)}${px ? `&s=${px}` : ''}${at ? `&a=${at}` : ''}`,
    /** An imported playlist's own cover. */
    playlistCoverUrl: (id) => `${conf.base}/api/playlists/${id}/cover?t=${encodeURIComponent(conf.token)}`,
    /** Sends one song file; on the computer straight from disk. */
    async upload(t, getFile) {
      const meta = { ...packTrack(Object.fromEntries(['title', 'artist', 'album', 'format', 'quality', 'added', 'file', ...HEARD].filter((k) => t[k] != null).map((k) => [k, t[k]]))) };
      if (t.path && NATIVE?.homeUpload) {
        const r = await NATIVE.homeUpload(conf.base, conf.token, t.id, t.path, meta);
        if (r.status >= 400) throw new Error(`home said ${r.status}`);
        return r.id || t.id;
      }
      const file = await getFile(t);
      const bytes = new TextEncoder().encode(JSON.stringify(meta));
      let s = '';
      for (const b of bytes) s += String.fromCharCode(b);
      const r = await fetch(`${conf.base}/api/songs/${t.id}`, { method: 'PUT', headers: { authorization: `Bearer ${conf.token}`, 'x-still-meta': btoa(s), 'x-still-twin': '1' }, body: file });
      if (!r.ok) throw new Error(`home said ${r.status}`);
      return (await r.json().catch(() => null))?.id || t.id;
    },
  };
}
