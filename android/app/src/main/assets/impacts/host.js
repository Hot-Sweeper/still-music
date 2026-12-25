// The phone's kick page (ImpactsWeb.kt): the desktop's own impacts.js finds each song's kicks, so the
// cover bounces on the phone to the very kicks it bounces to on the computer. Nothing here reaches
// the network: the app answers every request itself (this page's files from its assets, the song's
// bytes under song/, read from the phone's copy or home's stream by the app).
import { songMap, mono } from './map.js';

// Decoded at 22050 Hz like the desktop (app.js impactsHere, desktop/decode-worker.mjs).
const RATE = 22050;
let ctx = null;

/** One song: its bytes from song/<id>, decoded, folded to one channel, its kick map back to the app. */
window.stillKicks = async (id) => {
  try {
    const res = await fetch(`song/${id}`);
    if (!res.ok) throw new Error(`song ${res.status}`);
    ctx ||= new OfflineAudioContext(1, 1, RATE);
    const buf = await ctx.decodeAudioData(await res.arrayBuffer());
    const chans = Array.from({ length: buf.numberOfChannels }, (_, c) => buf.getChannelData(c));
    StillKicks.done(id, JSON.stringify(songMap(mono(chans), buf.sampleRate)));
  } catch (err) {
    StillKicks.failed(id, String(err?.stack || err));
  }
};
StillKicks.ready();
