// Finds a song's impacts off the main thread (impacts.js).
import { findImpacts } from './impacts.js';

self.onmessage = ({ data: { id, pcm, chans, rate } }) => {
  // The page sends the channels as they are; folding them to one happens here, off the page.
  if (!pcm && chans) {
    pcm = chans[0];
    for (let c = 1; c < chans.length; c++) { const ch = chans[c]; for (let i = 0; i < pcm.length; i++) pcm[i] += ch[i]; }
    if (chans.length > 1) for (let i = 0; i < pcm.length; i++) pcm[i] /= chans.length;
  }
  try {
    self.postMessage({ id, r: findImpacts(pcm, rate) });
  } catch (err) {
    self.postMessage({ id, error: String(err?.message || err) });
  }
};
