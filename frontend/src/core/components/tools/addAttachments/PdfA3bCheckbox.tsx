import { Checkbox, Group, Text } from "@mantine/core";
import { useTranslation } from "react-i18next";
import LocalIcon from "@app/components/shared/LocalIcon";
import { Tooltip } from "@app/components/shared/Tooltip";

interface PdfA3bCheckboxProps {
  checked: boolean;
  onChange: (checked: boolean) => void;
  disabled?: boolean;
}

const PdfA3bCheckbox = ({ checked, onChange, disabled = false }: PdfA3bCheckboxProps) => {
  const { t } = useTranslation();

  return (
    <Group gap="xs" align="flex-start">
      <Checkbox
        label={
          <Group gap={4}>
            <Text size="sm">{t("attachments.convertToPdfA3b", "Convert to PDF/A-3b")}</Text>
            <Tooltip
              header={{
                title: t("attachments.convertToPdfA3bTooltipHeader", "About PDF/A-3b Conversion")
              }}
              tips={[
                {
                  title: t("attachments.convertToPdfA3bTooltipTitle", "What it does"),
                  description: t(
                    "attachments.convertToPdfA3bTooltip",
                    "PDF/A-3b is an archival format ensuring long-term preservation. It allows embedding arbitrary file formats as attachments. Conversion requires Ghostscript and may take longer for large files."
                  )
                }
              ]}
              sidebarTooltip={true}
              pinOnClick={true}
            >
              <LocalIcon icon="info-outline-rounded" width="1.25rem" height="1.25rem" style={{ color: 'var(--icon-files-color)', cursor: 'help' }} />
            </Tooltip>
          </Group>
        }
        description={t("attachments.convertToPdfA3bDescription", "Creates an archival PDF with embedded attachments")}
        checked={checked}
        onChange={(event) => onChange(event.currentTarget.checked)}
        disabled={disabled}
        styles={{ root: { flex: 1 } }}
      />
    </Group>
  );
};

export default PdfA3bCheckbox;
