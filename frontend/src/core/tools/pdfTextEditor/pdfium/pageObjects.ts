import type { WrappedPdfiumModule } from "@embedpdf/pdfium";

/** The objects on a page, and where some of them stood, at one moment. */
export interface PageObjects {
  /** Every top-level object, bottom to top. */
  order: number[];
  /** Matrix of each object an edit may move. */
  matrices: Map<number, Float32Array>;
}

/** Entry points missing from the shim's types, or from older builds. */
interface PageObjectModule {
  FPDFPage_InsertObjectAtIndex?: (
    page: number,
    obj: number,
    index: number,
  ) => boolean;
  FPDFPageObj_SetMatrix?: (obj: number, matrix: number) => boolean;
}

const MATRIX_BYTES = 24;

function heap(m: WrappedPdfiumModule): Float32Array {
  const { memory } = m.pdfium.wasmExports as unknown as {
    memory: WebAssembly.Memory;
  };
  return new Float32Array(memory.buffer);
}

function objectsOn(m: WrappedPdfiumModule, pagePtr: number): number[] {
  const count = m.FPDFPage_CountObjects(pagePtr);
  return Array.from({ length: count }, (_, i) =>
    m.FPDFPage_GetObject(pagePtr, i),
  );
}

/** Returns null when the build has no way to put an object back. */
export function capturePageObjects(
  m: WrappedPdfiumModule,
  pagePtr: number,
  movable: readonly number[],
): PageObjects | null {
  const ext = m as unknown as PageObjectModule;
  if (!ext.FPDFPage_InsertObjectAtIndex || !ext.FPDFPageObj_SetMatrix) {
    return null;
  }
  const order = objectsOn(m, pagePtr);
  const present = new Set(order);
  const matrices = new Map<number, Float32Array>();
  const buf = m.pdfium.wasmExports.malloc(MATRIX_BYTES);
  try {
    for (const ptr of movable) {
      if (!present.has(ptr) || !m.FPDFPageObj_GetMatrix(ptr, buf)) continue;
      matrices.set(ptr, heap(m).slice(buf / 4, buf / 4 + 6));
    }
  } finally {
    m.pdfium.wasmExports.free(buf);
  }
  return { order, matrices };
}

/**
 * Puts the page's objects back as they were captured.
 *
 * PDFium leaves an object taken off a page alive, so the very same one can go
 * back in. Drawing a lookalike instead gives it a new pointer, and every
 * earlier step in the history still refers to the old one.
 */
export function restorePageObjects(
  m: WrappedPdfiumModule,
  pagePtr: number,
  { order, matrices }: PageObjects,
): void {
  const ext = m as unknown as PageObjectModule;
  const wanted = new Set(order);
  const kept = new Set<number>();
  for (const ptr of objectsOn(m, pagePtr)) {
    if (wanted.has(ptr)) kept.add(ptr);
    else m.FPDFPage_RemoveObject(pagePtr, ptr);
  }
  order.forEach((ptr, index) => {
    if (!kept.has(ptr)) ext.FPDFPage_InsertObjectAtIndex!(pagePtr, ptr, index);
  });

  const buf = m.pdfium.wasmExports.malloc(MATRIX_BYTES);
  try {
    for (const [ptr, matrix] of matrices) {
      heap(m).set(matrix, buf / 4);
      ext.FPDFPageObj_SetMatrix!(ptr, buf);
    }
  } finally {
    m.pdfium.wasmExports.free(buf);
  }
}
