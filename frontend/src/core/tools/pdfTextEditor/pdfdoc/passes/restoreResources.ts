/**
 * Put back resources a save dropped while the page still uses them.
 *
 * PDFium rewrites only the content streams whose objects changed, and then
 * drops the resource names it did not write itself. A stream left as it was
 * can still paint with one of those names: a page whose gradient or pattern
 * lived in an untouched stream lost it on the first edit elsewhere.
 *
 * Every name the saved content uses but the saved resources lack is copied,
 * with everything it refers to, from the file as it was opened. A graphics
 * state PDFium itself named isn't in that file; the caller can supply those.
 */
import { fromLatin1, toLatin1 } from "@app/tools/pdfTextEditor/pdfdoc/bytes";
import {
  parseOps,
  tokenize,
} from "@app/tools/pdfTextEditor/pdfdoc/contentOps";
import { RawPdf, setDictEntry } from "@app/tools/pdfTextEditor/pdfdoc/raw";
import {
  appendRevision,
  plainObject,
  streamObject,
  type RevisionObject,
} from "@app/tools/pdfTextEditor/pdfdoc/revision";

/** Resource category each operator looks its name operand up in. */
const CATEGORY: Record<string, string> = {
  sh: "Shading",
  scn: "Pattern",
  SCN: "Pattern",
  cs: "ColorSpace",
  CS: "ColorSpace",
  gs: "ExtGState",
  Tf: "Font",
  Do: "XObject",
  BDC: "Properties",
  DP: "Properties",
};

/** More than any real resource needs; a longer chain means the copy went astray. */
const MAX_COPIED_OBJECTS = 2000;

interface ResourceUse {
  category: string;
  name: string;
}

function resourcesUsed(content: string): ResourceUse[] {
  const uses = new Map<string, ResourceUse>();
  for (const { op, operands } of parseOps(content)) {
    const category = CATEGORY[op];
    if (!category) continue;
    const operand = op === "Tf" ? operands[0] : operands[operands.length - 1];
    if (operand?.[0] !== "/") continue;
    const name = operand.slice(1);
    uses.set(`${category}/${name}`, { category, name });
  }
  return [...uses.values()];
}

function lookUp(
  pdf: RawPdf,
  resources: string,
  { category, name }: ResourceUse,
): string | null {
  const names = pdf.resolve(resources, category);
  return names ? (pdf.valueSpan(names, name)?.text ?? null) : null;
}

/** Copies objects between files, giving each a new number once. */
class ObjectCopier {
  readonly objects: RevisionObject[] = [];
  private readonly numbers = new Map<number, number>();

  constructor(
    private readonly from: RawPdf,
    private nextNum: number,
  ) {}

  /** `text` with every reference pointing at a copy of what it named. */
  copyValue(text: string): string {
    const tokens = tokenize(text);
    let out = "";
    let at = 0;
    for (let i = 0; i + 2 < tokens.length; i += 1) {
      if (
        tokens[i + 2].text !== "R" ||
        !/^\d+$/.test(tokens[i].text) ||
        !/^\d+$/.test(tokens[i + 1].text)
      ) {
        continue;
      }
      const num = this.copyObject(parseInt(tokens[i].text, 10));
      out += `${text.slice(at, tokens[i].start)}${num} 0 R`;
      at = tokens[i + 2].end;
      i += 2;
    }
    return out + text.slice(at);
  }

  private copyObject(num: number): number {
    const known = this.numbers.get(num);
    if (known !== undefined) return known;
    if (this.numbers.size >= MAX_COPIED_OBJECTS) {
      throw new Error("Too many objects behind one resource");
    }
    const copy = this.nextNum;
    this.nextNum += 1;
    this.numbers.set(num, copy);

    const stream = this.from.rawStream(num);
    if (stream) {
      const dict = this.copyValue(stream.dictWithoutLength);
      this.objects.push({ num: copy, body: streamObject(dict, stream.data) });
    } else {
      const body = this.copyValue(this.from.objectBody(num) ?? "null");
      this.objects.push({ num: copy, body: plainObject(body) });
    }
    return copy;
  }
}

export interface RestoreOptions {
  /** Page indices whose content was regenerated. */
  pages: number[];
  /** Definitions of the graphics states PDFium named on a page, by name. */
  graphicsStates?: (pageIndex: number) => Promise<Map<string, string>>;
}

/** Returns null when no page is missing a resource that can be supplied. */
export async function restoreResources(
  savedBytes: Uint8Array,
  originalBytes: Uint8Array,
  options: RestoreOptions,
): Promise<Uint8Array | null> {
  const saved = await RawPdf.parse(savedBytes);
  if (!saved || saved.encrypted) return null;

  const wanted: { index: number; num: number; missing: ResourceUse[] }[] = [];
  for (const index of new Set(options.pages)) {
    const num = saved.pageNumberAt(index);
    const content = num === null ? null : await saved.pageContent(num);
    if (num === null || !content) continue;
    const resources = saved.pageInherited(num, "Resources") ?? "<< >>";
    const missing = resourcesUsed(toLatin1(content)).filter(
      (use) => lookUp(saved, resources, use) === null,
    );
    if (missing.length > 0) wanted.push({ index, num, missing });
  }
  if (wanted.length === 0) return null;

  const parsed = await RawPdf.parse(originalBytes);
  const original = parsed?.encrypted ? null : parsed;
  const copier =
    original && new ObjectCopier(original, saved.highestObjectNumber + 1);
  const pages: RevisionObject[] = [];
  for (const { index, num, missing } of wanted) {
    const originalNum = original?.pageNumberAt(index) ?? null;
    const source =
      originalNum === null
        ? null
        : (original?.pageInherited(originalNum, "Resources") ?? null);
    const fromOriginal = (use: ResourceUse): string | null => {
      const value = original && source && lookUp(original, source, use);
      return value && copier ? copier.copyValue(value) : null;
    };
    const values = missing.map((use) => ({ use, value: fromOriginal(use) }));
    const unnamed = values.filter(
      ({ use, value }) => value === null && use.category === "ExtGState",
    );
    if (unnamed.length > 0 && options.graphicsStates) {
      const states = await options.graphicsStates(index);
      for (const entry of unnamed) {
        entry.value = states.get(entry.use.name) ?? null;
      }
    }

    let resources = saved.pageInherited(num, "Resources") ?? "<< >>";
    let changed = false;
    for (const { use, value } of values) {
      if (value === null) continue;
      const names = saved.resolve(resources, use.category) ?? "<< >>";
      const added = setDictEntry(names, use.name, value);
      const next = added && setDictEntry(resources, use.category, added.trim());
      if (!next) continue;
      resources = next;
      changed = true;
    }
    const body = saved.objectBody(num);
    const page =
      changed && body && setDictEntry(body, "Resources", resources.trim());
    if (page) pages.push({ num, body: fromLatin1(page) });
  }
  if (pages.length === 0) return null;
  return appendRevision(saved, [...(copier?.objects ?? []), ...pages]);
}
