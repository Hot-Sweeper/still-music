/* Where the parts of Still Music sit, from what the packs and the person chose (contracts/
   layouts.json; still-ecosystem plans/PACK-FORMAT.md, Layouts). Pure: options in, places out.
   app.js paintLayout writes the places on #app as data attributes and app.css places by them,
   so a change is one style pass: no part is built again and the music never waits for it. */

/** The value of an option, else its usual one (what the app does without a pack). */
const at = (options, key, usual) => options?.[key] ?? usual;

/**
 * The places for a window: { libSide, libView, playing, player, tabs, mini, playerOpen }.
 * phone: the narrow layout; tall: a portrait window; side: the now playing panel is open.
 */
export function places(options, { phone = false, tall = false, side = false } = {}) {
  if (phone) {
    return {
      libSide: 'left', libView: at(options, 'library.view', 'list'), playing: 'right', player: 'bottom',
      tabs: at(options, 'tabs.position', 'bottom'), mini: at(options, 'mini.style', 'floating'), playerOpen: at(options, 'player.open', 'full'),
    };
  }
  const player = at(options, 'player.position', 'bottom');
  return {
    libSide: at(options, 'library.side', 'left'), libView: at(options, 'library.view', 'list'), playing: at(options, 'playing.side', 'right'),
    // In a portrait window the open panel and the bar are one surface under the page: a floating bar joins it.
    player: player === 'floating' && tall && side ? 'bottom' : player,
    tabs: 'bottom', mini: 'floating', playerOpen: 'full',
  };
}

/** The parts named in `order`, in that order; a part left out is hidden, one with nothing to show is skipped. */
export const inOrder = (order, parts) => order.map((k) => parts[k]).filter(Boolean);

/** Every section Home can show, in the order it has without a pack. */
export const HOME = ['shortcuts', 'recent', 'foryou', 'releases', 'discover', 'mixes', 'playlists', 'added', 'missing'];
/** The five buttons in the middle of the player bar, by the command each gives. */
export const BUTTONS = { shuffle: 'shuffle', previous: 'prev', play: 'play', next: 'next', repeat: 'repeat' };

/**
 * What a trigger does now: the action's name, or null for nothing. The engine answers for the form the
 * window has, and for the mouse and keys a narrow window still has (app.js, startPacks input).
 */
export function actionOf(packs, contract, trigger) {
  const name = packs ? packs.resolved.gestures[trigger]?.value : contract?.gestures?.find((x) => x.trigger === trigger)?.default;
  return name && name !== 'none' ? name : null;
}
