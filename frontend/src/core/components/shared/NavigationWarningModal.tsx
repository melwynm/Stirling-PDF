import { useState } from "react";
import { useNavigationGuard } from "@app/contexts/NavigationContext";
import { UnsavedChangesDialog } from "@app/components/shared/UnsavedChangesDialog";

interface NavigationWarningModalProps {
  onApplyAndContinue?: () => Promise<void>;
  onExportAndContinue?: () => Promise<void>;
  /** Called when discarding - allows saving applied changes while discarding pending ones */
  onDiscardAndContinue?: () => Promise<void>;
}

const NavigationWarningModal = ({ onApplyAndContinue, onExportAndContinue, onDiscardAndContinue }: NavigationWarningModalProps) => {
  const [saving, setSaving] = useState(false);
  const { showNavigationWarning, hasUnsavedChanges, pendingNavigation, cancelNavigation, confirmNavigation, setHasUnsavedChanges } =
    useNavigationGuard();

  const handleKeepWorking = () => {
    cancelNavigation();
  };

  const handleDiscardChanges = async () => {
    // If a discard handler is provided, call it to save any already-applied changes, then discard the unsaved changes
    if (onDiscardAndContinue) {
      await onDiscardAndContinue();
    }
    setHasUnsavedChanges(false);
    confirmNavigation();
  };

  const saveAndContinue = async (save: () => Promise<void>) => {
    setSaving(true);
    try {
      await save();
      setHasUnsavedChanges(false);
      confirmNavigation();
    } catch (error) {
      // Leaving now would lose the changes; the tool shows why the save failed.
      console.error("Save before leaving failed:", error);
      cancelNavigation();
    } finally {
      setSaving(false);
    }
  };

  // Only show modal if there are unsaved changes AND there's an actual pending navigation
  // This prevents the modal from showing due to spurious state updates
  if (!hasUnsavedChanges || !pendingNavigation) {
    return null;
  }

  return (
    <UnsavedChangesDialog
      opened={showNavigationWarning}
      saving={saving}
      onKeepWorking={handleKeepWorking}
      onDiscard={handleDiscardChanges}
      onSave={onApplyAndContinue && (() => saveAndContinue(onApplyAndContinue))}
      onExport={onExportAndContinue && (() => saveAndContinue(onExportAndContinue))}
    />
  );
};

export default NavigationWarningModal;
