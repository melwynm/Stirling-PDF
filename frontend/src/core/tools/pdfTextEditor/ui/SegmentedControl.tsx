import { SegmentedControl as MantineSegmentedControl } from "@mantine/core";
import type { CSSProperties, ReactNode } from "react";

interface SegmentedControlProps<T extends string> {
  options: { label: ReactNode; value: T; disabled?: boolean }[];
  value: T;
  onChange: (value: T) => void;
  size?: "xs" | "sm" | "md" | "lg";
  fullWidth?: boolean;
  disabled?: boolean;
  /** Accessible name for the group. */
  ariaLabel?: string;
  className?: string;
  style?: CSSProperties;
}

/** A single choice whose value keeps its type. */
export function SegmentedControl<T extends string>({
  options,
  onChange,
  ariaLabel,
  ...rest
}: SegmentedControlProps<T>) {
  return (
    <MantineSegmentedControl
      {...rest}
      data={options}
      onChange={(value) => onChange(value as T)}
      aria-label={ariaLabel}
    />
  );
}
