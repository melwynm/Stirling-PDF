import { Stack, TextInput } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { CreatePortfolioParameters } from '@app/hooks/tools/createPortfolio/useCreatePortfolioParameters';

interface CreatePortfolioSettingsProps {
  parameters: CreatePortfolioParameters;
  onParameterChange: <K extends keyof CreatePortfolioParameters>(key: K, value: CreatePortfolioParameters[K]) => void;
  disabled?: boolean;
}

const CreatePortfolioSettings = ({ parameters, onParameterChange, disabled = false }: CreatePortfolioSettingsProps) => {
  const { t } = useTranslation();

  return (
    <Stack gap="md">
      <TextInput
        label={t('createPortfolio.coverTitle', 'Cover page title')}
        description={t('createPortfolio.coverTitleInfo', "The heading on the cover page, shown by PDF readers that don't support portfolios.")}
        placeholder={t('createPortfolio.coverTitlePlaceholder', 'PDF Portfolio')}
        value={parameters.coverTitle}
        onChange={(event) => onParameterChange('coverTitle', event.currentTarget.value)}
        disabled={disabled}
      />
    </Stack>
  );
};

export default CreatePortfolioSettings;
