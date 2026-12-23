import { BaseParameters } from '@app/types/parameters';
import { useBaseParameters, type BaseParametersHook } from '@app/hooks/tools/shared/useBaseParameters';

/**
 * Bates numbering sends the same request with a fixed text (prefix + number + suffix),
 * numbers every page, and carries the number on across the selected files.
 */
export type PageNumberingStyle = 'pageNumbers' | 'bates';

/** The backend reads these as Java ints. */
export const BACKEND_INT_MAX = 2_147_483_647;
export const BATES_MAX_DIGITS = 15;
export const MAX_ZERO_PAD = 32;

export interface AddPageNumbersParameters extends BaseParameters {
  numberingStyle: PageNumberingStyle;
  batesPrefix: string;
  batesSuffix: string;
  /** Kept apart from zeroPad so switching back leaves page numbers unpadded. */
  batesDigits: number;
  customMargin: 'small' | 'medium' | 'large' | 'x-large';
  position: 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9;
  fontSize: number;
  fontType: 'Times' | 'Helvetica' | 'Courier';
  startingNumber: number;
  pagesToNumber: string;
  customText: string;
  // Number of digits to zero-pad page numbers to. 0 = no padding.
  zeroPad: number;
}

export const defaultParameters: AddPageNumbersParameters = {
  numberingStyle: 'pageNumbers',
  batesPrefix: '',
  batesSuffix: '',
  batesDigits: 6,
  customMargin: 'medium',
  position: 8, // Default to bottom center like the original HTML
  fontSize: 12,
  fontType: 'Times',
  startingNumber: 1,
  pagesToNumber: '',
  customText: '',
  zeroPad: 0,
};

const isWholeNumber = (value: number, min: number, max: number): boolean =>
  Number.isInteger(value) && value >= min && value <= max;

export const validateAddPageNumbersParameters = (params: AddPageNumbersParameters): boolean =>
  params.fontSize > 0 &&
  isWholeNumber(params.startingNumber, 1, BACKEND_INT_MAX) &&
  (params.numberingStyle === 'bates'
    ? isWholeNumber(params.batesDigits, 1, BATES_MAX_DIGITS)
    : isWholeNumber(params.zeroPad, 0, MAX_ZERO_PAD));

export type AddPageNumbersParametersHook = BaseParametersHook<AddPageNumbersParameters>;

export const useAddPageNumbersParameters = (): AddPageNumbersParametersHook => {
  return useBaseParameters<AddPageNumbersParameters>({
    defaultParameters,
    endpointName: 'add-page-numbers',
    validateFn: validateAddPageNumbersParameters,
  });
};