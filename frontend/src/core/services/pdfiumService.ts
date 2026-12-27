/**
 * Direct access to the PDFium engine for tools that change page content. The
 * viewer runs its own copy in a worker; this one runs on the page and loads
 * the first time a tool asks for it.
 */
import type { PdfiumModule, WrappedPdfiumModule } from "@embedpdf/pdfium";
import i18n from "i18next";
import { BASE_PATH } from "@app/constants/app";

/** Heap views the engine has at run time but leaves out of its types. */
export interface ExtendedPdfiumRuntime {
  HEAPU8: Uint8Array;
  HEAPF32: Float32Array;
}

let modulePromise: Promise<WrappedPdfiumModule> | null = null;

async function initPdfiumModule(): Promise<WrappedPdfiumModule> {
  const [{ init }, response] = await Promise.all([
    import("@embedpdf/pdfium"),
    fetch(`${BASE_PATH}/pdfium/pdfium.wasm`),
  ]);
  if (!response.ok) {
    throw new Error(`The PDF engine could not be loaded (${response.status})`);
  }
  const overrides = { wasmBinary: await response.arrayBuffer() };
  const module = await init(overrides as Partial<PdfiumModule>);
  module.PDFiumExt_Init();
  return module;
}

export function getPdfiumModule(): Promise<WrappedPdfiumModule> {
  modulePromise ??= initPdfiumModule().catch((error: unknown) => {
    // Let the next call try again after a failed download.
    modulePromise = null;
    throw error;
  });
  return modulePromise;
}

/** Human-readable message for an FPDF_GetLastError() code. */
function pdfiumOpenErrorMessage(err: number): string {
  switch (err) {
    case 1:
      return i18n.t(
        "error.pdfOpen.unknown",
        "Could not open the PDF (unknown error).",
      );
    case 2:
      return i18n.t(
        "error.pdfOpen.invalid",
        "This file is not a valid PDF or is corrupted.",
      );
    case 3:
      return i18n.t(
        "error.pdfOpen.corrupted",
        "The PDF file is corrupted and could not be read.",
      );
    case 4:
      return i18n.t(
        "error.pdfOpen.passwordProtected",
        "This PDF is password-protected.",
      );
    case 5:
      return i18n.t(
        "error.pdfOpen.unsupportedSecurity",
        "This PDF uses an unsupported security scheme.",
      );
    case 6:
      return i18n.t(
        "error.pdfOpen.pageLoadFailed",
        "A page in this PDF could not be loaded.",
      );
    default:
      return i18n.t(
        "error.pdfOpen.code",
        "Could not open the PDF (error {{code}}).",
        { code: err },
      );
  }
}

/** FPDF_GetLastError() code for a missing/incorrect document password. */
export const FPDF_ERR_PASSWORD = 4;

// Open failure carrying the raw FPDF_GetLastError() code so callers can tell a
// password prompt (code 4) apart from a corrupt file.
export class PdfiumOpenError extends Error {
  readonly code: number;
  constructor(code: number) {
    super(pdfiumOpenErrorMessage(code));
    this.name = "PdfiumOpenError";
    this.code = code;
  }
}

// PDFium reads from the buffer for as long as the document is open.
const documentBuffers = new Map<number, number>();

/** Open a PDF. The caller closes it with {@link closeDocAndFreeBuffer}. */
export async function openRawDocument(
  data: ArrayBuffer | Uint8Array,
  password?: string,
): Promise<number> {
  const m = await getPdfiumModule();
  const bytes = data instanceof Uint8Array ? data : new Uint8Array(data);
  const buffer = m.pdfium.wasmExports.malloc(bytes.length);
  (m.pdfium as typeof m.pdfium & ExtendedPdfiumRuntime).HEAPU8.set(
    bytes,
    buffer,
  );
  const docPtr = m.FPDF_LoadMemDocument(buffer, bytes.length, password ?? "");
  if (!docPtr) {
    m.pdfium.wasmExports.free(buffer);
    throw new PdfiumOpenError(m.FPDF_GetLastError());
  }
  documentBuffers.set(docPtr, buffer);
  return docPtr;
}

export function closeDocAndFreeBuffer(
  m: WrappedPdfiumModule,
  docPtr: number,
): void {
  m.FPDF_CloseDocument(docPtr);
  const buffer = documentBuffers.get(docPtr);
  if (buffer !== undefined) {
    documentBuffers.delete(docPtr);
    m.pdfium.wasmExports.free(buffer);
  }
}

/** Read a NUL-terminated UTF-16LE string from the engine's memory. */
export function readUtf16(
  m: WrappedPdfiumModule,
  ptr: number,
  byteLen: number,
): string {
  if (byteLen <= 2 || !ptr) return "";
  return m.pdfium.UTF16ToString(ptr);
}

/**
 * Allocate a UTF-16LE buffer in WASM memory, write the string, and return the
 * pointer.  Caller must free with `m.pdfium.wasmExports.free(ptr)`.
 */
export function writeUtf16(m: WrappedPdfiumModule, str: string): number {
  // UTF-16 encodes each char as 2 bytes + 2-byte NUL terminator
  const byteLen = (str.length + 1) * 2;
  const ptr = m.pdfium.wasmExports.malloc(byteLen);
  m.pdfium.stringToUTF16(str, ptr, byteLen);
  return ptr;
}
