import { useCallback, useMemo, useRef } from "react";
import { useAllFiles } from "@app/contexts/FileContext";
import type {
  FileId,
  StirlingFile,
  StirlingFileStub,
} from "@app/types/fileContext";

export interface UnreducedOutputs {
  unreduced: number;
  total: number;
}

/**
 * Counts outputs that are no smaller than the input they replaced, matching each
 * output to its input through the version chain's parentFileId.
 */
export function countUnreducedOutputs(
  inputSizes: ReadonlyMap<FileId, number>,
  outputs: ReadonlyArray<StirlingFileStub | undefined>,
): UnreducedOutputs {
  let unreduced = 0;
  let total = 0;
  for (const output of outputs) {
    const inputSize = output?.parentFileId
      ? inputSizes.get(output.parentFileId)
      : undefined;
    if (output === undefined || inputSize === undefined) continue;
    total++;
    if (output.size >= inputSize) unreduced++;
  }
  return { unreduced, total };
}

/**
 * Tracks which compress results did not shrink. Call recordInputs with the files
 * about to be compressed: the inputs leave FileContext once their outputs replace
 * them, so their sizes are not recoverable afterwards.
 */
export function useUnreducedOutputs() {
  const inputSizesRef = useRef<ReadonlyMap<FileId, number>>(new Map());
  const { fileStubs } = useAllFiles();

  const recordInputs = useCallback((files: readonly StirlingFile[]) => {
    inputSizesRef.current = new Map(files.map((f) => [f.fileId, f.size]));
  }, []);

  // Stubs that are not outputs of the recorded inputs are ignored by the count
  const result = useMemo(() => countUnreducedOutputs(inputSizesRef.current, fileStubs), [fileStubs]);

  return { ...result, recordInputs };
}
