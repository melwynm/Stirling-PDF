/**
 * Which gesture the pointer is over: the frame, the right edge, or the text
 * interior. The right edge re-wraps the run to a new width; the rest of the
 * frame moves it.
 */
export type EdgeZone = "move" | "resize" | null;

/** Grab band around the box, in CSS px. Matches the visible ring's reach. */
const EDGE_PX = 7;

/** The band never takes more than this share of the box on either side. */
const MAX_EDGE_SHARE = 0.25;

/**
 * Classify a pointer position against a run's own box.
 *
 * The box is contentEditable, so handles cannot be child elements without
 * becoming editable content. Hit-testing the border band instead gives the
 * same affordance with no DOM inside the editable region.
 *
 * The band narrows on a small box: a page fitted to a phone draws a line of
 * text less than two bands high, and it would be all frame, with nowhere to
 * put the caret.
 */
export function edgeZoneAt(
  box: Pick<DOMRect, "left" | "right" | "top" | "bottom">,
  clientX: number,
  clientY: number,
  canResize: boolean,
): EdgeZone {
  const bandX = Math.min(EDGE_PX, (box.right - box.left) * MAX_EDGE_SHARE);
  const bandY = Math.min(EDGE_PX, (box.bottom - box.top) * MAX_EDGE_SHARE);
  const nearLeft = clientX - box.left <= bandX;
  const nearRight = box.right - clientX <= bandX;
  const nearTop = clientY - box.top <= bandY;
  const nearBottom = box.bottom - clientY <= bandY;
  if (canResize && nearRight && !nearTop && !nearBottom) return "resize";
  if (nearTop || nearBottom || nearLeft || nearRight) return "move";
  return null;
}
