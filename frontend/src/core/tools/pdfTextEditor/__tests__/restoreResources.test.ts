// @vitest-environment node
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import path from "node:path";
import { afterAll, beforeAll, describe, expect, test, vi } from "vitest";
import { EditorDocument } from "@app/tools/pdfTextEditor/model/EditorDocument";
import { restoreResources } from "@app/tools/pdfTextEditor/pdfdoc/passes/restoreResources";
import { RawPdf } from "@app/tools/pdfTextEditor/pdfdoc/raw";
import { exportToBlob } from "@app/tools/pdfTextEditor/util/exportPdf";
import {
  buildClassicPdf,
  streamBody,
} from "@app/tools/pdfTextEditor/__tests__/pdfFixtures";

const FIXTURES = path.join(
  import.meta.dirname,
  "../../../tests/test-fixtures",
);

function pageUsing(content: string, resources: string): Uint8Array {
  return buildClassicPdf(
    [
      { num: 1, body: "<< /Type /Catalog /Pages 2 0 R >>" },
      { num: 2, body: "<< /Type /Pages /Kids [3 0 R] /Count 1 >>" },
      {
        num: 3,
        body: `<< /Type /Page /Parent 2 0 R /MediaBox [0 0 9 9] /Resources ${resources} /Contents 4 0 R >>`,
      },
      { num: 4, body: streamBody("", content) },
      { num: 5, body: "<< /PatternType 2 /Shading 6 0 R >>" },
      { num: 6, body: "<< /ShadingType 2 /Function 7 0 R /Back (1 0 R) >>" },
      { num: 7, body: streamBody("/FunctionType 4", "{ 1 0 R }") },
    ],
    1,
  );
}

const PATTERN_FILL = "/Pattern cs /P0 scn 0 0 5 5 re f";

describe("restoreResources", () => {
  test("copies a dropped resource and everything it refers to", async () => {
    const original = pageUsing(PATTERN_FILL, "<< /Pattern << /P0 5 0 R >> >>");
    const saved = pageUsing(PATTERN_FILL, "<< /Font << >> >>");
    const out = await restoreResources(saved, original, { pages: [0] });
    const pdf = (await RawPdf.parse(out!))!;

    const resources = pdf.pageInherited(3, "Resources")!;
    const pattern = pdf.objectBody(
      pdf.dictRef(pdf.resolve(resources, "Pattern")!, "P0")!,
    )!;
    const shading = pdf.resolve(pattern, "Shading")!;
    expect(shading).toContain("/ShadingType 2");
    // Text that looks like a reference is not one.
    expect(shading).toContain("(1 0 R)");
    const fn = pdf.dictRef(shading, "Function")!;
    expect(fn).toBeGreaterThan(7);
    expect(new TextDecoder().decode((await pdf.streamData(fn))!)).toBe(
      "{ 1 0 R }",
    );
  });

  test("changes nothing when every name is still there", async () => {
    const bytes = pageUsing(PATTERN_FILL, "<< /Pattern << /P0 5 0 R >> >>");
    expect(await restoreResources(bytes, bytes, { pages: [0] })).toBeNull();
  });

  test("changes nothing when the opened file lacks the name too", async () => {
    const bytes = pageUsing(PATTERN_FILL, "<< >>");
    expect(await restoreResources(bytes, bytes, { pages: [0] })).toBeNull();
  });
});

