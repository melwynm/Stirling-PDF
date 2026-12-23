import { useCallback, useEffect, useRef, useState } from 'react';
import apiClient from '@app/services/apiClient';
import { extractProblemDetail } from '@app/services/errorUtils';
import { extractErrorMessage } from '@app/utils/toolErrorHandler';
import type { StirlingFile } from '@app/types/fileContext';
import type { AccessibilityFileReport, AccessibilityReport } from '@app/types/accessibility';

export interface AccessibilityCheckHook {
  reports: AccessibilityFileReport[];
  isChecking: boolean;
  check: () => Promise<void>;
}

/** Checks the selected files. Reports are dropped as soon as the selection changes. */
export const useAccessibilityCheck = (selectedFiles: StirlingFile[]): AccessibilityCheckHook => {
  const [reports, setReports] = useState<AccessibilityFileReport[]>([]);
  const [isChecking, setIsChecking] = useState(false);
  const activeRun = useRef<AbortController | null>(null);

  const selectionKey = selectedFiles.map((file) => file.fileId).join(',');

  useEffect(() => {
    setReports([]);
    setIsChecking(false);
    return () => activeRun.current?.abort();
  }, [selectionKey]);

  const check = useCallback(async () => {
    activeRun.current?.abort();
    const run = new AbortController();
    activeRun.current = run;
    setReports([]);
    setIsChecking(true);

    for (const file of selectedFiles) {
      let result: AccessibilityFileReport;
      try {
        const formData = new FormData();
        formData.append('fileInput', file);
        const { data } = await apiClient.post<AccessibilityReport>('/api/v1/misc/check-accessibility', formData, {
          signal: run.signal,
          suppressErrorToast: true, // Shown in the report instead
        });
        result = { fileId: file.fileId, fileName: file.name, report: data, error: null };
      } catch (error: any) {
        const message = extractProblemDetail(error?.response?.data) ?? extractErrorMessage(error);
        result = { fileId: file.fileId, fileName: file.name, report: null, error: message };
      }
      if (run.signal.aborted) return;
      setReports((previous) => [...previous, result]);
    }
    setIsChecking(false);
  }, [selectedFiles]);

  return { reports, isChecking, check };
};
