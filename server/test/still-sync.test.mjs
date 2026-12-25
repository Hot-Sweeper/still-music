import test from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

// The shared Still kit in app/vendor/still (still-ecosystem/kit/sync.mjs, KIT.json) is pinned
// and current, and the icons inlined into app/index.html are the kit's (scripts/sync-kit.sh).
// Without the ecosystem on this machine the pin is checked from KIT.json alone.
test('the shared Still kit copy is pinned and current', () => {
  const script = fileURLToPath(new URL('../../scripts/sync-kit.sh', import.meta.url));
  const r = spawnSync('sh', [script, '--check'], { encoding: 'utf8' });
  assert.equal(r.status, 0, r.stderr || 'sync-kit.sh --check failed');
});
