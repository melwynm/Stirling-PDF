// @vitest-environment node
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import path from "node:path";
import { afterAll, beforeAll, describe, expect, test, vi } from "vitest";
import { EditTextCommand } from "@app/tools/pdfTextEditor/commands/EditTextCommand";
import { EditorDocument } from "@app/tools/pdfTextEditor/model/EditorDocument";
import type { TextRun } from "@app/tools/pdfTextEditor/model/TextRun";
import { PdfiumTextReader } from "@app/tools/pdfTextEditor/pdfium/PdfiumTextReader";
import { HistoryStack } from "@app/tools/pdfTextEditor/store/HistoryStack";

const FIXTURES = path.join(import.meta.dirname, "../../../tests/test-fixtures");

/** Edits that between them take every route a text edit has. */
const EDITS: ((text: string) => string)[] = [
  (text) => `${text} more`,
  (text) => `${text}\nnew line`,
  (text) => text.slice(0, -3) + text.slice(-2),
  (text) => `${text.slice(0, -2)}X${text.slice(-2)}`,
  (text) => text.replace(/\n[^\n]*$/, ""),
  (text) => text.slice(4),
  () => "Replaced",
  (text) => `${text} again`,
  () => "",
  () => "Two\nlines",
];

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

/** Every object on the page with the place it stands, bottom to top. */
function objectsOnPage(doc: EditorDocument): string[] {
  const m = doc.module;
  const page = doc.page(0).pagePtr;
  const buf = m.pdfium.wasmExports.malloc(24);
  const count = m.FPDFPage_CountObjects(page);
  const objects = Array.from({ length: count }, (_, i) => {
    const obj = m.FPDFPage_GetObject(page, i);
    m.FPDFPageObj_GetMatrix(obj, buf);
    const matrix = [0, 4, 8, 12, 16, 20].map((at) =>
      m.pdfium.getValue(buf + at, "float").toFixed(3),
    );
    return `${obj} ${matrix.join(" ")}`;
  });
  m.pdfium.wasmExports.free(buf);
  return objects;
}

describe("undoing a chain of text edits", () => {
  test.each([
    "paragraph-sample.pdf",
    "subset-font-sample.pdf",
    "letter-spacing-sample.pdf",
    "justified-sample.pdf",
    "table-sample.pdf",
    "rotated-text-sample.pdf",
  ])("%s gets back exactly what it had at every step", async (name) => {
    const opened = await readFile(path.join(FIXTURES, name));
    const doc = await EditorDocument.open(new Uint8Array(opened));
    const page = doc.page(0);
    PdfiumTextReader.populate(doc, page, "auto");
    const longest = page.runs.reduce((a, b) =>
      b.text.length > a.text.length ? b : a,
    );
    const run = (): TextRun => page.findRun(longest.id)!;

    const history = new HistoryStack();
    const state = () => ({ text: run().text, objects: objectsOnPage(doc) });
    const states = [state()];
    const clock = vi.spyOn(Date, "now");
    EDITS.forEach((edit, i) => {
      // Far enough apart that each edit is a step of its own.
      clock.mockReturnValue(i * 10_000);
      const nextText = edit(run().text);
      history.execute(
        new EditTextCommand({ pageIndex: 0, runId: longest.id, nextText }),
        doc,
      );
      page.flushGenerate(doc.module);
      states.push(state());
    });
    clock.mockRestore();

    for (let round = 0; round < 2; round += 1) {
      for (let step = EDITS.length - 1; step >= 0; step -= 1) {
        history.undo(doc);
        page.flushGenerate(doc.module);
        expect(state(), `undo to step ${step}`).toEqual(states[step]);
      }
      EDITS.forEach((_, i) => {
        history.redo(doc);
        page.flushGenerate(doc.module);
        expect(run().text).toBe(states[i + 1].text);
        // Redo writes new objects; the next undo has to find those.
        states[i + 1] = state();
      });
    }
    doc.dispose();
  });
});
