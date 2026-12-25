// The keys for search on the computer: one action, and Ctrl+F is one of them as in every Still app.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { keyTrigger } from '../../app/vendor/still/still-arrange.js';

const { gestures } = JSON.parse(fs.readFileSync(new URL('../../contracts/gestures.json', import.meta.url), 'utf8'));

test('/, Ctrl+K and Ctrl+F all open search', () => {
  for (const e of [{ key: '/' }, { key: 'k', ctrlKey: true }, { key: 'f', ctrlKey: true }]) {
    const trigger = keyTrigger({ altKey: false, ctrlKey: false, metaKey: false, shiftKey: false, ...e });
    const g = gestures.find((x) => x.trigger === trigger);
    assert.equal(g?.default, 'search', trigger);
    assert.deepEqual(g.forms, ['desktop']);
  }
});
