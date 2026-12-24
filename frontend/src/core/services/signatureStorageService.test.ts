import { beforeEach, describe, expect, test, vi } from 'vitest';
import apiClient from '@app/services/apiClient';
import { signatureStorageService } from '@app/services/signatureStorageService';

vi.mock('@app/services/apiClient', () => ({ default: { get: vi.fn() } }));

describe('signatureStorageService', () => {
  beforeEach(() => {
    vi.mocked(apiClient.get).mockReset();
  });

  test('uses browser storage without an error message when the server has no signature API', async () => {
    vi.mocked(apiClient.get).mockRejectedValue({ response: { status: 404 } });

    await expect(signatureStorageService.getStorageType()).resolves.toBe('localStorage');
    expect(apiClient.get).toHaveBeenCalledWith(
      '/api/v1/proprietary/signatures',
      expect.objectContaining({ suppressErrorToast: true })
    );
  });
});
