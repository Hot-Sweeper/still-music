// The plugin host: manifests, packing, pinning, the sandbox, crashes, settings.
// Run: node --test server/test/
// Temp files go to STILL_MUSIC_TEST_DIR (default: the system temp folder).

import test from 'node:test';
import assert from 'node:assert/strict';
import fsp from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { checkManifest, permissionDiff, treeHash, createPlugins } from '../plugins.mjs';
import { readZip, writeZip } from '../zip.mjs';

const base = {
  id: 'org.example.probe', name: 'Probe', version: '1.0.0', description: 'Checks what a plugin may do',
  author: 'Test', app: 'still-music', kind: 'music-source', entry: 'plugin.mjs', idPrefix: 'pr',
  capabilities: ['search'], permissions: { network: ['api.example.com'], programs: [] },
  settings: [
    { key: 'mode', type: 'choice', title: 'Search', choices: [{ value: 'all' }, { value: 'songs' }], default: 'all' },
    { key: 'token', type: 'secret', title: 'Token', note: 'Kept on your home' },
    { key: 'tool', type: 'text', title: 'Tool', homeConfig: 'oldtool' },
  ],
};
const ROOT = process.env.STILL_MUSIC_TEST_DIR || os.tmpdir();

// A plugin that tries everything it must not do, and reports what happened.
const PROBE = `
import fs from 'node:fs';
import path from 'node:path';
export default function (still) {
  const tryIt = async (f) => { try { await f(); return 'allowed'; } catch (e) { return e.code || e.message; } };
  return {
    async search() { return [{ id: 'one', title: 'One', artist: 'Probe', duration: 60 }]; },
    async probe({ outside, secretFile }) {
      return {
        ownData: await tryIt(() => fs.writeFileSync(path.join(still.paths.data, 'ok.txt'), 'ok')),
        ownTemp: await tryIt(() => fs.writeFileSync(path.join(still.paths.temp, 'ok.txt'), 'ok')),
        writeOutside: await tryIt(() => fs.writeFileSync(outside, 'bad')),
        readOutside: await tryIt(() => fs.readFileSync(secretFile)),
        net: await tryIt(() => import('node:net')),
        http: await tryIt(() => import('node:https')),
        builtin: await tryIt(() => process.getBuiltinModule('node:net')),
        child: await tryIt(async () => (await import('node:child_process')).execFileSync('true')),
        fetchOther: await tryIt(() => fetch('https://not-declared.example.org/')),
        token: still.settings.token,
      };
    },
    crash() { setTimeout(() => process.exit(3), 10); return 'bye'; },
  };
}`;

async function tempDir(name) {
  const dir = path.join(ROOT, `still-plugins-test-${name}-${process.pid}-${Date.now()}`);
  await fsp.mkdir(dir, { recursive: true });
  return dir;
}
const pack = (manifest = base, code = PROBE) => writeZip([
  { name: 'still-plugin.json', data: Buffer.from(JSON.stringify(manifest)) },
  { name: 'plugin.mjs', data: Buffer.from(code) },
]);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const quiet = { log() {}, warn() {}, error() {} };

test('manifests: a good one passes, a bad one says what is wrong', () => {
  const m = checkManifest(base, 'still-music');
  assert.equal(m.id, 'org.example.probe');
  assert.equal(checkManifest({ ...base, icon: 'radio' }, 'still-music').icon, 'radio');
  assert.throws(() => checkManifest({ ...base, icon: 'https://example.com/image' }), /local icon/);
  assert.throws(() => checkManifest({ ...base, signIn: 'tube' }), /unsupported sign-in/);
  assert.throws(() => checkManifest({ ...base, settings: [{ ...base.settings[0], default: 'other' }] }), /default must/);
  assert.throws(() => checkManifest({ ...base, settings: [{ ...base.settings[0], choices: [{value:'x'}, {value:'x'}] }] }), /unique/);
  assert.deepEqual(m.permissions.network, ['api.example.com']);
  assert.throws(() => checkManifest({ ...base, id: 'Bad Id' }, 'still-music'), /id must be/);
  assert.throws(() => checkManifest({ ...base, app: 'still-player' }, 'still-music'), /for still-player/);
  assert.throws(() => checkManifest({ ...base, entry: '../x.mjs' }, 'still-music'), /entry/);
  assert.throws(() => checkManifest({ ...base, idPrefix: 'title' }, 'still-music'), /idPrefix/);
  assert.throws(() => checkManifest({ ...base, permissions: { network: ['http://x'] } }, 'still-music'), /network/);
  assert.throws(() => checkManifest({ ...base, settings: [{ key: 'a', type: 'text', title: 'A', program: 'ffmpeg' }] }, 'still-music'), /program ffmpeg/);
});

test('permission diff shows what grew', () => {
  const a = checkManifest(base, 'still-music');
  const b = checkManifest({ ...base, permissions: { network: ['api.example.com', 'cdn.example.com'], programs: ['ffmpeg'] } }, 'still-music');
  const d = permissionDiff(a, b);
  assert.equal(d.grew, true);
  assert.deepEqual(d.added, { network: ['cdn.example.com'], programs: ['ffmpeg'], files: [] });
  assert.equal(permissionDiff(b, a).grew, false);
});

