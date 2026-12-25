// Measures a song's decoded samples off the main thread (see measure in chain.js),
// and finds Auto's sound settings (autoadjust.js) when it gets both channels.
import { measureSamples } from './chain.js';
import { autoAdjust } from './autoadjust.js';

self.onmessage = ({ data: { id, ch, R, rate, peakDb } }) => {
  try {
    self.postMessage({ id, m: R ? autoAdjust(ch, R, rate) : measureSamples(ch, rate, peakDb) });
  } catch (err) {
    self.postMessage({ id, error: String(err?.stack || err) });
  }
};
