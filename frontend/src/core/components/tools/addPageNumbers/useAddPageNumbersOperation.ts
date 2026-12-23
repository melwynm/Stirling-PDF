import i18n from 'i18next';
import { useTranslation } from 'react-i18next';
import { ToolType, useToolOperation } from '@app/hooks/tools/shared/useToolOperation';
import { createStandardErrorHandler } from '@app/utils/toolErrorHandler';
import { pdfWorkerManager } from '@app/services/pdfWorkerManager';
import {
  AddPageNumbersParameters,
  BACKEND_INT_MAX,
  defaultParameters,
} from '@app/components/tools/addPageNumbers/useAddPageNumbersParameters';

const countPages = async (file: File): Promise<number> => {
  try {
    const pdf = await pdfWorkerManager.createDocument(await file.arrayBuffer(), {
      disableAutoFetch: true,
      disableStream: true,
    });
    const pageCount = pdf.numPages;
    pdfWorkerManager.destroyDocument(pdf);
    return pageCount;
  } catch (error) {
    throw new Error(
      i18n.t('addPageNumbers.error.pageCount', 'Could not count the pages of {{name}}.', { name: file.name }),
      { cause: error }
    );
  }
};

/** With Bates numbering, each file starts one past the last page of the file before it. */
export const addPageNumbersParamsPerFile = async (
  parameters: AddPageNumbersParameters,
  files: File[]
): Promise<AddPageNumbersParameters[]> => {
  if (parameters.numberingStyle !== 'bates') {
    return files.map(() => parameters);
  }

  const paramsPerFile: AddPageNumbersParameters[] = [];
  let startingNumber = parameters.startingNumber;
  for (const file of files) {
    const nextStartingNumber = startingNumber + (await countPages(file));
    if (nextStartingNumber - 1 > BACKEND_INT_MAX) {
      throw new Error(
        i18n.t(
          'addPageNumbers.error.batesLimit',
          'Bates numbers cannot go past {{max}}. Choose a lower starting number.',
          { max: BACKEND_INT_MAX }
        )
      );
    }
    paramsPerFile.push({ ...parameters, startingNumber });
    startingNumber = nextStartingNumber;
  }
  return paramsPerFile;
};

export const buildAddPageNumbersFormData = (toolParameters: AddPageNumbersParameters, file: File): FormData => {
  // Automations saved before Bates numbering existed lack its fields
  const parameters = { ...defaultParameters, ...toolParameters };
  const bates = parameters.numberingStyle === 'bates';
  const formData = new FormData();
  formData.append('fileInput', file);
  formData.append('customMargin', parameters.customMargin);
  formData.append('position', String(parameters.position));
  formData.append('fontSize', String(parameters.fontSize));
  formData.append('fontType', parameters.fontType);
  formData.append('startingNumber', String(parameters.startingNumber));
  formData.append('pagesToNumber', bates ? '' : parameters.pagesToNumber);
  formData.append(
    'customText',
    bates ? `${parameters.batesPrefix}{n}${parameters.batesSuffix}` : parameters.customText
  );
  formData.append('zeroPad', String(bates ? parameters.batesDigits : parameters.zeroPad));

  return formData;
};

export const addPageNumbersOperationConfig = {
  toolType: ToolType.singleFile,
  buildFormData: buildAddPageNumbersFormData,
  paramsPerFile: addPageNumbersParamsPerFile,
  // A Bates set with a gap would have to be renumbered by hand
  allOrNothing: (parameters: AddPageNumbersParameters) => parameters.numberingStyle === 'bates',
  operationType: 'addPageNumbers',
  endpoint: '/api/v1/misc/add-page-numbers',
  defaultParameters,
} as const;

export const useAddPageNumbersOperation = () => {
  const { t } = useTranslation();

  return useToolOperation<AddPageNumbersParameters>({
    ...addPageNumbersOperationConfig,
    getErrorMessage: createStandardErrorHandler(
      t('addPageNumbers.error.failed', 'An error occurred while adding page numbers to the PDF.')
    ),
  });
};