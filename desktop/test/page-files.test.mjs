// What the page may reach on this computer (desktop/page-files.js), and the preload it goes through,
// which is sandboxed and so writes a file's address by itself.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';

const { createPageFiles } = createRequire(import.meta.url)('../page-files.js');
const read = (f) => fs.readFileSync(new URL(`../${f}`, import.meta.url), 'utf8');

test('songs are read by name, another file only after the person gave it', () => {
  const f = createPageFiles();
  for (const p of ['/m/a.mp3', '/m/B.FLAC', 'C:\\m\\c.aiff', '/m/d.wma']) assert.ok(f.mayRead(p), p);
  for (const p of ['/home/me/.ssh/id_ed25519', '/etc/passwd', '/m/a.mp3/../x', '/m/export.json', '/m/a.mp3.txt', '', null, { toString: () => '/m/a.mp3' }]) assert.equal(f.mayRead(p), false, String(p));
  f.give('/m/export.json', '', undefined);
  assert.ok(f.mayRead('/m/export.json'));
  assert.equal(f.mayRead('/m/other.json'), false);
  assert.equal(f.isSong('/m/export.json'), false, 'and only songs go home');
});

test('main.js asks before a file is read or sent home, and every way of handing one over gives it', () => {
  const main = read('main.js');
  const body = (name) => main.slice(main.indexOf(`ipcMain.handle('${name}'`), main.indexOf('\n});', main.indexOf(`ipcMain.handle('${name}'`)));
  assert.match(body('file:read'), /mayRead\(p\)\) throw[^]*readFile/);
  assert.match(body('home:upload'), /isSong\(file\)\) throw[^]*createReadStream/);
  assert.match(body('pick:exports'), /pageFiles\.give\(/);
  assert.match(body('files:opened'), /pageFiles\.give\(/);
  assert.match(read('preload.js'), /getPathForFile\(file\);\s*if \(p\) ipcRenderer\.send\('file:given', p\)/);
});

test('the window is sandboxed, and its preload asks for nothing a sandbox does not have', () => {
  assert.match(read('main.js'), /sandbox: true,/);
  assert.doesNotMatch(read('main.js'), /sandbox: false/);
  assert.deepEqual([...read('preload.js').matchAll(/require\('([^']+)'\)/g)].map((m) => m[1]), ['electron']);
});

test('a file\'s address leads to that file, whatever it is called', () => {
  const src = read('preload.js').match(/\nfunction fileUrl\([^]*?\n\}/)[0];
  const fileUrl = new Function(`${src}\nreturn fileUrl;`)();
  for (const p of ['/m/a.mp3', '/m/a b#1 50%?.mp3', '/m/Üben für Köln/夜に駆ける.flac', '/m/back\\slash.mp3', '/m/tab\there\nline.mp3', '/m/%20.mp3', '/m/"q"<x>`{y}|[z]^~\'.mp3', '/m/a;b,c&d=e+f@g:h!$()*.mp3', '/m/e\u0301.mp3']) {
    assert.equal(fileURLToPath(fileUrl(p, false), { windows: false }), p);
  }
  assert.equal(fileUrl('/m/a b.mp3', false), 'file:///m/a%20b.mp3');
  for (const p of ['C:\\Music\\a b#1 50%?.mp3', 'E:\\Musik\\Ü\\x.flac', '\\\\nas\\music\\a b.mp3']) {
    assert.equal(fileURLToPath(fileUrl(p, true), { windows: true }), p);
  }
});

test('the page runs only its own files, and fetch reaches no file', () => {
  const html = fs.readFileSync(new URL('../../app/index.html', import.meta.url), 'utf8');
  const csp = Object.fromEntries(html.match(/http-equiv="Content-Security-Policy" content="([^"]+)"/)[1].split('; ').map((d) => [d.split(' ')[0], d.split(' ').slice(1)]));
  assert.deepEqual(csp['default-src'], ["'none'"]);
  assert.deepEqual(csp['script-src'], ["'self'"]);
  assert.deepEqual(csp['object-src'], ["'none'"]);
  assert.ok(!csp['connect-src'].includes('file:') && !csp['connect-src'].includes("'self'"));
  assert.ok(html.indexOf('Content-Security-Policy') < html.indexOf('<script'), 'before the first script');
  assert.doesNotMatch(html, /<script(?![^>]*\ssrc=)|\son[a-z]+="|javascript:/, 'no script in the page\'s text');
});
