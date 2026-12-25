// Electron main for packs-sync-page.test.mjs: opens packs-sync-page.html with no window, prints its result.
const { app, BrowserWindow } = require('electron');
const path = require('node:path');
app.disableHardwareAcceleration();
app.whenReady().then(async () => {
  const win = new BrowserWindow({ show: false, webPreferences: { offscreen: true, backgroundThrottling: false } });
  await win.loadFile(path.join(__dirname, 'packs-sync-page.html'));
  const end = Date.now() + 20000;
  for (;;) {
    const r = await win.webContents.executeJavaScript('window.__result || null');
    if (r || Date.now() > end) { process.stdout.write(`RESULT ${JSON.stringify(r)}\n`, () => app.exit(0)); return; }
    await new Promise((x) => setTimeout(x, 100));
  }
});
