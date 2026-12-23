import { useTranslation } from 'react-i18next';
import { useToolOperation, ToolType } from '@app/hooks/tools/shared/useToolOperation';
import { createStandardErrorHandler } from '@app/utils/toolErrorHandler';
import {
  FixAccessibilityParameters,
  defaultParameters,
} from '@app/hooks/tools/accessibility/useFixAccessibilityParameters';

export const buildFixAccessibilityFormData = (parameters: FixAccessibilityParameters, file: File): FormData => {
  const formData = new FormData();
  formData.append('fileInput', file);
  formData.append('title', parameters.title.trim());
  formData.append('language', parameters.language.trim());
  return formData;
};

export const fixAccessibilityOperationConfig = {
  toolType: ToolType.singleFile,
  buildFormData: buildFixAccessibilityFormData,
  operationType: 'checkAccessibility',
  endpoint: '/api/v1/misc/fix-accessibility',
  defaultParameters,
} as const;

export const useFixAccessibilityOperation = () => {
  const { t } = useTranslation();

  return useToolOperation<FixAccessibilityParameters>({
    ...fixAccessibilityOperationConfig,
    getErrorMessage: createStandardErrorHandler(
      t('checkAccessibility.error.fixFailed', 'An error occurred while fixing the PDF.')
    ),
  });
};
