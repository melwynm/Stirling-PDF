import { Checkbox, NumberInput, Stack } from "@mantine/core";
import { useTranslation } from "react-i18next";
import {
  AutoRotateParameters,
  AutoRotateDetectionMode,
} from "@app/hooks/tools/autoRotate/useAutoRotateParameters";
import ButtonSelector from "@app/components/shared/ButtonSelector";

interface AutoRotateSettingsProps {
  parameters: AutoRotateParameters;
  onParameterChange: <K extends keyof AutoRotateParameters>(
    key: K,
    value: AutoRotateParameters[K],
  ) => void;
  disabled?: boolean;
}

const AutoRotateSettings = ({
  parameters,
  onParameterChange,
  disabled = false,
}: AutoRotateSettingsProps) => {
  const { t } = useTranslation();

  return (
    <Stack gap="md">
      <ButtonSelector
        label={t("autoRotate.detectionMode.title", "Detection method")}
        value={parameters.detectionMode}
        onChange={(value: AutoRotateDetectionMode) =>
          onParameterChange("detectionMode", value)
        }
        options={[
          { value: "auto", label: t("autoRotate.detectionMode.auto", "Auto") },
          {
            value: "text",
            label: t("autoRotate.detectionMode.text", "Text only"),
          },
          {
            value: "osd",
            label: t("autoRotate.detectionMode.osd", "OCR only"),
          },
        ]}
        disabled={disabled}
      />

      <NumberInput
        label={t(
          "autoRotate.confidenceThreshold.title",
          "Confidence threshold",
        )}
        min={0}
        step={1}
        disabled={disabled}
        value={parameters.confidenceThreshold}
        onChange={(value) =>
          onParameterChange(
            "confidenceThreshold",
            typeof value === "number" ? value : 14,
          )
        }
      />

      <Checkbox
        label={t(
          "autoRotate.inferUndetected.title",
          "Rotate low confidence pages to match",
        )}
        disabled={disabled}
        checked={parameters.inferUndetected}
        onChange={(event) =>
          onParameterChange("inferUndetected", event.currentTarget.checked)
        }
      />
    </Stack>
  );
};

export default AutoRotateSettings;
