// The phone's drawing page (SoundArtWeb.kt): the desktop's own soundart.js draws each cover, so a
// song is the same picture on the phone as on the computer. Nothing here reaches the network: the
// app answers every request itself (the drawing files from its assets under app/, the neighbours'
// covers as home's 128 px copies under cover/).
import { paint, songFeatures, inspiration } from './app/soundart.js';

/** home.js packVec: little endian float32 as base64. */
function unpack(s) {
  if (!s) return null;
  const bin = atob(s);
  const u = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) u[i] = bin.charCodeAt(i);
  return new Float32Array(u.buffer);
}
async function base64(blob) {
  const b = new Uint8Array(await blob.arrayBuffer());
  let bin = '';
  for (let i = 0; i < b.length; i += 0x8000) bin += String.fromCharCode(...b.subarray(i, i + 0x8000));
  return btoa(bin);
}

/** One cover, as the computer's worker draws it (soundart-worker.js): { song, inspireFrom, look } at size px. */
window.stillDraw = async (id, json, size) => {
  try {
    const f = JSON.parse(json);
    let features = songFeatures({ ...f.song, clap: unpack(f.song.clap), eg: unpack(f.song.eg) });
    let inspire = null;
    if (!f.look?.colours && !features.inspire && f.inspireFrom?.length) {
      inspire = await inspiration(f.inspireFrom);
      if (inspire) features = { ...features, inspire };
    }
    const { canvas, style } = paint(features, size, f.look || {});
    const blob = await canvas.convertToBlob({ type: 'image/webp', quality: 0.92 });
    StillArt.done(id, await base64(blob), JSON.stringify({ style, inspire, inspired: !!features.inspire }));
  } catch (err) {
    StillArt.failed(id, String(err?.stack || err));
  }
};
StillArt.ready();
