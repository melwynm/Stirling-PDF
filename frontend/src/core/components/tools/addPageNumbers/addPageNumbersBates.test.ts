import { beforeEach, describe, expect, test, vi } from 'vitest';
import { pdfWorkerManager } from '@app/services/pdfWorkerManager';
import {
  addPageNumbersParamsPerFile,
  buildAddPageNumbersFormData,
} from '@app/components/tools/addPageNumbers/useAddPageNumbersOperation';
import {
  AddPageNumbersParameters,
  BACKEND_INT_MAX,
  MAX_ZERO_PAD,
  defaultParameters,
  validateAddPageNumbersParameters,
} from '@app/components/tools/addPageNumbers/useAddPageNumbersParameters';

vi.mock('@app/services/pdfWorkerManager', () => ({
  pdfWorkerManager: { createDocument: vi.fn(), destroyDocument: vi.fn() },
}));

const createDocument = vi.mocked(pdfWorkerManager.createDocument);

const bates: AddPageNumbersParameters = {
  ...defaultParameters,
  numberingStyle: 'bates',
  batesPrefix: 'ABC',
  batesSuffix: '-X',
  batesDigits: 6,
  zeroPad: 2,
  startingNumber: 120,
  customText: 'Page {n}',
  pagesToNumber: '2-3',
};
const pageNumbers: AddPageNumbersParameters = { ...bates, numberingStyle: 'pageNumbers' };

const pdf = (name: string) => {
  const file = new File(['x'], name, { type: 'application/pdf' });
  file.arrayBuffer = async () => new ArrayBuffer(1);
  return file;
};

const withPageCounts = (...counts: number[]) => {
  for (const numPages of counts) {
    createDocument.mockResolvedValueOnce({ numPages } as Awaited<ReturnType<typeof pdfWorkerManager.createDocument>>);
  }
};

beforeEach(() => {
  createDocument.mockReset();
});

describe('request', () => {
  test('Bates sends prefix, number and suffix, padded, on every page', () => {
    const formData = buildAddPageNumbersFormData(bates, pdf('a.pdf'));
    expect(formData.get('customText')).toBe('ABC{n}-X');
    expect(formData.get('zeroPad')).toBe('6');
    expect(formData.get('startingNumber')).toBe('120');
    expect(formData.get('pagesToNumber')).toBe('');
  });

  test('page numbers are sent as typed', () => {
    const formData = buildAddPageNumbersFormData(pageNumbers, pdf('a.pdf'));
    expect(formData.get('customText')).toBe('Page {n}');
    expect(formData.get('zeroPad')).toBe('2');
    expect(formData.get('pagesToNumber')).toBe('2-3');
  });
});

describe('validation', () => {
  test.each([
    [bates, true],
    [{ ...bates, batesDigits: 0 }, false],
    [{ ...bates, batesDigits: 16 }, false],
    [{ ...bates, batesDigits: 6.5 }, false],
    [{ ...bates, startingNumber: 1.5 }, false],
    [{ ...bates, startingNumber: BACKEND_INT_MAX + 1 }, false],
    [{ ...pageNumbers, zeroPad: 0 }, true],
    [{ ...pageNumbers, zeroPad: -1 }, false],
    [{ ...pageNumbers, zeroPad: MAX_ZERO_PAD + 1 }, false],
  ])('case %#', (params, valid) => {
    expect(validateAddPageNumbersParameters(params)).toBe(valid);
  });
});

describe('numbering across files', () => {
  test('each file starts one past the last page of the file before it', async () => {
    withPageCounts(3, 5, 2);
    const perFile = await addPageNumbersParamsPerFile(bates, [pdf('a.pdf'), pdf('b.pdf'), pdf('c.pdf')]);
    expect(perFile.map((params) => params.startingNumber)).toEqual([120, 123, 128]);
  });

  test('page numbers restart in every file', async () => {
    const perFile = await addPageNumbersParamsPerFile(pageNumbers, [pdf('a.pdf'), pdf('b.pdf')]);
    expect(perFile).toEqual([pageNumbers, pageNumbers]);
    expect(createDocument).not.toHaveBeenCalled();
  });

  test('stops before numbers overflow', async () => {
    withPageCounts(3);
    await expect(
      addPageNumbersParamsPerFile({ ...bates, startingNumber: BACKEND_INT_MAX - 1 }, [pdf('a.pdf')])
    ).rejects.toThrow();
    withPageCounts(3);
    await expect(
      addPageNumbersParamsPerFile({ ...bates, startingNumber: BACKEND_INT_MAX - 2 }, [pdf('a.pdf')])
    ).resolves.toHaveLength(1);
  });

  test('stops when a file cannot be read', async () => {
    createDocument.mockRejectedValueOnce(new Error('damaged'));
    await expect(addPageNumbersParamsPerFile(bates, [pdf('a.pdf'), pdf('b.pdf')])).rejects.toThrow();
  });
});
