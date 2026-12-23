import { useState, useCallback } from 'react';
import { useTranslation } from 'react-i18next';
import apiClient from '@app/services/apiClient';
import {
  useToolOperation,
  ToolType,
  CustomProcessorResult,
  CustomToolOperationConfig,
  ToolOperationHook,
} from '@app/hooks/tools/shared/useToolOperation';
import { createStandardErrorHandler } from '@app/utils/toolErrorHandler';
import { AutoRotateParameters, defaultParameters } from '@app/hooks/tools/autoRotate/useAutoRotateParameters';

export const AUTO_ROTATE_ENDPOINT = '/api/v1/misc/auto-rotate-pdf';

export type AutoRotateMethod = 'text' | 'osd' | 'inferred' | 'none';

/** Mirrors the backend's AutoRotateAnalysisResult.PageResult. */
export interface AutoRotatePageResult {
  pageNumber: number;
  currentRotation: number;
  correction: number;
  /** Percentage of glyphs sharing a direction (text) or Tesseract OSD score (osd). */
  confidence: number | null;
  method: AutoRotateMethod;
  apply: boolean;
  note?: string | null;
}

export interface AutoRotateReport {
  pages: AutoRotatePageResult[];
  totalPages: number;
  pagesToRotate: number;
  detectedByText: number;
  detectedByOsd: number;
  inferred: number;
  undetected: number;
}

export interface AutoRotateFileReport {
  fileName: string;
  report: AutoRotateReport;
}

/**
 * Asks the server what it would rotate, then has it apply exactly those rotations.
 * The second request sends the detected rotations along, so detection runs only once
 * and the report always matches the result.
 */
export const autoRotateFiles = async (
  parameters: AutoRotateParameters,
  files: File[],
  onReport?: (fileReport: AutoRotateFileReport) => void
): Promise<CustomProcessorResult> => {
  const outputs: File[] = [];

  for (const file of files) {
    const analysisForm = new FormData();
    analysisForm.append('fileInput', file);
    analysisForm.append('detectionMode', parameters.detectionMode);
    analysisForm.append('confidenceThreshold', String(parameters.confidenceThreshold));
    analysisForm.append('inferUndetected', String(parameters.inferUndetected));
    analysisForm.append('dryRun', 'true');

    const { data: report } = await apiClient.post<AutoRotateReport>(AUTO_ROTATE_ENDPOINT, analysisForm);
    onReport?.({ fileName: file.name, report });

    const pageRotations = report.pages
      .filter((page) => page.apply && page.correction !== 0)
      .map((page) => ({ pageNumber: page.pageNumber, rotation: page.correction }));

    // Nothing to turn: hand the file back so the report can say why.
    if (pageRotations.length === 0) {
      outputs.push(new File([file], file.name, { type: 'application/pdf' }));
      continue;
    }

    const applyForm = new FormData();
    applyForm.append('fileInput', file);
    applyForm.append('pageRotations', JSON.stringify(pageRotations));

    const { data: rotated } = await apiClient.post<Blob>(AUTO_ROTATE_ENDPOINT, applyForm, { responseType: 'blob' });
    outputs.push(new File([rotated], file.name, { type: 'application/pdf' }));
  }

  return { files: outputs, consumedAllInputs: true };
};

// Used by automations, which have nowhere to show the report.
export const autoRotateOperationConfig: CustomToolOperationConfig<AutoRotateParameters> = {
  toolType: ToolType.custom,
  operationType: 'autoRotate',
  endpoint: AUTO_ROTATE_ENDPOINT,
  customProcessor: (parameters, files) => autoRotateFiles(parameters, files),
  defaultParameters,
};

export interface AutoRotateOperationHook extends ToolOperationHook<AutoRotateParameters> {
  /** What was detected on each page in the last run, in file order. */
  reports: AutoRotateFileReport[];
}

export const useAutoRotateOperation = (): AutoRotateOperationHook => {
  const { t } = useTranslation();
  const [reports, setReports] = useState<AutoRotateFileReport[]>([]);

  const customProcessor = useCallback(async (parameters: AutoRotateParameters, files: File[]) => {
    setReports([]);
    return autoRotateFiles(parameters, files, (fileReport) => setReports((previous) => [...previous, fileReport]));
  }, []);

  const operation = useToolOperation<AutoRotateParameters>({
    ...autoRotateOperationConfig,
    customProcessor,
    getErrorMessage: createStandardErrorHandler(
      t('autoRotate.error.failed', 'An error occurred while auto-rotating the PDF.')
    ),
  });

  return { ...operation, reports };
};
