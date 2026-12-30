import type { PageRect, RGBA } from "@app/tools/pdfTextEditor/types";

// What a scan edit remembers about a run. Kept apart from the code that works
// on it, so the text run model can hold it without importing the editor.

/** A base-14 face and its metrics, per 1000 em. */
export interface Face {
  family: string;
  bold: string;
  cap: number;
  asc: number;
  xh: number;
}

export interface ScanInk {
  fill: RGBA;
  /** Box around the scanned glyphs and their blur, raw page space. */
  rect: PageRect;
  /** The glyphs' solid body without the blur: what the letters measure. */
  body: PageRect;
  /** Where the glyph bodies sit, or null when the rows give no clear edge. */
  baseline: number | null;
  /** Top of the lowercase band (the x-height), or null when the rows show none. */
  xLine: number | null;
  /** The darkest ink: the colour before the scan's blur lightened it. */
  core: RGBA;
  /** The paper around the glyphs: what a cover over them should be. */
  paper: RGBA;
  /** Share of the ink box that is solid ink: how heavy the strokes are. */
  density: number;
  /** Centre x of each separate glyph, raw page space, left to right. */
  glyphCenters: number[];
  /** A box edge sits just left / right of the glyphs (OCR may read it as "["). */
  edgeLeft: boolean;
  edgeRight: boolean;
}

/** A copy of the page's pixels over `rect`, to move scanned words around. */
export interface PixelPatch {
  rgba: Uint8Array;
  width: number;
  height: number;
  /** The page area the pixels cover, raw page space. */
  rect: PageRect;
}

export interface ScanWord {
  text: string;
  /** Char offset of the word within its line. */
  start: number;
  x: number;
  right: number;
  ptr: number;
  extraPtrs?: number[];
  container: number;
  fontSize: number;
}

export interface ScanLine {
  text: string;
  baseline: number;
  /** OCR's glyph box height above the baseline. */
  height: number;
  words: ScanWord[];
}

// How scanned text is redrawn: one face, size and colour for a whole block.
export interface ScanStyle {
  family: string;
  fontSize: number;
  /** Horizontal scale that gives the face the scan's letter widths. */
  stretch: number;
  ink: RGBA;
  /** Outline that thickens the strokes to the scan's weight, in points. */
  weight: number;
  /** Blur, in render pixels, that softens drawn text to the scan's focus. */
  softness: number;
}

/** A move or restyle the user applied to the whole block. */
export interface ScanOverride {
  dx: number;
  dy: number;
  family?: string;
  fontSize?: number;
  fill?: RGBA;
}

export interface SpanInk {
  ink: ScanInk;
  /** Paper colour right around the span. */
  paper: RGBA;
  baseline: number;
  /** The OCR text of the span, minus any box edge it read as a bracket. */
  original: string;
  dropLead: boolean;
  dropTrail: boolean;
}

export interface ScanEditState {
  lines: ScanLine[];
  fontPtr: number;
  /** Covers and visible text currently on the page. */
  created: number[];
  /** Visible text only, a subset of `created`. */
  textPtrs: number[];
  /** "line:word" keys of original words currently lifted off the page. */
  lifted: Set<string>;
  inks: Map<string, SpanInk | null>;
  /** Scanned pixels of words, copied for moving them. */
  patches: Map<string, PixelPatch | null>;
  override: ScanOverride;
  /** The block's style, and its glyph height above the baseline. */
  block?: { style: ScanStyle; top: number } | null;
  /** Styles for text in the block that the scan sets at another size. */
  classes: Array<{ style: ScanStyle; top: number }>;
  face?: Face | null;
  nearbyFace?: Face | null;
  neighbours?: PlacedWord[];
}

export interface PlacedWord {
  x: number;
  right: number;
  baseline: number;
}
