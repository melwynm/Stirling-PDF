import { Button, Stack } from "@mantine/core";
import { useTranslation } from "react-i18next";
import { createToolFlow } from "@app/components/tools/shared/createToolFlow";
import AccessibilityReportList from "@app/components/tools/accessibility/AccessibilityReportList";
import FixAccessibilitySettings from "@app/components/tools/accessibility/FixAccessibilitySettings";
import { useAccessibilityCheck } from "@app/hooks/tools/accessibility/useAccessibilityCheck";
import { useFixAccessibilityParameters } from "@app/hooks/tools/accessibility/useFixAccessibilityParameters";
import { useFixAccessibilityOperation } from "@app/hooks/tools/accessibility/useFixAccessibilityOperation";
import { useBaseTool } from "@app/hooks/tools/shared/useBaseTool";
import { useEndpointEnabled } from "@app/hooks/useEndpointConfig";
import { BaseToolProps, ToolComponent } from "@app/types/tool";

const CheckAccessibility = (props: BaseToolProps) => {
  const { t } = useTranslation();

  const base = useBaseTool(
    'checkAccessibility',
    useFixAccessibilityParameters,
    useFixAccessibilityOperation,
    props
  );
  const { enabled: checkEnabled } = useEndpointEnabled('check-accessibility');
  const { reports, isChecking, check } = useAccessibilityCheck(base.selectedFiles);

  return createToolFlow({
    files: {
      selectedFiles: base.selectedFiles,
      isCollapsed: base.hasResults,
    },
    steps: [
      {
        title: t("checkAccessibility.steps.check", "Check"),
        content: (
          <Stack gap="md">
            <Button
              variant="outline"
              onClick={check}
              loading={isChecking}
              disabled={!base.hasFiles || !checkEnabled || base.operation.isLoading}
            >
              {t("checkAccessibility.check", "Check accessibility")}
            </Button>
            {reports.length > 0 && <AccessibilityReportList reports={reports} />}
          </Stack>
        ),
      },
      {
        title: t("checkAccessibility.steps.fix", "Fix title and language"),
        isCollapsed: base.settingsCollapsed,
        onCollapsedClick: base.settingsCollapsed ? base.handleSettingsReset : undefined,
        content: (
          <FixAccessibilitySettings
            parameters={base.params.parameters}
            onParameterChange={base.params.updateParameter}
            disabled={base.endpointLoading}
          />
        ),
      },
    ],
    executeButton: {
      text: t("checkAccessibility.submit", "Apply Fixes"),
      isVisible: !base.hasResults,
      loadingText: t("loading"),
      onClick: base.handleExecute,
      disabled: !base.params.validateParameters() || !base.hasFiles || !base.endpointEnabled,
    },
    review: {
      isVisible: base.hasResults,
      operation: base.operation,
      title: t("checkAccessibility.results", "Fixed Files"),
      onFileClick: base.handleThumbnailClick,
      onUndo: base.handleUndo,
    },
  });
};

export default CheckAccessibility as ToolComponent;
