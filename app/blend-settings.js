// Settings, Sound, under Smart crossfade: how a blend sounds (TRANSITIONS in chain.js) and how much.
// Filter and reverb, subtle, by default. Both are in the contract, so a pack may give them another default.

import { TRANSITIONS, AMOUNTS } from './chain.js';
import { words } from './words.js';

// Its words: strings/en.json and de.json under "blend." (words.js).

/** `store` is app.js's settings (its get and set), `lang` 'en' or 'de'. */
export function blendSettings({ store, lang }) {
  const W = words('blend', {}, lang);
  const style = () => store.get('xfade-style', 'both'), amount = () => store.get('xfade-amount', 'subtle');
  const choices = (keys, names) => keys.map((value) => ({ value, title: names[value] }));
  return {
    /** What the next blend uses: { style, amount }. */
    fx: () => ({ style: style(), amount: amount() }),
    /** The rows (settings-page.js); Smooth has no amount. */
    rows: () => [
      { key: 'xfade-style', kind: 'chips', title: W.style, note: W.notes[style()], value: style(), choices: choices(TRANSITIONS, W.styles), set: (v) => store.set('xfade-style', v) },
      style() !== 'smooth' && { key: 'xfade-amount', kind: 'chips', title: W.amount, value: amount(), choices: choices(AMOUNTS, W.amounts), set: (v) => store.set('xfade-amount', v) },
    ],
  };
}
