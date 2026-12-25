/* Still packs in Still Music (still-ecosystem plans/PACK-FORMAT.md, ui/still-packs.js).
   A pack changes how the app looks and feels: colours, corners and motion (the look, written by
   the engine as CSS variables), the layout (Still's own or Base), the defaults of a few settings,
   and the logo. Never what keeps it safe: home, plugins and updates are not packable.

   Where packs live: on the computer the folder every Still app shares (desktop/packs-folder.js),
   read before the first paint; in a browser this browser's storage. The kit turns the folder's
   files into the engine's state and back (packsFolder) and saves through its one save path
   (sharedStore): it merges with what another Still app wrote meanwhile, and the desktop writes
   with compare and swap, so neither app's change is lost.

   startPacks() returns PK: PK.packs is the engine, PK.on(fn) hears every change, also the ones
   another app made in the folder. */

/** What Still Music offers packs: contracts/*.json (layouts, settings, images, slots), built into
    app/app-info.js by scripts/still/build-ui.mjs as the global CONTRACT, loaded before the app. */
// eslint-disable-next-line no-undef
export const appContract = () => (typeof CONTRACT !== 'undefined' ? CONTRACT : globalThis.CONTRACT) || { app: 'still-music', version: 1 };

/** The app's own name (its store key) of each setting in the contract. The packs engine keeps what you
    set (setUserSetting) and answers with it, else with a pack's default, else with Still's; the
    sync service takes yours to your other devices from there. library.covers is not here: the
    library's width belongs to this window and its shape (app.js libOf). */
export const PACKED = {
  'np-light': 'player.coverLight',
  'page-light': 'pages.coverLight',
  'live-bars': 'rows.live',
  'mark-live': 'logo.live',
  'art-style': 'covers.style',
  'art-colors': 'covers.colors',
  bounce: 'cover.bounce',
  haptics: 'feel.haptics',
  autoplay: 'playback.autoplay',
  xfade: 'playback.crossfade',
  'xfade-style': 'playback.crossfadeStyle',
  'xfade-amount': 'playback.crossfadeAmount',
  soft: 'playback.softPause',
  'shuffle-memory': 'shuffle.memory',
  'hits-button': 'player.goosebumps',
  'lib-sort': 'library.sort',
  'lib-albums': 'library.albums',
  'lib-artists': 'library.artists',
  'lib-missing': 'library.missing',
  'col-album': 'rows.album',
  'col-quality': 'rows.quality',
  'side-from': 'panel.from',
  'side-details': 'panel.details',
};

/** What you had set before the packs engine kept it (this window's storage, up to 0.9.24): moved there once,
    never over something the engine has from you already, and only values the setting takes. The old
    entries stay where they are, for Go back to the previous version. `kept`: a Storage; `check`: ownOf(contract). */
export function moveSettings(packs, kept, check, pre = 'still-music-') {
  const read = (k) => { try { return JSON.parse(kept.getItem(pre + k)); } catch { return null; } };
  if (read('settings-moved')) return [];
  const had = Object.fromEntries(Object.keys(PACKED).map((k) => [k, read(k)]).filter(([, v]) => v !== null));
  // The switch Cover behind the player, from before it had three choices.
  if (!('np-light' in had) && read('np-cover') === false) had['np-light'] = 'off';
  // Your own order of the playlists belongs to this library, not to the settings.
  if (had['lib-sort'] === 'custom') { kept.setItem(`${pre}lib-own`, 'true'); delete had['lib-sort']; }
  const moved = [];
  for (const [k, v] of Object.entries(had)) {
    const key = PACKED[k];
    if (packs.resolved.settings[key]?.from === 'user' || check(`setting/${key}`, v).why) continue;
    packs.setUserSetting(key, v);
    moved.push(key);
  }
  kept.setItem(`${pre}settings-moved`, 'true');
  return moved;
}

/** The themes whose muted colour a pack gives (look: the engine's resolved look). There the app's quietest text
    (--faint in app.css: song lengths, times, hints) takes it as well, so one pack reads as one; with Still's own
    muted colour Still's own greys stay. */
export const mutedFromPack = (look) => fromPack(look, 'still-muted');
/** The themes whose fill for what is open or plays a pack gives: the row that plays takes it (--row-on in app.css). */
export const rowFromPack = (look) => fromPack(look, 'still-soul-fill');
const fromPack = (look, color, still = 'app.still.still') => ['oled', 'dark', 'light'].filter((cx) => { const m = look?.colors?.[cx]?.[color]; return !!m && m.from !== still; });

// The Packs page's words, German too, come with the kit (StillUI.packsPage, the engine's lang).