describe("artwork in a content stream the edit did not touch", () => {
  beforeAll(async () => {
    const wasm = await readFile(
      createRequire(import.meta.url).resolve("@embedpdf/pdfium/pdfium.wasm"),
    );
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => new Response(wasm)),
    );
  });
  afterAll(() => {
    vi.unstubAllGlobals();
  });

  const SIZE = 200;

  /** Pixels with a visible hue on the first page. */
  function colouredPixels(doc: EditorDocument): number {
    const m = doc.module;
    const bitmap = m.FPDFBitmap_Create(SIZE, SIZE, 0);
    m.FPDFBitmap_FillRect(bitmap, 0, 0, SIZE, SIZE, 0xffffffff);
    m.FPDF_RenderPageBitmap(
      bitmap,
      doc.page(0).pagePtr,
      0,
      0,
      SIZE,
      SIZE,
      0,
      0,
    );
    const heap = (m.pdfium as unknown as { HEAPU8: Uint8Array }).HEAPU8;
    const at = m.FPDFBitmap_GetBuffer(bitmap);
    let count = 0;
    for (let i = at; i < at + SIZE * SIZE * 4; i += 4) {
      const [b, g, r] = heap.subarray(i, i + 3);
      if (Math.max(b, g, r) - Math.min(b, g, r) > 18) count += 1;
    }
    m.FPDFBitmap_Destroy(bitmap);
    return count;
  }

  /** Adds a word and saves, the way an edit elsewhere on the page would. */
  async function editAndSave(bytes: Uint8Array): Promise<Uint8Array> {
    const doc = await EditorDocument.open(bytes);
    const m = doc.module;
    const page = doc.page(0);
    const text = m.FPDFPageObj_NewTextObj(doc.docPtr, "Helvetica", 4);
    const wide = m.pdfium.wasmExports.malloc(8);
    m.pdfium.stringToUTF16("new", wide, 8);
    m.FPDFText_SetText(text, wide);
    m.pdfium.wasmExports.free(wide);
    m.FPDFPageObj_Transform(text, 1, 0, 0, 1, 2, 2);
    m.FPDFPage_InsertObject(page.pagePtr, text);
    page.markDirty();
    page.markNeedsGenerate();
    const { blob } = await exportToBlob(doc, "a.pdf");
    doc.dispose();
    return new Uint8Array(await blob.arrayBuffer());
  }

  async function colourOf(bytes: Uint8Array): Promise<number> {
    const doc = await EditorDocument.open(bytes);
    const count = colouredPixels(doc);
    doc.dispose();
    return count;
  }

  test.each(["shading-sample.pdf", "pattern-fill-sample.pdf"])(
    "%s keeps its colours through two edits",
    async (name) => {
      const opened = new Uint8Array(await readFile(path.join(FIXTURES, name)));
      const before = await colourOf(opened);
      expect(before).toBeGreaterThan(1000);

      const once = await editAndSave(opened);
      const twice = await editAndSave(once);
      for (const saved of [once, twice]) {
        expect((await colourOf(saved)) / before).toBeCloseTo(1, 1);
      }
    },
  );

  /** Adds see-through text at a point, as retyping such text does. */
  function addText(doc: EditorDocument, alpha: number, y: number): number {
    const m = doc.module;
    const page = doc.page(0);
    const text = m.FPDFPageObj_NewTextObj(doc.docPtr, "Helvetica", 40);
    const wide = m.pdfium.wasmExports.malloc(8);
    m.pdfium.stringToUTF16("III", wide, 8);
    m.FPDFText_SetText(text, wide);
    m.pdfium.wasmExports.free(wide);
    m.FPDFPageObj_SetFillColor(text, 255, 0, 0, alpha);
    m.FPDFPageObj_Transform(text, 1, 0, 0, 1, 10, y);
    m.FPDFPage_InsertObject(page.pagePtr, text);
    page.markDirty();
    page.markNeedsGenerate();
    page.flushGenerate(m);
    return text;
  }

  test("retyped see-through text stays see-through in the saved file", async () => {
    const opened = new Uint8Array(
      await readFile(path.join(FIXTURES, "paragraph-sample.pdf")),
    );
    const doc = await EditorDocument.open(opened);
    const m = doc.module;
    const page = doc.page(0);
    for (const [alpha, y] of [
      [128, 20],
      [60, 80],
    ]) {
      const first = addText(doc, alpha, y);
      m.FPDFPage_RemoveObject(page.pagePtr, first);
      m.FPDFPageObj_Destroy(first);
      page.markNeedsGenerate();
      page.flushGenerate(m);
      addText(doc, alpha, y);
    }
    const objects = m.FPDFPage_CountObjects(page.pagePtr);

    // Twice: reading the names back must leave the open page as it was.
    for (let save = 0; save < 2; save += 1) {
      const { blob } = await exportToBlob(doc, "a.pdf");
      const bytes = new Uint8Array(await blob.arrayBuffer());
      const pdf = (await RawPdf.parse(bytes))!;
      const num = pdf.pageNumberAt(0)!;
      const content = new TextDecoder("latin1").decode(
        (await pdf.pageContent(num))!,
      );
      const states = pdf.resolve(
        pdf.pageInherited(num, "Resources")!,
        "ExtGState",
      )!;
      const used = [...content.matchAll(/\/(\w+) gs/g)].map((hit) => hit[1]);
      const fills = [...new Set(used)].map((name) =>
        Number(pdf.resolve(states, name)?.match(/\/ca ([\d.]+)/)?.[1]).toFixed(2),
      );
      expect(fills.sort()).toEqual(["0.24", "0.50", "1.00"]);
      expect(content).not.toContain("-31415");
      expect(m.FPDFPage_CountObjects(page.pagePtr)).toBe(objects);
    }
    doc.dispose();
  });
});
