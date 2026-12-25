import test from 'node:test';
import assert from 'node:assert/strict';
import './words-setup.mjs';
import { createPluginsUI } from '../../app/plugins.js';
import { pluginExtras } from '../../app/plugin-extras.js';

test('desktop and phone web expose each opt-in under its own extension', async t => {
  const events = {};
  globalThis.document = {addEventListener(k,f){ events[k] = f; },querySelector(){return null;}};
  globalThis.window = {};
  t.after(() => { delete globalThis.window; delete globalThis.document; });
  for (const phone of [false,true]) {
    const p = {id:'test.extra', kind:'music-extension', version:'1.0.0', enabled:true, name:'Example',
      description:'Test', state:'running', capabilities:['theme','context'], sha256:'1234',source:{type:'file'},
      theme:{oled:{canvas:'#000000',surface:'#111111',text:'#ffffff',muted:'#aaaaaa',accent:'#ffccff'}}};
    const home = {connected:true,conf:{base:'home'},call:async()=>({plugins:[p]})};
    const store = new Map(), css = new Map();
    const root = {dataset:{theme:'oled'},style:{setProperty:css.set.bind(css),removeProperty:css.delete.bind(css)}};
    const extras = pluginExtras({home,store,root,learning:()=>false,changed(){},failed(){assert.fail()}});
    const ui = createPluginsUI({lang:phone?'de':'en',phone:()=>phone,home,extras,esc:String,toast:assert.fail});
    await ui.load();
    const html = ui.section();
    assert.match(html,/data-plug-act="context" disabled/);
    assert.match(html,phone?/Diese Farben verwenden/:/Use these colors/);
    const target = {dataset:{plugAct:'theme',plug:p.id},closest(){return this;}};
    await events.click({target});
    assert.equal(css.get('--still-accent'),'#ffccff');
    assert.match(ui.section(),/aria-checked="true" data-plug-act="theme"/);
    await events.click({target});
    assert.equal(css.size,0);
  }
});
