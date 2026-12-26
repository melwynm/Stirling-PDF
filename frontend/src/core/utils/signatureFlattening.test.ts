import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import { PDFDocument, PDFRawStream, decodePDFRawStream, degrees } from '@cantoo/pdf-lib';
import { flattenSignatures } from '@app/utils/signatureFlattening';
import { createNewStirlingFileStub, createStirlingFile, FileId } from '@app/types/fileContext';
import type { SignatureAPI } from '@app/components/viewer/viewerTypes';

vi.mock('@app/utils/thumbnailUtils', () => ({
  generateThumbnailWithMetadata: vi.fn().mockResolvedValue({ pageCount: 1, thumbnail: '' }),
}));
vi.mock('@app/contexts/file/fileActions', () => ({
  createProcessedFile: vi.fn(),
  createChildStub: vi.fn((_parent, _operation, file: File) =>
    createNewStirlingFileStub(file, 'signed-id' as FileId)
  ),
}));

type Matrix = [number, number, number, number, number, number];

const PNG =
  'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==';
const SVG = `data:image/svg+xml;base64,${btoa(
  '<svg xmlns="http://www.w3.org/2000/svg" width="80" height="40"><rect width="80" height="40" fill="#000000"/></svg>'
)}`;

const multiply = (m: Matrix, n: Matrix): Matrix => [
  m[0] * n[0] + m[1] * n[2],
  m[0] * n[1] + m[1] * n[3],
  m[2] * n[0] + m[3] * n[2],
  m[2] * n[1] + m[3] * n[3],
  m[4] * n[0] + m[5] * n[2] + n[4],
  m[4] * n[1] + m[5] * n[3] + n[5],
];

/** jsdom's Blob and File turn a PDF's ArrayBuffer into text, so keep the bytes here. */
class BytesFile {
  readonly size: number;
  readonly type = 'application/pdf';
  readonly lastModified = 0;
  private readonly bytes: Uint8Array;

  constructor([part]: Array<ArrayBuffer | BytesFile>, readonly name = '') {
    this.bytes = part instanceof BytesFile ? part.bytes : new Uint8Array(part);
    this.size = this.bytes.length;
  }

  async arrayBuffer(): Promise<ArrayBuffer> {
    return new Uint8Array(this.bytes).buffer;
  }
}

const createPdf = async (rotation = 0, withCropBox = false) => {
  const doc = await PDFDocument.create();
  const page = doc.addPage([600, 800]);
  if (withCropBox) page.setCropBox(60, 100, 480, 640);
  page.setRotation(degrees(rotation));
  return doc.save();
};

/** Flattens one signature and returns the text of everything drawn on the page. */
const flatten = async (pdf: Uint8Array, annotation: object, image = PNG): Promise<string> => {
  const file = new File([new Uint8Array(pdf).buffer], 'contract.pdf', { type: 'application/pdf' });
  const fileId = 'contract-id' as FileId;
  const stub = createNewStirlingFileStub(file, fileId);
  const signatureApi = {
    getPageAnnotations: vi.fn().mockResolvedValue([{ id: 'signature', ...annotation }]),
    deleteAnnotation: vi.fn(),
  } as unknown as SignatureAPI;

  const result = await flattenSignatures({
    signatureApiRef: { current: signatureApi },
    getImageData: () => image,
    exportActions: { saveAsCopy: async () => new Uint8Array(pdf).buffer },
    selectors: {
      getAllFileIds: () => [fileId],
      getStirlingFileStub: () => stub,
      getFile: () => undefined,
    },
    originalFile: createStirlingFile(file, fileId),
    getScrollState: () => ({ currentPage: 1, totalPages: 1 }),
  });

  const signed = await PDFDocument.load(await result!.outputStirlingFile.arrayBuffer());
  return signed.context
    .enumerateIndirectObjects()
    .flatMap(([, object]) =>
      object instanceof PDFRawStream && !object.dict.toString().includes('/Subtype')
        ? [new TextDecoder('latin1').decode(decodePDFRawStream(object).decode())]
        : []
    )
    .join('\n');
};

/** Page positions of the picture's bottom-left, bottom-right and top-left corners. */
const imageCorners = (content: string) => {
  let current: Matrix = [1, 0, 0, 1, 0, 0];
  const saved: Matrix[] = [];
  for (const line of content.split('\n')) {
    const parts = line.trim().split(/\s+/);
    const operator = parts.at(-1);
    if (operator === 'q') saved.push(current);
    if (operator === 'Q') current = saved.pop()!;
    if (operator === 'cm') current = multiply(parts.slice(0, 6).map(Number) as Matrix, current);
    if (operator === 'Do') {
      const [a, b, c, d, e, f] = current;
      return [[e, f], [e + a, f + b], [e + c, f + d]].map(point => point.map(Math.round));
    }
  }
  throw new Error('No picture drawn');
};

describe('flattenSignatures', () => {
  beforeEach(() => {
    vi.stubGlobal('Blob', BytesFile);
    vi.stubGlobal('File', BytesFile);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  test('keeps an upright signature where it was placed', async () => {
    const rect = { origin: { x: 100, y: 200 }, size: { width: 80, height: 40 } };

    expect(imageCorners(await flatten(await createPdf(), { rect }))).toEqual([
      [100, 560],
      [180, 560],
      [100, 600],
    ]);
  });

  test('measures from the visible corner of a cropped page', async () => {
    const rect = { origin: { x: 100, y: 200 }, size: { width: 80, height: 40 } };

    expect(imageCorners(await flatten(await createPdf(0, true), { rect }))).toEqual([
      [160, 500],
      [240, 500],
      [160, 540],
    ]);
  });

  test.each([
    { pageRotation: 90, rotation: 270, corners: [[160, 540], [160, 620], [120, 540]] },
    { pageRotation: 180, rotation: 180, corners: [[180, 600], [100, 600], [180, 560]] },
    { pageRotation: 270, rotation: 90, corners: [[120, 620], [120, 540], [160, 620]] },
  ])('turns the signature to read upright on a $pageRotation degree page', async ({ pageRotation, rotation, corners }) => {
    // What the viewer reports: rect is the area around the turned signature
    const unrotatedRect = { origin: { x: 100, y: 200 }, size: { width: 80, height: 40 } };
    const rect = pageRotation === 180
      ? unrotatedRect
      : { origin: { x: 120, y: 180 }, size: { width: 40, height: 80 } };

    expect(
      imageCorners(await flatten(await createPdf(pageRotation), { rect, unrotatedRect, rotation }))
    ).toEqual(corners);
  });

  test('draws an SVG signature inside its box, not below it', async () => {
    const rect = { origin: { x: 100, y: 200 }, size: { width: 80, height: 40 } };

    const content = await flatten(await createPdf(), { rect }, SVG);

    expect(content).toMatch(/1 0 0 1 100 600 cm/);
  });
});
