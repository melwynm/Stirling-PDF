// @vitest-environment node
import { describe, expect, test } from "vitest";
import { toLatin1 } from "@app/tools/pdfTextEditor/pdfdoc/bytes";
import { prepareForEditing } from "@app/tools/pdfTextEditor/pdfdoc/prepareForEditing";
import { RawPdf } from "@app/tools/pdfTextEditor/pdfdoc/raw";
import {
  buildClassicPdf,
  streamBody,
} from "@app/tools/pdfTextEditor/__tests__/pdfFixtures";

// PDFium 2.7 saves a page's /Contents as a reference to an array object.
function pdfWithContentsObject(body: string): Uint8Array {
  return buildClassicPdf(
    [
      { num: 1, body: "<< /Type /Catalog /Pages 2 0 R >>" },
      { num: 2, body: "<< /Type /Pages /Kids [3 0 R] /Count 1 >>" },
      {
        num: 3,
        body: "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 9 9] /Resources << >> /Contents 6 0 R >>",
      },
      { num: 4, body: streamBody("", "q 1 0 0 RG") },
      { num: 5, body: streamBody("", "0 0 5 5 re S Q") },
      { num: 6, body },
    ],
    1,
  );
}

describe("a /Contents that refers to an array object", () => {
  test("is read as the streams the array lists", async () => {
    const pdf = (await RawPdf.parse(
      pdfWithContentsObject("[ 4 0 R  5 0 R ]"),
    ))!;
    expect(pdf.contentRefs(pdf.objectBody(3)!)).toEqual([4, 5]);
    expect(toLatin1((await pdf.pageContent(3))!)).toBe(
      "q 1 0 0 RG\n0 0 5 5 re S Q\n",
    );
  });

  test("is merged into one stream before editing", async () => {
    const prepared = await prepareForEditing(
      pdfWithContentsObject("[ 4 0 R  5 0 R ]"),
    );
    const pdf = (await RawPdf.parse(prepared))!;
    const refs = pdf.contentRefs(pdf.objectBody(3)!);
    expect(refs).toHaveLength(1);
    expect(toLatin1((await pdf.streamData(refs[0]))!)).toContain(
      "q 1 0 0 RG\n0 0 5 5 re S Q",
    );
  });

  test("leaves a reference to a single stream alone", async () => {
    const bytes = pdfWithContentsObject(streamBody("", "0 0 5 5 re S"));
    expect(await prepareForEditing(bytes)).toBe(bytes);
  });
});
