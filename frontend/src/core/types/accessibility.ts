/** Mirrors the backend's AccessibilityReport. */
export type AccessibilityCheckStatus = 'PASS' | 'WARNING' | 'FAIL' | 'NOT_APPLICABLE';

export interface AccessibilityCheck {
  /** Stable identifier, e.g. "documentLanguage" */
  id: string;
  status: AccessibilityCheckStatus;
  /** What was found, in English */
  message: string;
  /** Number of items affected, 0 when not counted */
  count: number;
  /** 1-based page numbers, first 100 only */
  pages: number[];
  fixable: boolean;
}

export interface PdfUaFailedRule {
  clause: string;
  testNumber: number;
  description: string;
  occurrences: number;
}

export interface AccessibilityReport {
  totalPages: number;
  failed: number;
  warnings: number;
  passed: number;
  checks: AccessibilityCheck[];
  pdfUa: {
    status: 'COMPLIANT' | 'NOT_COMPLIANT' | 'UNAVAILABLE';
    failedRules: PdfUaFailedRule[];
  };
}

export interface AccessibilityFileReport {
  fileId: string;
  fileName: string;
  /** Null when the file could not be checked; error says why. */
  report: AccessibilityReport | null;
  error: string | null;
}
