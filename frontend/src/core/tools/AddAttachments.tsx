import { useEffect, useState } from "react";
import { useTranslation } from "react-i18next";
import { useFileSelection } from "@app/contexts/FileContext";
import { createToolFlow } from "@app/components/tools/shared/createToolFlow";
import { BaseToolProps, ToolComponent } from "@app/types/tool";
import { useEndpointEnabled } from "@app/hooks/useEndpointConfig";
import { useAttachmentManager } from "@app/hooks/tools/addAttachments/useAttachmentManager";
import { useAddAttachmentsOperation } from "@app/hooks/tools/addAttachments/useAddAttachmentsOperation";
import { useManageAttachmentsOperation } from "@app/hooks/tools/addAttachments/useManageAttachmentsOperation";
import AttachmentManagerSettings from "@app/components/tools/addAttachments/AttachmentManagerSettings";
import { useAddAttachmentsTips } from "@app/components/tooltips/useAddAttachmentsTips";

const AddAttachments = ({ onPreviewFile, onComplete, onError }: BaseToolProps) => {
  const { t } = useTranslation();
  const { selectedFiles } = useFileSelection();
  const addAttachmentsTips = useAddAttachmentsTips();
  const [isCollapsed, setIsCollapsed] = useState(false);
  const [convertToPdfA3b, setConvertToPdfA3b] = useState(false);

  const operation = useManageAttachmentsOperation();
  // After saving, the selected file is the saved document, so the list shows the result.
  const manager = useAttachmentManager(selectedFiles[0] ?? null);
  const { changes, changeCount } = manager;

  const { enabled: endpointEnabled, loading: endpointLoading } = useEndpointEnabled("batch-process-attachments");

  // A new change starts another round, so the previous results no longer apply
  useEffect(() => {
    if (changeCount === 0) return;
    operation.resetResults();
    onPreviewFile?.(null);
  }, [changeCount]);

  const handleSave = async () => {
    try {
      await operation.executeOperation({ ...changes, convertToPdfA3b }, selectedFiles.slice(0, 1));
      if (operation.files && onComplete) {
        onComplete(operation.files);
      }
    } catch (error: any) {
      onError?.(error?.message || t("AddAttachmentsRequest.error.failed", "The attachments could not be changed."));
    }
  };

  const hasFiles = selectedFiles.length > 0;
  const hasResults = operation.files.length > 0 || operation.downloadUrl !== null;

  return createToolFlow({
    files: {
      selectedFiles,
      isCollapsed: hasResults,
    },
    steps: [
      {
        title: t("AddAttachmentsRequest.attachments", "Attachments"),
        isCollapsed: !hasFiles || isCollapsed,
        onCollapsedClick: () => setIsCollapsed((collapsed) => !collapsed),
        tooltip: addAttachmentsTips,
        content: (
          <AttachmentManagerSettings
            manager={manager}
            convertToPdfA3b={convertToPdfA3b}
            onConvertToPdfA3bChange={setConvertToPdfA3b}
            disabled={endpointLoading || !endpointEnabled || operation.isLoading}
          />
        ),
      },
    ],
    executeButton: {
      text: t("attachments.saveChanges", "Save changes ({{count}})", { count: changeCount }),
      isVisible: changeCount > 0,
      loadingText: t("loading"),
      onClick: handleSave,
      disabled: !hasFiles || !endpointEnabled,
    },
    review: {
      isVisible: hasResults,
      operation,
      title: t("AddAttachmentsRequest.results.title", "Attachment Results"),
      onFileClick: (file) => onPreviewFile?.(file),
      onUndo: async () => {
        await operation.undoOperation();
        onPreviewFile?.(null);
      },
    },
  });
};

// Automations add attachments without looking at the document first
AddAttachments.tool = () => useAddAttachmentsOperation;

export default AddAttachments as ToolComponent;
