// The same thing has the same name everywhere in the app, and on the phone.
import test from 'node:test';
import assert from 'node:assert/strict';
import './words-setup.mjs';

test('trying again', () => {
  for (const lang of ['en', 'de']) for (const k of ['listen.again', 'android.try_again']) assert.equal(STRINGS[lang][k], STRINGS[lang]['t.wantRetry'], `${lang}: ${k}`);
});
