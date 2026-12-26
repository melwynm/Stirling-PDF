import { useState } from 'react';
import { Alert, Button, FileButton, ScrollArea, Skeleton, Stack, Text, TextInput } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import LocalIcon from '@app/components/shared/LocalIcon';
import { AttachmentRow } from '@app/components/tools/addAttachments/AttachmentRow';
import PdfA3bCheckbox from '@app/components/tools/addAttachments/PdfA3bCheckbox';
import type { AttachmentManager } from '@app/hooks/tools/addAttachments/useAttachmentManager';

/** From this many attachments on, the list can be filtered. */
const FILTER_THRESHOLD = 5;

interface AttachmentManagerSettingsProps {
  manager: AttachmentManager;
  convertToPdfA3b: boolean;
  onConvertToPdfA3bChange: (convert: boolean) => void;
  disabled?: boolean;
}

const AttachmentManagerSettings = ({
  manager,
  convertToPdfA3b,
  onConvertToPdfA3bChange,
  disabled = false,
}: AttachmentManagerSettingsProps) => {
  const { t } = useTranslation();
  const [filter, setFilter] = useState('');
  const { rows, isLoading, downloading } = manager;

  const canFilter = rows.length >= FILTER_THRESHOLD;
  const term = canFilter ? filter.trim().toLowerCase() : '';
  const visibleRows = rows.filter((row) => row.name.toLowerCase().includes(term));

  return (
    <Stack gap="sm">
      {manager.error && <Alert color="red" p="xs">{manager.error}</Alert>}

      {canFilter && (
        <TextInput
          size="xs"
          aria-label={t('attachments.filterPlaceholder', 'Filter attachments...')}
          placeholder={t('attachments.filterPlaceholder', 'Filter attachments...')}
          value={filter}
          onChange={(event) => setFilter(event.currentTarget.value)}
          leftSection={<LocalIcon icon="search" width="1rem" height="1rem" />}
        />
      )}

      {isLoading && <Skeleton h="3rem" />}
      {!isLoading && !manager.error && rows.length === 0 && (
        <Text size="sm" c="dimmed" ta="center">
          {t('attachments.noAttachments', 'This PDF has no attachments yet.')}
        </Text>
      )}
      {visibleRows.length > 0 && (
        <ScrollArea.Autosize mah={320} type="auto" offsetScrollbars="present">
          <Stack gap="xs">
            {visibleRows.map((row) => (
              <AttachmentRow
                key={row.id}
                row={row}
                disabled={disabled || downloading !== null}
                isDownloading={downloading === row.originalName}
                onDownload={manager.download}
                onDelete={manager.deleteRow}
                onRestore={manager.restoreRow}
                onRename={manager.renameRow}
              />
            ))}
          </Stack>
        </ScrollArea.Autosize>
      )}

      <FileButton multiple onChange={manager.stageFiles} disabled={disabled}>
        {(props) => (
          <Button
            {...props}
            size="xs"
            variant="light"
            disabled={disabled}
            leftSection={<LocalIcon icon="add" width="1rem" height="1rem" />}
          >
            {t('attachments.addAttachments', 'Add attachments...')}
          </Button>
        )}
      </FileButton>

      {rows.some((row) => row.kind !== 'staged') && (
        <Button
          size="xs"
          variant="subtle"
          disabled={disabled || downloading !== null}
          loading={downloading === true}
          onClick={() => void manager.download()}
          leftSection={<LocalIcon icon="download-rounded" width="1rem" height="1rem" />}
        >
          {t('attachments.extractAll', 'Extract all')}
        </Button>
      )}

      {manager.changeCount > 0 && (
        <>
          <PdfA3bCheckbox checked={convertToPdfA3b} onChange={onConvertToPdfA3bChange} disabled={disabled} />
          <Button size="xs" variant="subtle" color="gray" disabled={disabled} onClick={manager.discardChanges}>
            {t('attachments.discardChanges', 'Discard changes')}
          </Button>
        </>
      )}
    </Stack>
  );
};

export default AttachmentManagerSettings;
