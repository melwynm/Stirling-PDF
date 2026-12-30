/**
 * Load-time repairs, applied to the bytes before PDFium ever sees them.
 *
 * Each pass is optional and self-cancelling: it returns the original bytes
 * unless it is certain it improved them. A document this cannot understand
 * is opened exactly as it arrived, which is always a valid outcome.
 */
import { consolidateContents } from "@app/tools/pdfTextEditor/pdfdoc/passes/consolidateContents";

/**
 * Above this the parse the passes need costs more than the repairs are worth,
 * and the failure they guard against is rare in files this large.
 */
const MAX_PREPARE_BYTES = 96 * 1024 * 1024;

export async function prepareForEditing(
  bytes: Uint8Array,
): Promise<Uint8Array> {
  if (bytes.length > MAX_PREPARE_BYTES) return bytes;
  let out = bytes;

  // Scanned over the bytes, not a decoded string: this runs on every open,
  // and converting a multi-megabyte file to a string just to answer "is
  // there anything to do?" is pure latency on the load path.
  if (hasContentsArray(out)) {
    try {
      const merged = await consolidateContents(out);
      if (merged) out = merged.bytes;
    } catch {
      /* leaving the bytes alone is always safe */
    }
  }

  return out;
}

const CONTENTS = "/Contents";
const WHITESPACE = new Set([0x20, 0x09, 0x0d, 0x0a, 0x0c, 0x00]);
const OPEN_BRACKET = 0x5b;

const isDigit = (byte: number) => byte >= 0x30 && byte <= 0x39;

/** Index of the first byte at or after `i` that is not whitespace. */
function skipSpace(bytes: Uint8Array, i: number): number {
  let j = i;
  while (j < bytes.length && WHITESPACE.has(bytes[j])) j += 1;
  return j;
}

/** True when one of the objects in `nums` is an array: `22 0 obj [`. */
function namesAnArray(bytes: Uint8Array, nums: Set<number>): boolean {
  for (let i = 4; i < bytes.length - 3; i += 1) {
    if (bytes[i] !== 0x6f || bytes[i + 1] !== 0x62 || bytes[i + 2] !== 0x6a) {
      continue;
    }
    if (bytes[skipSpace(bytes, i + 3)] !== OPEN_BRACKET) continue;
    const head = String.fromCharCode(...bytes.subarray(Math.max(0, i - 20), i));
    const num = head.match(/(\d+)\s+\d+\s*$/);
    if (num && nums.has(parseInt(num[1], 10))) return true;
  }
  return false;
}

/**
 * True when some page's `/Contents` is an array rather than one stream,
 * written in place or as a reference to an array object. PDFium writes the
 * second form, so a file saved here comes back with it.
 */
function hasContentsArray(bytes: Uint8Array): boolean {
  const referenced = new Set<number>();
  const first = CONTENTS.charCodeAt(0);
  const limit = bytes.length - CONTENTS.length;
  for (let i = 0; i < limit; i += 1) {
    if (bytes[i] !== first) continue;
    let k = 1;
    while (k < CONTENTS.length && bytes[i + k] === CONTENTS.charCodeAt(k)) {
      k += 1;
    }
    if (k < CONTENTS.length) continue;
    let j = skipSpace(bytes, i + CONTENTS.length);
    if (bytes[j] === OPEN_BRACKET) return true;
    let num = 0;
    const start = j;
    for (; j < bytes.length && isDigit(bytes[j]); j += 1) {
      num = num * 10 + bytes[j] - 0x30;
    }
    if (j > start) referenced.add(num);
    i = j - 1;
  }
  return referenced.size > 0 && namesAnArray(bytes, referenced);
}
