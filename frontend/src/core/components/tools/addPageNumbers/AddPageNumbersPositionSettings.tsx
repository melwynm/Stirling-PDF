/**
 * AddPageNumbersPositionSettings - Position & Pages step
 */

import { Group, Stack, TextInput, NumberInput, Divider, Text } from "@mantine/core";
import { useTranslation } from "react-i18next";
import {
  AddPageNumbersParameters,
  BACKEND_INT_MAX,
  BATES_MAX_DIGITS,
  PageNumberingStyle,
  defaultParameters,
} from "@app/components/tools/addPageNumbers/useAddPageNumbersParameters";
import ButtonSelector from "@app/components/shared/ButtonSelector";
import { Tooltip } from "@app/components/shared/Tooltip";
import PageNumberPreview from "@app/components/tools/addPageNumbers/PageNumberPreview";

interface AddPageNumbersPositionSettingsProps {
  parameters: AddPageNumbersParameters;
  onParameterChange: <K extends keyof AddPageNumbersParameters>(key: K, value: AddPageNumbersParameters[K]) => void;
  disabled?: boolean;
  file?: File | null;
  showQuickGrid?: boolean;
  /** Automations number each file on its own, so Bates numbers restart there. */
  automation?: boolean;
}

const AddPageNumbersPositionSettings = ({
  parameters,
  onParameterChange,
  disabled = false,
  file = null,
  showQuickGrid = true,
  automation = false
}: AddPageNumbersPositionSettingsProps) => {
  const { t } = useTranslation();
  const bates = parameters.numberingStyle === 'bates';

  return (
    <Stack gap="lg">
      {/* Position Selection */}
      <Stack gap="md">
        <PageNumberPreview
          parameters={parameters}
          onParameterChange={onParameterChange}
          file={file}
          showQuickGrid={showQuickGrid}
        />
      </Stack>

      <Divider />

      {/* Numbering Style Section */}
      <Stack gap="md">
        <ButtonSelector
          label={t('addPageNumbers.numberingStyle', 'Numbering style')}
          value={parameters.numberingStyle ?? 'pageNumbers'}
          onChange={(style: PageNumberingStyle) => onParameterChange('numberingStyle', style)}
          options={[
            { value: 'pageNumbers', label: t('addPageNumbers.styles.pageNumbers', 'Page numbers') },
            { value: 'bates', label: t('addPageNumbers.styles.bates', 'Bates') },
          ]}
          disabled={disabled}
        />

        {bates && (
          <>
            <Text size="xs" c="dimmed">
              {automation
                ? t('addPageNumbers.batesInfoAutomation', 'Numbers every page with a fixed number of digits, such as ABC000001. In an automation, each file starts again from the starting number.')
                : t('addPageNumbers.batesInfo', 'Numbers every page with a fixed number of digits, such as ABC000001. Numbering carries on across all the selected files, in the order shown.')}
            </Text>
            <Group grow align="flex-end" wrap="nowrap">
              <TextInput
                label={t('addPageNumbers.batesPrefix', 'Prefix')}
                value={parameters.batesPrefix ?? ''}
                onChange={(e) => onParameterChange('batesPrefix', e.currentTarget.value)}
                disabled={disabled}
              />
              <TextInput
                label={t('addPageNumbers.batesSuffix', 'Suffix')}
                value={parameters.batesSuffix ?? ''}
                onChange={(e) => onParameterChange('batesSuffix', e.currentTarget.value)}
                disabled={disabled}
              />
            </Group>
            <NumberInput
              label={t('addPageNumbers.batesDigits', 'Digits')}
              value={parameters.batesDigits ?? defaultParameters.batesDigits}
              onChange={(v) => onParameterChange('batesDigits', typeof v === 'number' ? v : defaultParameters.batesDigits)}
              min={1}
              max={BATES_MAX_DIGITS}
              allowDecimal={false}
              disabled={disabled}
            />
          </>
        )}
      </Stack>

      <Divider />

      {/* Pages & Starting Number Section */}
      <Stack gap="md">
        <Text size="sm" fw={500} mb="xs">{t('addPageNumbers.pagesAndStarting', 'Pages & Starting Number')}</Text>

        {!bates && (
          <Tooltip content={t('pageSelectionPrompt', 'Custom Page Selection (Enter a comma-separated list of page numbers 1,5,6 or Functions like 2n+1)')}>
            <TextInput
              label={t('addPageNumbers.selectText.5', 'Pages to Number')}
              value={parameters.pagesToNumber || ''}
              onChange={(e) => onParameterChange('pagesToNumber', e.currentTarget.value)}
              placeholder={t('addPageNumbers.numberPagesDesc', 'e.g., 1,3,5-8 or leave blank for all pages')}
              disabled={disabled}
            />
          </Tooltip>
        )}

        <Tooltip content={t('startingNumberTooltip', 'The first number to display. Subsequent pages will increment from this number.')}>
          <NumberInput
            label={t('addPageNumbers.selectText.4', 'Starting Number')}
            value={parameters.startingNumber}
            onChange={(v) => onParameterChange('startingNumber', typeof v === 'number' ? v : 1)}
            min={1}
            max={BACKEND_INT_MAX}
            allowDecimal={false}
            disabled={disabled}
          />
        </Tooltip>
      </Stack>
    </Stack>
  );
};

export default AddPageNumbersPositionSettings;
