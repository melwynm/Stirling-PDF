import { Select } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { TimestampPdfParameters, FALLBACK_TSA_PRESETS } from '@app/hooks/tools/timestampPdf/useTimestampPdfParameters';
import { useAppConfig } from '@app/contexts/AppConfigContext';
import { Z_INDEX_AUTOMATE_DROPDOWN } from '@app/styles/zIndex';

interface TimestampPdfSettingsProps {
  parameters: TimestampPdfParameters;
  onParameterChange: <K extends keyof TimestampPdfParameters>(key: K, value: TimestampPdfParameters[K]) => void;
  disabled?: boolean;
}

const TimestampPdfSettings = ({ parameters, onParameterChange, disabled = false }: TimestampPdfSettingsProps) => {
  const { t } = useTranslation();
  const { config } = useAppConfig();

  const presets = config?.timestampTsaPresets ?? FALLBACK_TSA_PRESETS;
  const defaultUrl = config?.timestampDefaultTsaUrl || presets[0]?.url || null;

  // Presets first, then the administrator's own servers. Select rejects duplicate values.
  const options = new Map(presets.map((preset) => [preset.url, preset.label]));
  for (const url of [...(config?.timestampCustomTsaUrls ?? []), defaultUrl]) {
    if (url && !options.has(url)) {
      options.set(url, url);
    }
  }

  return (
    <Select
      label={t('timestampPdf.options.tsaUrl.label', 'Timestamp server')}
      description={t(
        'timestampPdf.options.note',
        'Only a SHA-256 hash of your document is sent to the timestamp server, never the PDF itself.'
      )}
      data={Array.from(options, ([value, label]) => ({ value, label }))}
      value={parameters.tsaUrl || defaultUrl}
      onChange={(value) => onParameterChange('tsaUrl', value ?? '')}
      allowDeselect={false}
      disabled={disabled}
      comboboxProps={{ withinPortal: true, zIndex: Z_INDEX_AUTOMATE_DROPDOWN }}
    />
  );
};

export default TimestampPdfSettings;
