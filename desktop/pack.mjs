#!/usr/bin/env node
// Packs the desktop app for the system it runs on: an AppImage on Linux, an installer on Windows.
//
//   npm --prefix desktop ci
//   npm --prefix desktop run pack            into dist-desktop/out/
//   npm --prefix desktop run pack -- --dir   only the unpacked app, quicker to try
//
// The app is desktop/ beside app/, as in the checkout, so a stage folder gets both, with a
// package.json of its own (the version is still-app.json's) and only the packages it runs on.
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.join(path.dirname(fileURLToPath(import.meta.url)), '..');
const OUT = path.resolve(process.env.STILL_MUSIC_PACK_DIR || path.join(ROOT, 'dist-desktop'));
const stage = path.join(OUT, 'stage');
const read = (f) => JSON.parse(fs.readFileSync(path.join(ROOT, f), 'utf8'));
const pkg = read('desktop/package.json');
const run = (cmd, args, cwd, env = {}) => execFileSync(cmd, args, { cwd, stdio: 'inherit', shell: process.platform === 'win32', env: { ...process.env, ...env } });

fs.rmSync(stage, { recursive: true, force: true });
fs.mkdirSync(stage, { recursive: true });
// What runs, nothing else: no tests, no packing, no packages of the checkout.
const skip = /^(app[\\/]dev-media|server[\\/](test|data|home\.config\.json)|desktop[\\/](node_modules|test|kde|pack\.mjs|builder\.json|package(-lock)?\.json|still-music\.sh))([\\/]|$)/;
for (const f of ['app', 'desktop', 'release', 'whatsnew', 'server', 'still-app.json', 'LICENSE', 'LICENSES', 'THIRD-PARTY.md']) {
  fs.cpSync(path.join(ROOT, f), path.join(stage, f), { recursive: true, filter: (src) => !skip.test(path.relative(ROOT, src)) });
}
const { name, description, author, homepage, license, dependencies } = pkg;
fs.writeFileSync(path.join(stage, 'package.json'), JSON.stringify({ name, productName: 'Still Music', version: read('still-app.json').version, description, author, homepage, license, main: 'desktop/main.js', desktopName: 'still-music.desktop', dependencies }, null, 2));
// The same package versions as the checkout's: its lock, without what only packing needs.
const lock = read('desktop/package-lock.json');
delete lock.packages[''].devDependencies;
fs.writeFileSync(path.join(stage, 'package-lock.json'), JSON.stringify(lock, null, 2));
run('npm', ['ci', '--omit=dev', '--no-audit', '--no-fund'], stage, { ONNXRUNTIME_NODE_INSTALL: 'skip', ONNXRUNTIME_NODE_INSTALL_CUDA: 'skip' });

const builder = path.join(ROOT, 'desktop', 'node_modules', '.bin', 'electron-builder');
run(process.platform === 'win32' ? `"${builder}"` : builder, ['--projectDir', stage, '--config', path.join(ROOT, 'desktop', 'builder.json'),
  `-c.electronVersion=${pkg.devDependencies.electron}`, '--publish', 'never', ...process.argv.slice(2)].map((a) => (process.platform === 'win32' ? `"${a}"` : a)), ROOT);
console.log(`Packed into ${path.join(OUT, 'out')}`);
