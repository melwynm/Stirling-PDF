import type { CSSProperties, ReactElement } from "react";
import { LocalIcon } from "@app/components/shared/LocalIcon";

// One literal per icon: the build bundles only the names it finds in the source.
const ICONS = {
  "align-center-horizontal": <LocalIcon icon="align-vertical-center" />,
  "align-center-vertical": <LocalIcon icon="align-horizontal-center" />,
  "align-end-horizontal": <LocalIcon icon="align-vertical-bottom" />,
  "align-end-vertical": <LocalIcon icon="align-horizontal-right" />,
  "align-start-horizontal": <LocalIcon icon="align-vertical-top" />,
  "align-start-vertical": <LocalIcon icon="align-horizontal-left" />,
  "arrow-down": <LocalIcon icon="arrow-downward-rounded" />,
  "arrow-up": <LocalIcon icon="arrow-upward-rounded" />,
  "bring-to-front": <LocalIcon icon="flip-to-front-rounded" />,
  "case-sensitive": <LocalIcon icon="match-case-rounded" />,
  check: <LocalIcon icon="check-rounded" />,
  "chevron-down": <LocalIcon icon="keyboard-arrow-down-rounded" />,
  "chevron-right": <LocalIcon icon="chevron-right-rounded" />,
  "chevron-up": <LocalIcon icon="keyboard-arrow-up-rounded" />,
  "circle-question-mark": <LocalIcon icon="help-outline-rounded" />,
  download: <LocalIcon icon="download-rounded" />,
  "ellipsis-vertical": <LocalIcon icon="more-vert" />,
  "external-link": <LocalIcon icon="open-in-new-rounded" />,
  "file-text": <LocalIcon icon="description-outline-rounded" />,
  "file-up": <LocalIcon icon="upload-file-outline-rounded" />,
  "flip-horizontal-2": <LocalIcon icon="flip-rounded" />,
  "image-plus": <LocalIcon icon="add-photo-alternate-outline-rounded" />,
  image: <LocalIcon icon="image-outline-rounded" />,
  italic: <LocalIcon icon="format-italic-rounded" />,
  layers: <LocalIcon icon="layers-outline-rounded" />,
  lock: <LocalIcon icon="lock-outline" />,
  "lock-open": <LocalIcon icon="lock-open-outline-rounded" />,
  merge: <LocalIcon icon="call-merge-rounded" />,
  minus: <LocalIcon icon="remove-rounded" />,
  move: <LocalIcon icon="open-with-rounded" />,
  pencil: <LocalIcon icon="edit-outline-rounded" />,
  plus: <LocalIcon icon="add-rounded" />,
  "redo-2": <LocalIcon icon="redo-rounded" />,
  "rotate-ccw": <LocalIcon icon="rotate-left-rounded" />,
  "rotate-cw": <LocalIcon icon="rotate-right-rounded" />,
  search: <LocalIcon icon="search-rounded" />,
  "send-to-back": <LocalIcon icon="flip-to-back-rounded" />,
  "sliders-horizontal": <LocalIcon icon="tune-rounded" />,
  "square-dashed": <LocalIcon icon="select" />,
  spline: <LocalIcon icon="gesture-rounded" />,
  split: <LocalIcon icon="call-split-rounded" />,
  table: <LocalIcon icon="table-outline" />,
  trash: <LocalIcon icon="delete-outline-rounded" />,
  type: <LocalIcon icon="title-rounded" />,
  "undo-2": <LocalIcon icon="undo-rounded" />,
  x: <LocalIcon icon="close-rounded" />,
} satisfies Record<string, ReactElement>;

export type IconName = keyof typeof ICONS;

export interface IconProps {
  name: IconName;
  /** Rendered width and height in px, or any CSS length. */
  size?: number | string;
  className?: string;
  style?: CSSProperties;
  /** Accessible label; without one the icon is hidden from screen readers. */
  title?: string;
}

/** The text editor's icons, drawn with the app's own icon set. */
export function Icon({
  name,
  size = 16,
  className,
  style,
  title,
}: IconProps) {
  return (
    <span
      className={className}
      style={{ display: "inline-flex", fontSize: size, lineHeight: 0, ...style }}
      role={title ? "img" : undefined}
      aria-label={title}
      aria-hidden={title ? undefined : true}
    >
      {ICONS[name]}
    </span>
  );
}
