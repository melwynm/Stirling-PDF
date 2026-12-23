import { Stack, Text, TextInput } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import {
  FixAccessibilityParameters,
  validateFixAccessibilityParameters,
} from '@app/hooks/tools/accessibility/useFixAccessibilityParameters';

interface FixAccessibilitySettingsProps {
  parameters: FixAccessibilityParameters;
  onParameterChange: <K extends keyof FixAccessibilityParameters>(key: K, value: FixAccessibilityParameters[K]) => void;
  disabled?: boolean;
}

const FixAccessibilitySettings = ({ parameters, onParameterChange, disabled = false }: FixAccessibilitySettingsProps) => {
  const { t } = useTranslation();

  return (
    <Stack gap="md">
      <Text size="xs" c="dimmed">
        {t(
          'checkAccessibility.fix.info',
          'Sets the title and language, makes viewers show the title, and makes the Tab key follow the page structure. Tags and image descriptions have to be added in the program the document was made with.'
        )}
      </Text>
      <TextInput
        label={t('checkAccessibility.fix.title', 'Document title')}
        placeholder={t('checkAccessibility.fix.keepCurrent', 'Leave blank to keep the current one')}
        value={parameters.title}
        onChange={(event) => onParameterChange('title', event.currentTarget.value)}
        disabled={disabled}
      />
      <TextInput
        label={t('checkAccessibility.fix.language', 'Language code, such as en-GB or fr-FR')}
        placeholder={t('checkAccessibility.fix.keepCurrent', 'Leave blank to keep the current one')}
        value={parameters.language}
        onChange={(event) => onParameterChange('language', event.currentTarget.value)}
        error={
          !validateFixAccessibilityParameters(parameters) &&
          t('checkAccessibility.fix.languageInvalid', 'Enter a language code such as en, en-GB or fr-FR')
        }
        disabled={disabled}
      />
    </Stack>
  );
};

export default FixAccessibilitySettings;
