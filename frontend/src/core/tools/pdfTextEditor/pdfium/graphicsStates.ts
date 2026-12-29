import type { WrappedPdfiumModule } from "@embedpdf/pdfium";
import type { Page } from "@app/tools/pdfTextEditor/model/Page";
import type { EditorDocument } from "@app/tools/pdfTextEditor/model/EditorDocument";
import { toLatin1 } from "@app/tools/pdfTextEditor/pdfdoc/bytes";
import { parseOps } from "@app/tools/pdfTextEditor/pdfdoc/contentOps";
import { RawPdf } from "@app/tools/pdfTextEditor/pdfdoc/raw";
import { serializeDocument } from "@app/tools/pdfTextEditor/pdfium/PdfiumSave";

/** Opacity of an object's fill and stroke, 0 to 255. */
interface Opacity {
  fill: number;
  stroke: number;
}

/** Off any page, so a probe never paints and is easy to find again. */
const PROBE_X = -31415;

/**
 * What the graphics state names PDFium gave this page stand for.
 *
 * PDFium writes an object's opacity as a named graphics state. When the last
 * object using one is deleted it drops the definition but still remembers the
 * name, and an object that needs the same opacity later is written with a name
 * nothing defines: retyped see-through text would be solid in the saved file.
 *
 * The API can't read those names, so each opacity on the page is written once
 * more on an invisible path, and the name is read back from what PDFium wrote.
 */
export async function readGraphicsStates(
  doc: EditorDocument,
  pageIndex: number,
): Promise<Map<string, string>> {
  const m = doc.module;
  const page = doc.page(pageIndex);
  const opacities = pageOpacities(m, page);
  const states = new Map<string, string>();
  if (opacities.length === 0) return states;

  const probes: number[] = [];
  let bytes: Uint8Array;
  try {
    opacities.forEach(({ fill, stroke }, i) => {
      const probe = m.FPDFPageObj_CreateNewPath(PROBE_X, i);
      if (!probe) return;
      m.FPDFPageObj_SetFillColor(probe, 0, 0, 0, fill);
      m.FPDFPageObj_SetStrokeColor(probe, 0, 0, 0, stroke);
      m.FPDFPage_InsertObject(page.pagePtr, probe);
      probes.push(probe);
    });
    m.FPDFPage_GenerateContent(page.pagePtr);
    bytes = serializePage(doc, pageIndex);
  } finally {
    for (const probe of probes) {
      if (m.FPDFPage_RemoveObject(page.pagePtr, probe)) {
        m.FPDFPageObj_Destroy(probe);
      }
    }
    m.FPDFPage_GenerateContent(page.pagePtr);
  }

  const pdf = await RawPdf.parse(bytes);
  const num = pdf?.pageNumberAt(0) ?? null;
  const content = pdf && num !== null ? await pdf.pageContent(num) : null;
  if (!content) return states;

  let name: string | undefined;
  for (const { op, operands } of parseOps(toLatin1(content))) {
    if (op === "q") name = undefined;
    if (op === "gs") name = operands[0]?.slice(1);
    if (op !== "m" || !name || Number(operands[0]) !== PROBE_X) continue;
    const opacity = opacities[Number(operands[1])];
    if (opacity) states.set(name, opacityDict(opacity));
  }
  return states;
}

function opacityDict({ fill, stroke }: Opacity): string {
  const part = (alpha: number) => Number((alpha / 255).toFixed(5));
  return `<< /ca ${part(fill)} /CA ${part(stroke)} >>`;
}

/** Every opacity on the page other than fully solid, once each. */
function pageOpacities(m: WrappedPdfiumModule, page: Page): Opacity[] {
  const found = new Map<string, Opacity>();
  const out = m.pdfium.wasmExports.malloc(16);
  type Reader = typeof m.FPDFPageObj_GetFillColor;
  const read = (reader: Reader, obj: number): number =>
    reader(obj, out, out + 4, out + 8, out + 12)
      ? m.pdfium.getValue(out + 12, "i32") & 0xff
      : 255;
  try {
    const count = m.FPDFPage_CountObjects(page.pagePtr);
    for (let i = 0; i < count; i += 1) {
      const obj = m.FPDFPage_GetObject(page.pagePtr, i);
      if (!obj) continue;
      const fill = read(m.FPDFPageObj_GetFillColor, obj);
      const stroke = read(m.FPDFPageObj_GetStrokeColor, obj);
      if (fill === 255 && stroke === 255) continue;
      found.set(`${fill}/${stroke}`, { fill, stroke });
    }
  } finally {
    m.pdfium.wasmExports.free(out);
  }
  return [...found.values()];
}

/** The page alone as a file, so a large document isn't written twice. */
function serializePage(doc: EditorDocument, pageIndex: number): Uint8Array {
  const m = doc.module;
  const single = m.FPDF_CreateNewDocument();
  try {
    if (!m.FPDF_ImportPages(single, doc.docPtr, `${pageIndex + 1}`, 0)) {
      throw new Error(`Could not copy page ${pageIndex + 1}`);
    }
    return serializeDocument(m, single);
  } finally {
    m.FPDF_CloseDocument(single);
  }
}
