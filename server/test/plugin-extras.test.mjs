import test from 'node:test';
import assert from 'node:assert/strict';
import { palettes, savedSounds, contextMatches, pluginExtras } from '../../app/plugin-extras.js';

const oled = {canvas:'#000000', surface:'#111111', text:'#ffffff', muted:'#aaaaaa', accent:'#ffccff'};
test('only legible palettes, exact roles and black OLED', () => {
  assert.deepEqual(palettes({oled}),{oled});
  for (const patch of [{muted:'#444444'},{canvas:'#010101'},{css:'foo'},{accent:'url(a)'}])
    assert.equal(palettes({oled:{...oled,...patch}}),null);
  assert.equal(palettes({light:oled}),null);
});
const song = {title:'Song',artist:'Artist',duration:150};
test('only unambiguous matches, no previews, no free form payload', () => {
  const sounds = savedSounds({sounds:[{...song,url:'private'},song,{...song,duration:'five'}]});
  assert.deepEqual(sounds,[song]);
  assert.deepEqual(savedSounds({sounds:Array(201).fill(song)}),[]);
  const a = {...song,id:'a',title:' song '}, b = {...song,id:'b'};
  assert.deepEqual([...contextMatches([a,b],sounds)],[]);
  assert.deepEqual([...contextMatches([a,{...b,duration:12},{...b,preview:true}],sounds)],['a']);
});
test('opt-in per device, discard late replies and revoke on replacement', async () => {
  let reply, enabled = false;
  const store = new Map(), css = new Map();
  const root = {dataset:{theme:'oled'},style:{setProperty:css.set.bind(css),removeProperty:css.delete.bind(css)}};
  const home = {connected:true,conf:{base:'home'},call:() => new Promise(resolve => {reply = resolve;})};
  const x = pluginExtras({home,store,root,learning:()=>enabled,changed(){},failed(){assert.fail()}});
  const p = {id:'test.colors',enabled:true,sha256:'one',capabilities:['context','theme'],theme:{oled}};
  await x.sync([p]);
  await x.toggle(p,'context',[p]);
  assert.equal(reply,undefined);
  await x.toggle(p,'theme',[p]);
  assert.equal(css.get('--still-accent'),oled.accent);
  root.dataset.theme = 'light'; x.apply();
  assert.equal(css.size,0);
  enabled = true;
  const pending = x.toggle(p,'context',[p]);
  await x.toggle(p,'context',[p]);
  reply({sounds:[song]}); await pending;
  const tracks = [{...song,id:'id'}];
  assert.equal(x.matches(tracks).size,0);
  const active = x.toggle(p,'context',[p]);
  reply({sounds:[song]}); await active;
  assert.ok(x.matches(tracks).has('id'));
  await x.sync([{...p,sha256:'two'}]);
  assert.equal(x.matches(tracks).size,0);
  assert.equal(x.isOn(p,'theme'),false);
});
