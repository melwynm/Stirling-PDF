import { BaseParameters } from '@app/types/parameters';
import { useBaseParameters, BaseParametersHook } from '@app/hooks/tools/shared/useBaseParameters';

export interface FixAccessibilityParameters extends BaseParameters {
  /** Blank keeps the document's current title. */
  title: string;
  /** BCP 47 tag such as en-GB. Blank keeps the document's current language. */
  language: string;
}

export const defaultParameters: FixAccessibilityParameters = {
  title: '',
  language: '',
};

export type FixAccessibilityParametersHook = BaseParametersHook<FixAccessibilityParameters>;

/** Longer codes are well formed but reserved, so "English" is a mistake for "en". */
export const isLanguageTag = (language: string): boolean => {
  try {
    return Intl.getCanonicalLocales(language.trim())[0].split('-')[0].length <= 3;
  } catch {
    return false;
  }
};

export const validateFixAccessibilityParameters = (params: FixAccessibilityParameters): boolean =>
  params.language.trim() === '' || isLanguageTag(params.language);

export const useFixAccessibilityParameters = (): FixAccessibilityParametersHook => {
  return useBaseParameters({
    defaultParameters,
    endpointName: 'fix-accessibility',
    validateFn: validateFixAccessibilityParameters,
  });
};