test('zip: round trip, same fingerprint, unsafe paths refused', () => {
  const files = [{ name: 'a.txt', data: Buffer.from('hello'.repeat(100)) }, { name: 'dir/b.bin', data: Buffer.from([0, 1, 2]) }];
  const back = readZip(writeZip(files));
  assert.deepEqual(back.map((f) => f.name), ['a.txt', 'dir/b.bin']);
  assert.equal(treeHash(back), treeHash(files));
  for (const bad of ['../evil.txt', '/etc/passwd', 'C:/x', 'a/../../b']) {
    assert.throws(() => readZip(writeZip([{ name: bad, data: Buffer.from('x') }])), /Unsafe path/);
  }
});

test('host: sandbox, settings, crash, pinning, remove and undo', { timeout: 60000 }, async () => {
  const data = await tempDir('host');
  const outside = path.join(data, 'outside.txt');
  const secretFile = path.join(data, 'library.json');
  await fsp.writeFile(secretFile, '{"private":true}');
  const plugins = await createPlugins({ data, app: 'still-music', homeConfig: { oldtool: '/opt/tool' }, log: quiet });
  try {
    // Look first: nothing is added or running.
    const token = await plugins.fetchInto(pack());
    const look = plugins.previewOf(token);
    assert.equal(look.manifest.name, 'Probe');
    assert.match(look.sha256, /^[0-9a-f]{64}$/);
    assert.equal(plugins.list().length, 0);

    const entry = await plugins.install(token);
    assert.equal(entry.values.tool, '/opt/tool', 'taken over from the home config');
    assert.equal(entry.values.mode, 'all');
    await assert.rejects(plugins.setValues(entry.id, { tool: 'changed', mode: 'other' }), /listed options/);
    assert.equal(plugins.entryOf(entry.id).values.tool, '/opt/tool');
    await plugins.setValues(entry.id, { token: 's3cret', mode: 'songs' });
    assert.equal(plugins.entryOf(entry.id).values.mode, 'songs');
    assert.deepEqual(plugins.entryOf('org.example.probe').values.token, { set: true }, 'secrets never leave the home');
    assert.ok(!JSON.stringify(plugins.list()).includes('s3cret'));

    const r = await plugins.call('org.example.probe', 'probe', { outside, secretFile });
    assert.equal(r.ownData, 'allowed');
    assert.equal(r.ownTemp, 'allowed');
    assert.equal(r.writeOutside, 'ERR_ACCESS_DENIED');
    assert.equal(r.readOutside, 'ERR_ACCESS_DENIED');
    assert.equal(r.net, 'ERR_ACCESS_DENIED');
    assert.equal(r.http, 'ERR_ACCESS_DENIED');
    assert.equal(r.builtin, 'ERR_ACCESS_DENIED');
    assert.equal(r.child, 'ERR_ACCESS_DENIED');
    assert.equal(r.fetchOther, 'ERR_ACCESS_DENIED');
    assert.equal(r.token, 's3cret', 'the plugin itself gets its secret');
    await assert.rejects(fsp.access(outside));

    // A crash: calls fail at once, then it comes back by itself.
    await plugins.call('org.example.probe', 'crash');
    await sleep(300);
    assert.equal(plugins.entryOf('org.example.probe').state, 'crashed');
    const again = await plugins.call('org.example.probe', 'search', { q: 'x' });
    assert.equal(again[0].id, 'one');

    // Sharing gives the same plugin back.
    const z = await plugins.exportZip('org.example.probe');
    assert.equal(treeHash(readZip(z.data)), entry.sha256);

    // Files changed behind the home's back: it does not start.
    await fsp.appendFile(path.join(plugins.paths.code('org.example.probe'), 'plugin.mjs'), '\n// changed\n');
    await plugins.restart('org.example.probe');
    assert.equal(plugins.entryOf('org.example.probe').state, 'changed');

    // Remove, then Undo.
    await plugins.remove('org.example.probe');
    assert.equal(plugins.list().length, 0);
    const back = await plugins.restore('org.example.probe');
    assert.equal(back.id, 'org.example.probe');
    assert.equal(plugins.list().length, 1);
  } finally {
    await plugins.close();
    await fsp.rm(data, { recursive: true, force: true });
  }
});

test('host: an update that asks for more is shown, not applied silently', { timeout: 30000 }, async () => {
  const data = await tempDir('update');
  const plugins = await createPlugins({ data, app: 'still-music', log: quiet });
  try {
    await plugins.install(await plugins.fetchInto(pack()));
    const more = { ...base, version: '1.1.0', permissions: { network: ['api.example.com', 'cdn.example.com'], programs: [] } };
    const look = plugins.previewOf(await plugins.fetchInto(pack(more)));
    assert.equal(look.installed.version, '1.0.0');
    assert.equal(look.diff.grew, true);
    assert.deepEqual(look.diff.added.network, ['cdn.example.com']);
    assert.equal(plugins.entryOf('org.example.probe').version, '1.0.0', 'nothing changes until the person says so');
  } finally {
    await plugins.close();
    await fsp.rm(data, { recursive: true, force: true });
  }
});
