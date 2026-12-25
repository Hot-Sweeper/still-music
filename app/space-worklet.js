// The reverb slider of one deck on the audio thread: space.js wires it in, plate.js is the sound.
import { createSpace } from './plate.js';

registerProcessor('still-space', class extends AudioWorkletProcessor {
  constructor() {
    super();
    this.space = createSpace(sampleRate);
    this.none = new Float32Array(128);
    this.asked = 0; this.told = 0; // the last set (its number), and the last one answered with "out"
    this.port.onmessage = ({ data }) => {
      if (data.clear) return this.space.clear();
      this.space.set(data, data.seconds);
      this.asked = data.n;
    };
  }

  process(inputs, outputs) {
    const x = inputs[0], y = outputs[0], n = y[0].length;
    if (this.none.length < n) this.none = new Float32Array(n);
    const l = x[0] || this.none, r = x[1] || l;
    this.space.process(l, r, y[0], y[1], n);
    if (this.told !== this.asked && this.space.out) this.port.postMessage(this.told = this.asked);
    return true;
  }
});
