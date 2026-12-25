// Every cover family the engine can pick: each object material (drawn over a form, a backdrop and a
// light, see objects.js) and each scene. Stubs (not drawn yet) are left out.
import { MATERIALS } from './materials/index.js';
import { SCENES } from './scenes/index.js';
import { objectFamily } from './objects.js';
export { TEXTURES } from './textures/index.js';

export const FAMILY = {
  ...Object.fromEntries(Object.values(MATERIALS).map((m) => [m.name, objectFamily(m)])),
  ...SCENES,
};
