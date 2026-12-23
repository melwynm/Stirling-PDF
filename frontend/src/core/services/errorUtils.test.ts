import { describe, expect, test } from 'vitest';
import { extractProblemDetail, normalizeAxiosErrorData } from '@app/services/errorUtils';

describe('extractProblemDetail', () => {
  test('reads the explanation from an error that arrived as a blob', async () => {
    const blob = { text: async () => JSON.stringify({ status: 500, detail: 'No timestamp was received' }) };
    expect(extractProblemDetail(await normalizeAxiosErrorData(blob))).toBe('No timestamp was received');
  });

  test.each([undefined, 'plain text', {}, { detail: ' ' }, { detail: 42 }])('ignores %j', (payload) => {
    expect(extractProblemDetail(payload)).toBeUndefined();
  });
});
