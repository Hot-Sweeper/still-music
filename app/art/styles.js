// Still Music cover art: the kinds of drawing a pack or a person can choose (contracts/settings.json,
// covers.style). A style narrows what the engine may pick from; the song's sound still decides which
// of them, how it stands and how it is lit, so two songs never look the same.
//   families: the only ones it draws, a higher number is drawn more often
//   textures, optics: the only surfaces and lenses it takes (none: [], left out: as the song asks)
//   light: true on paper, false in the dark, left out as the song asks
export const STYLES = {
  shapes: { families: { bauhaus: 0.3, orbits: 0.2, spiro: 0.15, moire: 0, emboss: 0.1, facets: 0.05, blocks: 0 }, textures: [], optics: [] },
  clay: { families: { clay: 0.35, gel: 0.15, papercut: 0.1, dunes: 0.1 }, textures: ['film', 'paper'] },
  paper: { families: { papercut: 0.25, origami: 0.25, riso: 0.15, contour: 0.1, halftone: 0.1 }, textures: ['paper', 'print'], optics: [], light: true },
  nature: { families: { dunes: 0.15, ridges: 0.2, painting: 0.2, topo: 0.1, marble: 0.05, cells: 0 }, textures: ['film', 'paper'] },
  night: { families: { milkyway: 0.2, aurora: 0.2, ridges: 0.15, galaxy: 0.05, synthwave: 0.1, orbits: 0.05 }, textures: ['film'], light: false },
  screen: { families: { pixelscape: 0.25, pixel: 0.15, wire: 0.1, scope: 0.1, risegrid: 0.1, synthwave: 0.05 }, textures: ['crt', 'dither'], optics: [], light: false },
  silk: { families: { silk: 0.3, smoke: 0.1, glass: 0.1, stained: 0.1, iris: 0, chrome: 0 }, textures: ['film'], light: false },
};
export const STYLE_NAMES = Object.keys(STYLES);
