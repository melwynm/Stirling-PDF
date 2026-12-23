import { describe, expect, test } from 'vitest';
import {
  defaultParameters,
  validateFixAccessibilityParameters,
} from '@app/hooks/tools/accessibility/useFixAccessibilityParameters';

describe('validateFixAccessibilityParameters', () => {
  test.each(['', '  ', 'en', 'en-GB', 'fr-FR', ' mfe '])('accepts "%s"', (language) => {
    expect(validateFixAccessibilityParameters({ ...defaultParameters, language })).toBe(true);
  });

  test.each(['English', 'en_GB', 'e', 'français de France'])('rejects "%s"', (language) => {
    expect(validateFixAccessibilityParameters({ ...defaultParameters, language })).toBe(false);
  });
});
