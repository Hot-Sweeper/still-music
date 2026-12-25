import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { VIBES, mixesFrom, prepareCore, clapPrompt, gemmaPrompt } from '../../app/sound.js';
import { WORDS, BASIS } from '../../app/soundart-basis.js';

test('desktop and Android score the same atmosphere prompts, separate from fixed cover words', () => {
  const kt = readFileSync(new URL('../../android/app/src/main/java/app/still/music/listen/SoundSpace.kt', import.meta.url), 'utf8');
  const words = kt.split('val VIBES = listOf(')[1].split(')')[0].match(/"[^"]+"/g).map(x => JSON.parse(x));
  assert.deepEqual(words, VIBES);
  assert.ok(kt.includes(clapPrompt('$v')) && kt.includes(gemmaPrompt('$v')));
  assert.equal(new Set(VIBES).size, VIBES.length);
  assert.doesNotMatch([...VIBES,...WORDS].join(' '), /phonk|funk|trap|pop|jazz|house|drill|synthwave|rock|techno|drum|piano|guitar|orchestral|vocals/i);
  assert.equal(Buffer.from(BASIS,'base64').length, (1280 + WORDS.length * 1282) * 4);
  assert.equal(prepareCore([[1]],[[1]],{clap:Array(38),eg:Array(38)}).z, null);
});

test('a mix needs a shared feeling, ignoring genre tags, outliers and weak scores', () => {
  const list = [0,1,2].map(i => {
    const z = new Float32Array(VIBES.length);
    z[VIBES.indexOf('wistful')] = i ? -.2 : 8;
    z[VIBES.indexOf('tender')] = .6;
    z[VIBES.indexOf('serene')] = .1;
    return { id:String(i), genre:'jazz', v:[1], z };
  });
  const mix = () => mixesFrom({list}, {assign:[0,0,0], cents:[[1]]})[0];
  assert.equal(mix().name, 'tender');
  assert.equal(mix().also, undefined);
  for (const t of list) t.z.fill(0);
  assert.equal(mix().name, 'Mix 1');
});
