import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import {
  extractAllAttachments,
  extractSingleAttachment,
  listAttachments,
} from '@app/services/attachmentService';
import { downloadFile } from '@app/services/downloadService';
import type { ManageAttachmentsParameters } from '@app/hooks/tools/addAttachments/useManageAttachmentsOperation';

export type AttachmentRowKind = 'existing' | 'staged' | 'renamed' | 'deleted';

export interface AttachmentRowData {
  id: string;
  originalName: string;
  name: string;
  size?: number;
  kind: AttachmentRowKind;
  /** The file to attach, for a staged row. */
  file?: File;
}

export type AttachmentChanges = Omit<ManageAttachmentsParameters, 'convertToPdfA3b'>;

const sameName = (a: string, b: string) => a.toLowerCase() === b.toLowerCase();

const nameTaken = (rows: AttachmentRowData[], name: string, exceptId?: string) =>
  rows.some((row) => row.id !== exceptId && row.kind !== 'deleted' && sameName(row.name, name));

const unchangedKind = (row: AttachmentRowData): AttachmentRowKind =>
  row.name === row.originalName ? 'existing' : 'renamed';

/**
 * Lists the attachments of a PDF and collects the user's changes to them, without
 * touching the document. The tool applies `changes` when the user saves.
 */
export function useAttachmentManager(activeFile: File | null) {
  const { t } = useTranslation();
  const [rows, setRows] = useState<AttachmentRowData[]>([]);
  const [isLoading, setIsLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  /** Name of the attachment being downloaded, or true while all of them are. */
  const [downloading, setDownloading] = useState<string | true | null>(null);
  const [reloadCount, setReloadCount] = useState(0);
  const nextStagedId = useRef(0);

  useEffect(() => {
    let cancelled = false;
    setRows([]);
    setError(null);
    if (!activeFile) {
      setIsLoading(false);
      return;
    }

    setIsLoading(true);
    listAttachments(activeFile)
      .then((attachments) => {
        if (cancelled) return;
        // Files can be staged while the list is still loading, so keep them.
        setRows((staged) => [
          ...attachments.map((attachment, index): AttachmentRowData => ({
            id: `existing-${index}`,
            originalName: attachment.filename,
            name: attachment.filename,
            size: attachment.size,
            kind: 'existing',
          })),
          ...staged,
        ]);
      })
      .catch(() => {
        if (!cancelled) setError(t('attachments.loadFailed', 'The attachments could not be read.'));
      })
      .finally(() => {
        if (!cancelled) setIsLoading(false);
      });

    return () => {
      cancelled = true;
    };
  }, [activeFile, reloadCount, t]);

  const reportDuplicate = useCallback((name: string) => {
    setError(t('attachments.duplicateName', "An attachment named '{{name}}' already exists.", { name }));
  }, [t]);

  const stageFiles = useCallback((files: File[]) => {
    setError(null);
    const next = [...rows];
    for (const file of files) {
      if (nameTaken(next, file.name)) {
        reportDuplicate(file.name);
        continue;
      }
      next.push({
        id: `staged-${nextStagedId.current++}`,
        originalName: file.name,
        name: file.name,
        size: file.size,
        kind: 'staged',
        file,
      });
    }
    setRows(next);
  }, [rows, reportDuplicate]);

  const deleteRow = useCallback((id: string) => {
    setError(null);
    setRows((prev) => prev
      .filter((row) => row.id !== id || row.kind !== 'staged')
      .map((row) => (row.id === id ? { ...row, kind: 'deleted' as const } : row)));
  }, []);

  const restoreRow = useCallback((id: string) => {
    const row = rows.find((candidate) => candidate.id === id);
    if (!row) return;
    if (nameTaken(rows, row.name, id)) {
      reportDuplicate(row.name);
      return;
    }
    setError(null);
    setRows(rows.map((other) => (other.id === id ? { ...other, kind: unchangedKind(other) } : other)));
  }, [rows, reportDuplicate]);

  const renameRow = useCallback((id: string, newName: string) => {
    const name = newName.trim();
    if (!name) return;
    if (nameTaken(rows, name, id)) {
      reportDuplicate(name);
      return;
    }
    setError(null);
    setRows(rows.map((row) => {
      if (row.id !== id) return row;
      const renamed = { ...row, name };
      if (row.kind !== 'staged' || !row.file) return { ...renamed, kind: unchangedKind(renamed) };
      const { type, lastModified } = row.file;
      return { ...renamed, file: new File([row.file], name, { type, lastModified }) };
    }));
  }, [rows, reportDuplicate]);

  const discardChanges = useCallback(() => setReloadCount((count) => count + 1), []);

  const download = useCallback(async (attachmentName?: string) => {
    if (!activeFile) return;
    setError(null);
    setDownloading(attachmentName ?? true);
    try {
      if (attachmentName) {
        await downloadFile({
          data: await extractSingleAttachment(activeFile, attachmentName),
          filename: attachmentName,
        });
      } else {
        await downloadFile({
          data: await extractAllAttachments(activeFile),
          filename: `${activeFile.name.replace(/\.[^/.]+$/, '')}_attachments.zip`,
        });
      }
    } catch {
      setError(t('attachments.downloadFailed', 'The attachment could not be downloaded.'));
    } finally {
      setDownloading(null);
    }
  }, [activeFile, t]);

  const changes = useMemo((): AttachmentChanges => ({
    renames: rows
      .filter((row) => row.kind === 'renamed')
      .map((row) => ({ oldName: row.originalName, newName: row.name })),
    deletions: rows.filter((row) => row.kind === 'deleted').map((row) => row.originalName),
    additions: rows.flatMap((row) => (row.kind === 'staged' && row.file ? [row.file] : [])),
  }), [rows]);

  return {
    rows,
    changes,
    changeCount: rows.filter((row) => row.kind !== 'existing').length,
    isLoading,
    error,
    downloading,
    stageFiles,
    deleteRow,
    restoreRow,
    renameRow,
    discardChanges,
    download,
  };
}

export type AttachmentManager = ReturnType<typeof useAttachmentManager>;
