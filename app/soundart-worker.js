// Draws sound covers off the main thread (see soundart.js and app.js artCover).
// look: { style, colours } where a pack or the person chose one (art/styles.js, themePalette).
// A cover is asked as a song ({ song }), as many songs ({ blend }) or as ready features.
import { paint, songFeatures, blendFeatures, inspiration } from './soundart.js';

self.onmessage = async ({ data: { key, f, size, look } }) => {
  try {
    let features = f.song ? songFeatures(f.song) : f.blend ? blendFeatures(f.blend.seed, f.blend.songs, f.blend.title) : f;
    let inspire = null;
    const from = f.song?.inspireFrom || f.inspireFrom;
    if (!look?.colours && !features.inspire && from?.length) {
      inspire = await inspiration(from);
      if (inspire) features = { ...features, inspire };
    }
    const { canvas } = paint(features, size, look || {});
    const blob = await canvas.convertToBlob({ type: 'image/webp', quality: 0.92 });
    self.postMessage({ key, blob, id: features.seed, inspire });
  } catch (err) {
    self.postMessage({ key, error: String(err?.stack || err) });
  }
};
