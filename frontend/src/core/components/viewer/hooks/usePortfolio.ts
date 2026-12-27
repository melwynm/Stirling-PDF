import { useCallback, useEffect, useRef, useState } from 'react';
import type { PdfAttachmentObject } from '@embedpdf/models';
import { useFileActions, useFileState } from '@app/contexts/FileContext';
import { useToolWorkflow } from '@app/contexts/ToolWorkflowContext';
import { useViewer } from '@app/contexts/ViewerContext';
import { createQuickKey, type StirlingFile } from '@app/types/fileContext';
import type { FileId } from '@app/types/file';
import { readPortfolioMembers } from '@app/utils/portfolioMembers';

interface OpenPortfolio {
  file: StirlingFile;
  members: PdfAttachmentObject[];
}

interface UsePortfolioOptions {
  /** The workbench file on screen, or behind the member being previewed. */
  activeFile: StirlingFile | null;
  previewFile: File | null;
}

/**
 * Tracks the portfolio on screen. One of its PDFs can be previewed in the viewer without being
 * added to the workbench; choosing a tool adds it first.
 */
export function usePortfolio({ activeFile, previewFile }: UsePortfolioOptions) {
  const { setPreviewFile, registerPreviewImport } = useToolWorkflow();
  const { isAttachmentSidebarVisible, toggleAttachmentSidebar, setActiveFileIndex } = useViewer();
  const { selectors } = useFileState();
  const { actions } = useFileActions();
  const [opened, setOpened] = useState<OpenPortfolio | null>(null);
  const [memberFile, setMemberFile] = useState<File | null>(null);

  const activeFileId = activeFile?.fileId ?? null;
  // New files go in front of the others, so the portfolio loses its place until that is put right.
  const [isAddingFile, setIsAddingFile] = useState(false);
  const portfolio = opened && (isAddingFile || opened.file.fileId === activeFileId) ? opened : null;
  const isPreviewingMember = previewFile !== null && previewFile === memberFile;

  const activeFileRef = useRef(activeFile);
  activeFileRef.current = activeFile;

  /** Called once the viewer has listed a document's attachments; without any it is no portfolio. */
  const checkForPortfolio = useCallback(async (fileId: string, attachmentCount: number) => {
    const file = activeFileRef.current;
    if (!file || file.fileId !== fileId || attachmentCount === 0) return;
    const members = await readPortfolioMembers(file);
    if (members && activeFileRef.current?.fileId === fileId) {
      setOpened({ file, members });
    }
  }, []);

  // Show the files when a portfolio opens, and take the panel away again when it goes.
  const portfolioId = portfolio?.file.fileId ?? null;
  const openedPanelRef = useRef(false);
  useEffect(() => {
    if (portfolioId && !isAttachmentSidebarVisible) {
      openedPanelRef.current = true;
      toggleAttachmentSidebar();
    } else if (!portfolioId && openedPanelRef.current) {
      openedPanelRef.current = false;
      if (isAttachmentSidebarVisible) toggleAttachmentSidebar();
    }
    // Only on a change of portfolio: closing the panel by hand must stick.
  }, [portfolioId]);

  const closePreview = useCallback(() => {
    registerPreviewImport(null);
    setMemberFile(null);
    setPreviewFile(null);
  }, [registerPreviewImport, setPreviewFile]);

  /**
   * Adds a member to the workbench. A PDF becomes the one selected file and is shown; the viewer
   * can't show anything else. False if it could not be added.
   */
  const importMember = useCallback(async (file: File): Promise<boolean> => {
    const isPdf = file.type === 'application/pdf';
    // A file the workbench already holds is not added again, so look for that copy.
    const findExisting = (): FileId | undefined => {
      const quickKey = createQuickKey(file);
      return selectors.getFiles().find((existing) => existing.quickKey === quickKey)?.fileId;
    };
    const showFile = (id: FileId | undefined) => {
      const index = selectors.getFiles().findIndex((existing) => existing.fileId === id);
      if (index !== -1) setActiveFileIndex(index);
    };
    if (!isPdf) {
      const portfolioId = activeFileRef.current?.fileId;
      setIsAddingFile(true);
      try {
        const added = await actions.addFiles([file]);
        return added.length > 0 || findExisting() !== undefined;
      } finally {
        showFile(portfolioId);
        setIsAddingFile(false);
      }
    }
    const added = await actions.addFiles([file]);
    const fileId = added[0]?.fileId ?? findExisting();
    if (!fileId) return false;
    closePreview();
    actions.setSelectedFiles([fileId]);
    showFile(fileId);
    return true;
  }, [actions, selectors, closePreview, setActiveFileIndex]);

  const previewMember = useCallback((file: File) => {
    setMemberFile(file);
    setPreviewFile(file);
    registerPreviewImport(() => importMember(file));
  }, [importMember, registerPreviewImport, setPreviewFile]);

  // The preview belongs to its portfolio: drop it when another file is opened or the viewer closes.
  const closeRef = useRef<(() => void) | null>(null);
  closeRef.current = isPreviewingMember ? closePreview : null;
  useEffect(() => {
    if (!portfolio) closeRef.current?.();
  }, [portfolio]);
  useEffect(() => () => closeRef.current?.(), []);

  return {
    portfolio,
    previewedName: isPreviewingMember ? previewFile.name : null,
    checkForPortfolio,
    previewMember,
    importMember,
    closePreview,
  };
}
