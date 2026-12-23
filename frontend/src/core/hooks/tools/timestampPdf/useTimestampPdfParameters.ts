import { BaseParameters } from '@app/types/parameters';
import { useBaseParameters, BaseParametersHook } from '@app/hooks/tools/shared/useBaseParameters';

// Used only until the app config has loaded. The backend serves the real list
// (timestampTsaPresets) and refuses servers that are not on it.
export const FALLBACK_TSA_PRESETS: { label: string; url: string }[] = [
  { label: 'DigiCert', url: 'http://timestamp.digicert.com' },
  { label: 'Sectigo', url: 'http://timestamp.sectigo.com' },
  { label: 'SSL.com', url: 'http://ts.ssl.com' },
  { label: 'FreeTSA', url: 'https://freetsa.org/tsr' },
  { label: 'MeSign', url: 'http://tsa.mesign.com' },
];

export interface TimestampPdfParameters extends BaseParameters {
  /** Timestamp server; blank uses the administrator's default. */
  tsaUrl: string;
}

export const defaultParameters: TimestampPdfParameters = {
  tsaUrl: '',
};

export type TimestampPdfParametersHook = BaseParametersHook<TimestampPdfParameters>;

export const useTimestampPdfParameters = (): TimestampPdfParametersHook => {
  return useBaseParameters({
    defaultParameters,
    endpointName: 'timestamp-pdf',
  });
};