/** The folder through the desktop: the kit's sharedStore reads and writes it with compare and swap.
    No memory of which pack files the folder holds (ROUND2-ADOPT.md, Sync, point 9): sync takes away
    files nobody names, so only the shell knows, under the folder's lock. The page first sends the
    lists with the files of packs that just arrived; the shell answers { missing } for any other
    file it lacks, and the page sends those too. */
export function folderHost(DESK, P, app = 'still-music') {
  const arrived = {}; // fingerprint -> the .stillpack as it arrived (Add from file), written as it is
  const host = {
    async read() {
      const disk = await DESK.packsLoad();
      const files = Object.fromEntries(Object.entries(disk?.files || {}).map(([fp, b]) => [fp, new Uint8Array(b)]));
      return { state: await P.packsFolder.read({ state: disk?.state, app: disk?.app, files }, { app }), hash: disk?.hash ?? null };
    },
    async write(state, hash) {
      const need = withFiles(state);
      let missing = [];
      for (let i = 0; i < 3; i++) {
        const have = new Set(need.filter((fp) => !missing.includes(fp)));
        const out = P.packsFolder.write(state, { app, have, arrived });
        const r = await DESK.packsSave({ state: out.state, app: out.app, files: out.files, need, expect: hash });
        if (Array.isArray(r?.missing)) { missing = r.missing; continue; }
        if (r?.ok) for (const fp of Object.keys(out.files)) delete arrived[fp];
        return r;
      }
      return { conflict: true }; // files keep going away under it: read again
    },
  };
  return { host, arrived };
}

/** The fingerprints of packs the engine holds whole, so their file can be written when the folder lacks it. */
function withFiles(state) {
  const out = new Set();
  const take = (rec) => { if (rec && typeof rec.fingerprint === 'string' && rec.files && typeof rec.files === 'object') out.add(rec.fingerprint); };
  for (const rec of Object.values(state?.installed || {})) take(rec);
  for (const r of Array.isArray(state?.removed) ? state.removed : []) take(r?.installed);
  return [...out];
}

export async function startPacks({ DESK, lang = 'en', form = 'desktop', input = null, appName = 'Still Music' }) {
  const UI = window.StillUI;
  const P = UI?.packs;
  const listeners = new Set();
  const PK = { packs: null, on(fn) { listeners.add(fn); return () => listeners.delete(fn); }, ready: false };
  if (!P) return PK;
  const tell = (d) => { for (const fn of listeners) { try { fn(d); } catch (e) { console.error(e); } } };
  const desk = !!DESK?.packsLoad;

  async function make(firstForm) {
    let store, arrived = null, approvals;
    if (desk) {
      const folder = folderHost(DESK, P);
      arrived = folder.arrived;
      const first = await folder.host.read().catch(() => ({ state: null, hash: null }));
      store = P.sharedStore(folder.host, first);
      // Module approvals: this computer's one file (packs/approvals.json), never synced. Not
      // readable: nothing is approved here for now.
      const had = DESK.approvalsRead ? await DESK.approvalsRead().catch(() => null) : null;
      approvals = had ? P.hostApprovals({ read: DESK.approvalsRead, write: DESK.approvalsWrite }, had) : P.memoryStore();
    } else store = P.localStore('still-music-packs');
    const packs = P.create({ app: 'still-music', appName, form: firstForm, input, contract: appContract(), store, lang, ...(approvals ? { approvals } : {}) });
    // A pack added from a file is kept in the folder as it arrived, so its fingerprint can be checked again.
    if (arrived) {
      const add = packs.add.bind(packs);
      packs.add = async (input, opts) => {
        const bytes = input instanceof Blob && !/\.json$/i.test(input.name || '') ? new Uint8Array(await input.arrayBuffer()) : null;
        // Its fingerprint before the engine saves it (a pack in one top folder gets a fresh zip instead).
        if (bytes) {
          const fp = await P.readZip(bytes).then((f) => P.fingerprint(f)).catch(() => null);
          if (fp) arrived[fp] = bytes;
        }
        return add(bytes || input, opts);
      };
    }
    packs.on(tell);
    return { packs, store, approvals };
  }

  const made = await make(form);
  PK.packs = made.packs;
  try { moveSettings(PK.packs, localStorage, P.ownOf(appContract()).check); } catch (err) { console.warn('settings not moved', err); }
  PK.ready = true;
  if (desk && DESK.onPacksChanged) {
    // Another Still app changed the folder: the store reads it and the engine takes its changes,
    // keeping this app's own unsaved ones; the engine tells everyone what moved ('outside').
    DESK.onPacksChanged(() => { made.store.changed(); });
    // Another app on this computer approved or revoked a module: read the file again.
    DESK.onApprovalsChanged?.(() => { made.approvals?.refresh?.(); });
  }
  return PK;
}
