import { useTranslation } from 'react-i18next';
import { useToolOperation, ToolOperationConfig, ToolType } from '@app/hooks/tools/shared/useToolOperation';
import { createStandardErrorHandler } from '@app/utils/toolErrorHandler';

export interface ManageAttachmentsParameters {
  renames: { oldName: string; newName: string }[];
  deletions: string[];
  additions: File[];
  convertToPdfA3b: boolean;
}

export const buildManageAttachmentsFormData = (parameters: ManageAttachmentsParameters, file: File): FormData => {
  const { renames, deletions, additions, convertToPdfA3b } = parameters;
  const formData = new FormData();
  formData.append('fileInput', file);
  formData.append('opsJson', JSON.stringify({ renames, deletions }));
  additions.forEach((attachment) => formData.append('attachments', attachment, attachment.name));
  formData.append('convertToPdfA3b', String(convertToPdfA3b));
  return formData;
};

const manageAttachmentsOperationConfig: ToolOperationConfig<ManageAttachmentsParameters> = {
  toolType: ToolType.singleFile,
  buildFormData: buildManageAttachmentsFormData,
  operationType: 'addAttachments',
  endpoint: '/api/v1/misc/batch-process-attachments',
};

/** Applies every pending change to a document's attachments in one request. */
export const useManageAttachmentsOperation = () => {
  const { t } = useTranslation();

  return useToolOperation<ManageAttachmentsParameters>({
    ...manageAttachmentsOperationConfig,
    getErrorMessage: createStandardErrorHandler(t('AddAttachmentsRequest.error.failed', 'The attachments could not be changed.'))
  });
};
