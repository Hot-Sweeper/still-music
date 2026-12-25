import { accountService } from './account-service.js';

// The same closed set is used when checking a package and drawing a remote manifest.
// Never interpolate a plugin-supplied path, SVG or URL in the app.
export const pluginIcons = ['note', 'play', 'radio', 'playlist', 'globe'];
export function pluginIcon(p) {
  if (pluginIcons.includes(p.icon)) return p.icon;
  if (supportsAccount(p)) return 'play';
  return p.kind === 'music-source' ? 'note' : 'globe';
}

// Only host-owned account adapters (account-service.js) can offer sign-in. A host permission
// alone never opts a plugin in.
export const supportsAccount = (p) => !!accountService?.supports(p);
