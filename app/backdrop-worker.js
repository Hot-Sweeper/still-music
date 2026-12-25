// The full view's backdrop and halo: the cover drawn small, blurred and a little
// richer, off the page. Answers a data URL, or nothing when it cannot (the page then
// draws it itself).
self.onmessage = async ({ data: { id, src, N } }) => {
  try {
    const blob = await (await fetch(src, { mode: /^(blob|data):/.test(src) ? 'same-origin' : 'cors' })).blob();
    const bmp = await createImageBitmap(blob, { resizeWidth: N + 48, resizeHeight: N + 48, resizeQuality: 'medium' });
    const c = new OffscreenCanvas(N, N), g = c.getContext('2d');
    g.filter = 'blur(11px) saturate(1.5)';
    g.drawImage(bmp, -24, -24);
    bmp.close();
    const out = await c.convertToBlob({ type: 'image/jpeg', quality: .86 });
    self.postMessage({ id, url: new FileReaderSync().readAsDataURL(out) });
  } catch (err) { self.postMessage({ id, error: String(err) }); }
};
