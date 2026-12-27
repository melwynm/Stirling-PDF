import { Switch } from "@mantine/core";

interface ToggleSwitchProps {
  checked: boolean;
  onChange: (checked: boolean) => void;
  label?: string;
  description?: string;
  "aria-label"?: string;
  "aria-labelledby"?: string;
  disabled?: boolean;
  size?: "sm" | "md";
  id?: string;
  "data-testid"?: string;
}

export function ToggleSwitch({ onChange, ...rest }: ToggleSwitchProps) {
  return (
    <Switch
      {...rest}
      onChange={(event) => onChange(event.currentTarget.checked)}
    />
  );
}
