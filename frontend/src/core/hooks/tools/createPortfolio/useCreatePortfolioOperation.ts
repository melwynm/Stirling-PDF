import { useTranslation } from 'react-i18next';
import { useToolOperation, ToolOperationConfig, ToolType } from '@app/hooks/tools/shared/useToolOperation';
import { createStandardErrorHandler } from '@app/utils/toolErrorHandler';
import { getFilenameWithoutExtension } from '@app/utils/fileUtils';
import { CreatePortfolioParameters, defaultParameters } from '@app/hooks/tools/createPortfolio/useCreatePortfolioParameters';

const FILE_PREFIX = 'portfolio_';

export const buildCreatePortfolioFormData = (parameters: CreatePortfolioParameters, files: File[]): FormData => {
  const formData = new FormData();
  files.forEach((file) => formData.append('files', file));
  const title = parameters.coverTitle.trim();
  if (title) {
    formData.append('coverTitle', title);
  }
  return formData;
};

// The first file may be of any type, so the result can't simply reuse its name.
export const nameCreatedPortfolio = async (blob: Blob, originalFiles: File[]): Promise<File[]> => {
  const base = getFilenameWithoutExtension(originalFiles[0]?.name ?? '', { preserveCase: true }) || 'files';
  return [new File([blob], `${FILE_PREFIX}${base}.pdf`, { type: 'application/pdf' })];
};

// Operation configuration for automation
export const createPortfolioOperationConfig: ToolOperationConfig<CreatePortfolioParameters> = {
  toolType: ToolType.multiFile,
  buildFormData: buildCreatePortfolioFormData,
  operationType: 'createPortfolio',
  endpoint: '/api/v1/misc/create-portfolio',
  filePrefix: FILE_PREFIX,
  responseHandler: nameCreatedPortfolio,
  defaultParameters,
};

export const useCreatePortfolioOperation = () => {
  const { t } = useTranslation();

  return useToolOperation<CreatePortfolioParameters>({
    ...createPortfolioOperationConfig,
    getErrorMessage: createStandardErrorHandler(
      t('createPortfolio.error.failed', 'An error occurred while creating the PDF portfolio.')
    ),
  });
};
