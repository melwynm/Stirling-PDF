import { beforeEach, describe, expect, test, vi } from 'vitest';
import apiClient from '@app/services/apiClient';
import { autoRotateFiles } from '@app/hooks/tools/autoRotate/useAutoRotateOperation';
import { defaultParameters } from '@app/hooks/tools/autoRotate/useAutoRotateParameters';

vi.mock('@app/services/apiClient', () => ({ default: { post: vi.fn() } }));

const post = vi.mocked(apiClient.post);
const scan = new File(['original'], 'scan.pdf', { type: 'application/pdf' });

const page = (pageNumber: number, correction: number, apply: boolean) => ({
  pageNumber,
  currentRotation: 0,
  correction,
  confidence: 99,
  method: 'text',
  apply,
});
const report = (pages: ReturnType<typeof page>[]) => ({
  pages,
  totalPages: pages.length,
  pagesToRotate: pages.filter((p) => p.apply).length,
  detectedByText: pages.length,
  detectedByOsd: 0,
  inferred: 0,
  undetected: 0,
});

beforeEach(() => {
  post.mockReset();
});

describe('autoRotateFiles', () => {
  test('applies exactly the rotations that were reported', async () => {
    const analysis = report([page(1, 90, true), page(2, 0, false), page(3, 180, false)]);
    post.mockResolvedValueOnce({ data: analysis }).mockResolvedValueOnce({ data: new Blob(['rotated']) });
    const onReport = vi.fn();

    const result = await autoRotateFiles(defaultParameters, [scan], onReport);

    const analysisForm = post.mock.calls[0][1] as FormData;
    expect(analysisForm.get('dryRun')).toBe('true');
    const applyForm = post.mock.calls[1][1] as FormData;
    expect(applyForm.get('dryRun')).toBeNull();
    expect(JSON.parse(applyForm.get('pageRotations') as string)).toEqual([{ pageNumber: 1, rotation: 90 }]);
    expect(onReport).toHaveBeenCalledWith({ fileName: 'scan.pdf', report: analysis });
    expect(result.files.map((file) => file.name)).toEqual(['scan.pdf']);
  });

  test('hands the file back when no page needs turning', async () => {
    post.mockResolvedValueOnce({ data: report([page(1, 0, false)]) });

    const result = await autoRotateFiles(defaultParameters, [scan]);

    expect(post).toHaveBeenCalledTimes(1);
    expect(result.files[0].size).toBe(scan.size);
  });
});
