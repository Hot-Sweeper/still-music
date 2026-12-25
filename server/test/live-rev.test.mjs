import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import path from 'node:path';
import { startHome } from './home-fixture.mjs';

// A change tells the open devices at once (the first of a burst), then once more after the burst.
test('a playlist change reaches the live line at once, a burst ends with one more word', async t => {
  const { base } = await startHome(t, async (music, data) => {
    await fs.mkdir(data);
    await fs.writeFile(path.join(data, 'library.json'), JSON.stringify({ tracks: {} }));
  });
  const token = (await (await fetch(base + '/api/pair', { method: 'POST' })).json()).token;
  const ctl = new AbortController();
  t.after(() => ctl.abort());
  const live = await fetch(`${base}/api/live?t=${token}&id=desk-test-1&name=Desk&kind=computer&run=r1`, { signal: ctl.signal });
  const seen = [];
  (async () => {
    const dec = new TextDecoder();
    let buf = '';
    try {
      for await (const chunk of live.body) {
        buf += dec.decode(chunk, { stream: true });
        let i;
        while ((i = buf.indexOf('\n\n')) >= 0) {
          const block = buf.slice(0, i); buf = buf.slice(i + 2);
          if (/^event: library$/m.test(block)) seen.push({ at: performance.now(), rev: JSON.parse(block.match(/^data: (.*)$/m)[1]).rev });
        }
      }
    } catch { /* closed */ }
  })();
  await new Promise(r => setTimeout(r, 300));
  const change = (name, n) => fetch(base + '/api/changes', { method: 'POST', headers: { authorization: 'Bearer ' + token },
    body: JSON.stringify({ playlists: [{ id: 'pl-' + n, name, items: [], created: 1, updated: Date.now() + n }] }) });
  const t0 = performance.now();
  await change('One', 1);
  for (let i = 0; i < 40 && !seen.length; i++) await new Promise(r => setTimeout(r, 5));
  assert.equal(seen.length, 1);
  assert.ok(seen[0].at - t0 < 100, `told after ${Math.round(seen[0].at - t0)} ms`);
  await new Promise(r => setTimeout(r, 250));
  // A burst: the first word at once, one more after it went quiet, none for the same rev twice.
  seen.length = 0;
  await Promise.all([change('A', 2), change('B', 3), change('C', 4)]);
  await new Promise(r => setTimeout(r, 400));
  assert.ok(seen.length >= 1 && seen.length <= 2, `${seen.length} words`);
  assert.equal(new Set(seen.map(s => s.rev)).size, seen.length);
});
