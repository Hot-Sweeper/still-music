// The reverb slider's place in the sound chain, one per deck, behind its crossfade gain:
//
//   from ------------------------> to      always, untouched
//      \-> worklet (y - x) ------/         only while there is reverb
//
// The song never passes through the worklet. The worklet gives only what the slider adds
// to it (plate.js createSpace), silence at first and silence at the end, so it can be
// plugged in and pulled out at any moment without a click, and should it ever fail or
// fall behind, the song plays on dry. At 0 the two nodes are joined directly, as if this
// file were not there.
//
// The first worklet of a context moves all of its sound to another thread, and Chromium
// stops and starts the output for that: a short gap in music that is playing. So the
// context is left alone until there is reverb to play, `ready` only tries the worklet in a
// context of its own, and whoever shows the slider calls prepare() before the music starts.

/** `stopped` is called when the reverb broke off for good while it was playing: `ready` says false from then on. */
export function createSpaces(ctx, stopped) {
  const add = async (c) => {
    try { await c.audioWorklet.addModule(new URL('./space-worklet.js', import.meta.url)); return true; } catch (err) { console.warn('reverb', err); return false; }
  };
  let tried = null, loading = null, loaded = false;
  const prepare = () => (loading ||= add(ctx).then((ok) => (loaded = ok)));
  return {
    /** False where the worklet cannot be loaded or keeps failing: then the slider is not offered. */
    get ready() { return (tried ||= loading || (ctx.audioWorklet ? add(new OfflineAudioContext(2, 128, ctx.sampleRate)) : Promise.resolve(false))); },
    /** Gets the context ready for reverb (see above). Without it the first amount above 0 does. */
    prepare,
    /** Joins `from` and `to`, with room for the reverb beside the wire. */
    make(from, to) {
      const want = { amount: 0, speed: 1, keepPitch: false };
      let node = null, plugged = false, n = 0, fell = 0;
      from.connect(to);
      const plug = (on) => {
        if (on === plugged) return;
        plugged = on;
        if (on) { from.connect(node); node.connect(to); } else { from.disconnect(node); node.disconnect(to); }
      };
      const build = () => {
        node = new AudioWorkletNode(ctx, 'still-space', { outputChannelCount: [2], channelCount: 2, channelCountMode: 'explicit', channelInterpretation: 'speakers' });
        // At 0 and silent again, unless something was asked of it since.
        node.port.onmessage = ({ data }) => { if (data === n && !want.amount) plug(false); };
        // The song plays on dry. Once it is built anew where it was; a second time it is over, and said.
        node.onprocessorerror = () => {
          console.warn('reverb stopped');
          plug(false); node = null;
          if (!want.amount) return;
          if (!fell++) return tell(.08);
          tried = Promise.resolve(false);
          stopped?.();
        };
      };
      const tell = (seconds) => {
        if (!want.amount && !plugged) return;
        if (!node) build();
        node.port.postMessage({ ...want, seconds, n: ++n });
        plug(true);
      };
      return {
        /** amount 0 to 1; speed and keepPitch as the deck's element plays. What is left out stays. */
        set({ amount, speed, keepPitch } = {}, glideMs = 80) {
          if (Number.isFinite(amount)) want.amount = Math.min(1, Math.max(0, amount));
          if (Number.isFinite(speed)) want.speed = speed;
          if (keepPitch != null) want.keepPitch = !!keepPitch;
          if (loaded) tell(glideMs / 1000);
          else if (want.amount) prepare().then((ok) => ok && tell(glideMs / 1000));
        },
        /** A seek or a new song: the tail is gone (over 10 ms). Not in a blend, where the old song's tail rings out. */
        clear() { if (plugged) node.port.postMessage({ clear: true }); },
        /** True while the worklet is plugged in. */
        get active() { return plugged; },
      };
    },
  };
}
