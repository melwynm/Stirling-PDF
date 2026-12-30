import { Button as MantineButton } from "@mantine/core";
import { forwardRef } from "react";
import type { ComponentPropsWithoutRef, CSSProperties, ReactNode } from "react";

export type ButtonVariant = "primary" | "secondary" | "tertiary";
export type ButtonAccent = "default" | "neutral" | "danger";
export type ButtonSize = "sm" | "md" | "lg" | "xl";

type ButtonOwnProps = {
  /** primary = solid, secondary = outlined, tertiary = tinted on hover. */
  variant?: ButtonVariant;
  accent?: ButtonAccent;
  size?: ButtonSize;
  justify?: "center" | "start" | "end" | "between";
  px?: "none" | "xs" | "sm" | "md" | "lg";
  leftSection?: ReactNode;
  rightSection?: ReactNode;
  loading?: boolean;
  fullWidth?: boolean;
  style?: CSSProperties;
  children?: ReactNode;
};

export type ButtonProps = ButtonOwnProps &
  Omit<ComponentPropsWithoutRef<"button">, keyof ButtonOwnProps | "color">;

const HEIGHT = { sm: 30, md: 36, lg: 42, xl: 48 };
const VARIANT = {
  primary: "filled",
  secondary: "default",
  tertiary: "subtle",
};
const COLOR = { default: "blue", neutral: "gray", danger: "red" };
const JUSTIFY = {
  center: "center",
  start: "flex-start",
  end: "flex-end",
  between: "space-between",
};

/** The text editor's button: square when it only holds an icon. */
export const Button = forwardRef<HTMLButtonElement, ButtonProps>(
  function Button(
    {
      variant = "primary",
      accent = "default",
      size = "sm",
      justify = "center",
      px,
      leftSection,
      rightSection,
      fullWidth = false,
      style,
      children,
      ...rest
    },
    ref,
  ) {
    const iconOnly =
      (children == null || children === false || children === "") &&
      !fullWidth &&
      Boolean(leftSection ?? rightSection);
    const height = HEIGHT[size];
    // Subtle grey text is too faint for a toolbar; keep the normal text colour.
    const quiet = accent === "neutral" && variant !== "primary";

    return (
      <MantineButton
        {...rest}
        ref={ref}
        variant={VARIANT[variant]}
        color={COLOR[accent]}
        c={
          quiet
            ? "var(--mantine-color-text)"
            : accent === "danger" && variant === "secondary"
              ? "red"
              : undefined
        }
        size={size}
        h={height}
        w={iconOnly ? height : undefined}
        px={iconOnly || px === "none" ? 0 : px}
        justify={JUSTIFY[justify]}
        fullWidth={fullWidth}
        leftSection={iconOnly ? undefined : leftSection}
        rightSection={iconOnly ? undefined : rightSection}
        style={{ flexShrink: 0, ...style }}
      >
        {iconOnly ? (leftSection ?? rightSection) : children}
      </MantineButton>
    );
  },
);
