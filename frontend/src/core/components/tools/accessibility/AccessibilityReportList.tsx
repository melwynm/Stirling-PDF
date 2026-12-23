import { Alert, Badge, Divider, Group, Stack, Text } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { PrivateContent } from '@app/components/shared/PrivateContent';
import type {
  AccessibilityCheck,
  AccessibilityCheckStatus,
  AccessibilityFileReport,
  AccessibilityReport,
} from '@app/types/accessibility';

const STATUS_ORDER: AccessibilityCheckStatus[] = ['FAIL', 'WARNING', 'PASS', 'NOT_APPLICABLE'];
const MAX_PAGES_LISTED = 10;

const checkName = (t: TFunction, id: string): string => {
  switch (id) {
    case 'tagged': return t('checkAccessibility.checks.tagged', 'Tags');
    case 'textLayer': return t('checkAccessibility.checks.textLayer', 'Readable text');
    case 'documentTitle': return t('checkAccessibility.checks.documentTitle', 'Document title');
    case 'titleShown': return t('checkAccessibility.checks.titleShown', 'Title shown in viewers');
    case 'documentLanguage': return t('checkAccessibility.checks.documentLanguage', 'Document language');
    case 'figureDescriptions': return t('checkAccessibility.checks.figureDescriptions', 'Image descriptions');
    case 'headings': return t('checkAccessibility.checks.headings', 'Headings');
    case 'tableHeaders': return t('checkAccessibility.checks.tableHeaders', 'Table headers');
    case 'formFieldNames': return t('checkAccessibility.checks.formFieldNames', 'Form field names');
    case 'tabOrder': return t('checkAccessibility.checks.tabOrder', 'Tab order');
    case 'fontsEmbedded': return t('checkAccessibility.checks.fontsEmbedded', 'Embedded fonts');
    case 'assistiveAccess': return t('checkAccessibility.checks.assistiveAccess', 'Assistive technology access');
    case 'bookmarks': return t('checkAccessibility.checks.bookmarks', 'Bookmarks');
    default: return id;
  }
};

const StatusBadge = ({ status }: { status: AccessibilityCheckStatus }) => {
  const { t } = useTranslation();
  const badges: Record<AccessibilityCheckStatus, { color: string; label: string }> = {
    FAIL: { color: 'red', label: t('checkAccessibility.status.fail', 'Problem') },
    WARNING: { color: 'yellow', label: t('checkAccessibility.status.warning', 'Review') },
    PASS: { color: 'green', label: t('checkAccessibility.status.pass', 'Passed') },
    NOT_APPLICABLE: { color: 'gray', label: t('checkAccessibility.status.notApplicable', 'Not needed') },
  };
  // The theme's light grey badge has almost no contrast in dark mode
  const variant = status === 'NOT_APPLICABLE' ? 'default' : 'light';
  return (
    <Badge size="sm" variant={variant} color={badges[status].color} style={{ flexShrink: 0 }}>
      {badges[status].label}
    </Badge>
  );
};

const CheckRow = ({ check }: { check: AccessibilityCheck }) => {
  const { t } = useTranslation();
  const listedPages = check.pages.slice(0, MAX_PAGES_LISTED).join(', ');

  return (
    <Stack gap={2} py={6}>
      <Group justify="space-between" gap="xs" wrap="nowrap">
        <Text size="sm" fw={500}>{checkName(t, check.id)}</Text>
        <StatusBadge status={check.status} />
      </Group>
      <Text size="xs" c="dimmed">{check.message}</Text>
      {listedPages && (
        <Text size="xs" c="dimmed">
          {t('checkAccessibility.report.pages', 'Pages: {{pages}}', {
            pages: check.pages.length > MAX_PAGES_LISTED ? `${listedPages}…` : listedPages,
          })}
        </Text>
      )}
    </Stack>
  );
};

const PdfUaSummary = ({ pdfUa }: { pdfUa: AccessibilityReport['pdfUa'] }) => {
  const { t } = useTranslation();
  switch (pdfUa.status) {
    case 'COMPLIANT':
      return <Text size="xs">{t('checkAccessibility.pdfUa.compliant', 'Passes the automatic PDF/UA-1 checks.')}</Text>;
    case 'NOT_COMPLIANT':
      return (
        <details>
          <Text component="summary" size="xs" style={{ cursor: 'pointer' }}>
            {t('checkAccessibility.pdfUa.failedRules', 'PDF/UA-1 rules that fail: {{number}}', {
              number: pdfUa.failedRules.length,
            })}
          </Text>
          {pdfUa.failedRules.map((rule) => (
            <Text key={`${rule.clause}-${rule.testNumber}`} size="xs" c="dimmed" mt={4}>
              {`${rule.clause}-${rule.testNumber}: ${rule.description}`}
            </Text>
          ))}
        </details>
      );
    default:
      return <Text size="xs">{t('checkAccessibility.pdfUa.unavailable', 'The PDF/UA-1 check could not run on this file.')}</Text>;
  }
};

const AccessibilityReportList = ({ reports }: { reports: AccessibilityFileReport[] }) => {
  const { t } = useTranslation();

  return (
    <Stack gap="lg">
      {reports.map(({ fileId, fileName, report, error }) => (
        <Stack gap="xs" key={fileId}>
          <PrivateContent>
            <Text size="sm" fw={600} truncate>{fileName}</Text>
          </PrivateContent>
          {error && <Alert color="red">{error}</Alert>}
          {report && (
            <>
              <Text size="xs" c="dimmed">
                {t('checkAccessibility.report.summary', 'Problems: {{failed}}, to review: {{warnings}}, passed: {{passed}}', {
                  failed: report.failed,
                  warnings: report.warnings,
                  passed: report.passed,
                })}
              </Text>
              <Stack gap={0}>
                {[...report.checks]
                  .sort((a, b) => STATUS_ORDER.indexOf(a.status) - STATUS_ORDER.indexOf(b.status))
                  .map((check, index) => (
                    <div key={check.id}>
                      {index > 0 && <Divider />}
                      <CheckRow check={check} />
                    </div>
                  ))}
              </Stack>
              <Divider />
              <PdfUaSummary pdfUa={report.pdfUa} />
            </>
          )}
        </Stack>
      ))}
      <Text size="xs" c="dimmed">
        {t(
          'checkAccessibility.report.limits',
          'These checks are automatic. A clean report does not prove that a document is accessible: reading order and the wording of descriptions need a person to review them.'
        )}
      </Text>
    </Stack>
  );
};

export default AccessibilityReportList;
