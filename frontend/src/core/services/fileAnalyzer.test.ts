import { beforeEach, describe, expect, test, vi } from 'vitest';
import { FileAnalyzer } from '@app/services/fileAnalyzer';
import { pdfWorkerManager } from '@app/services/pdfWorkerManager';

vi.mock('@app/services/pdfWorkerManager', () => ({
  pdfWorkerManager: { createDocument: vi.fn(), destroyDocument: vi.fn() },
}));

const createDocument = vi.mocked(pdfWorkerManager.createDocument);

function pdfFile(trailer: string): File {
  const text = `%PDF-1.7\n${trailer}\n%%EOF`;
  const bytes = new TextEncoder().encode(text);
  // jsdom's Blob has no arrayBuffer()
  const withBuffer = (data: Uint8Array) => ({
    size: data.length,
    arrayBuffer: async () => data.slice().buffer,
    slice: (start: number) => withBuffer(data.slice(start)),
  });
  return withBuffer(bytes) as unknown as File;
}

describe('FileAnalyzer.isPDFUserPasswordProtected', () => {
  beforeEach(() => vi.clearAllMocks());

  test('does not parse a file without an /Encrypt entry', async () => {
    expect(await FileAnalyzer.isPDFUserPasswordProtected(pdfFile('trailer << /Root 1 0 R >>'))).toBe(false);
    expect(createDocument).not.toHaveBeenCalled();
  });

  test('reports a file that pdf.js cannot open without a password', async () => {
    createDocument.mockRejectedValue(new Error('No password given'));
    expect(await FileAnalyzer.isPDFUserPasswordProtected(pdfFile('trailer << /Encrypt 5 0 R >>'))).toBe(true);
  });

  test('does not report a file with only an owner password', async () => {
    createDocument.mockResolvedValue({ numPages: 1 } as never);
    expect(await FileAnalyzer.isPDFUserPasswordProtected(pdfFile('trailer << /Encrypt 5 0 R >>'))).toBe(false);
  });
});
