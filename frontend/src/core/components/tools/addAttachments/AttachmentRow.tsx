import { useState, type ReactNode } from 'react';
import { ActionIcon, Badge, Group, Stack, Text, TextInput, Tooltip } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import LocalIcon from '@app/components/shared/LocalIcon';
import { formatFileSize } from '@app/utils/fileUtils';
import type { AttachmentRowData } from '@app/hooks/tools/addAttachments/useAttachmentManager';

interface AttachmentRowProps {
  row: AttachmentRowData;
  disabled: boolean;
  isDownloading: boolean;
  onDownload: (name: string) => void;
  onDelete: (id: string) => void;
  onRestore: (id: string) => void;
  onRename: (id: string, newName: string) => void;
}

interface RowActionProps {
  label: string;
  icon: ReactNode;
  color?: string;
  disabled?: boolean;
  loading?: boolean;
  onClick: () => void;
}

const RowAction = ({ label, icon, color = 'gray', disabled, loading, onClick }: RowActionProps) => (
  <Tooltip label={label} openDelay={400}>
    <ActionIcon
      variant="subtle"
      size="sm"
      color={color}
      aria-label={label}
      disabled={disabled}
      loading={loading}
      onClick={onClick}
    >
      {icon}
    </ActionIcon>
  </Tooltip>
);

export const AttachmentRow = ({
  row,
  disabled,
  isDownloading,
  onDownload,
  onDelete,
  onRestore,
  onRename,
}: AttachmentRowProps) => {
  const { t } = useTranslation();
  /** The name being typed, or null when the row is not being renamed. */
  const [draftName, setDraftName] = useState<string | null>(null);

  const isStaged = row.kind === 'staged';
  const isDeleted = row.kind === 'deleted';

  const badges = {
    existing: null,
    staged: { color: 'teal', text: t('attachments.badges.staged', 'NEW') },
    renamed: { color: 'orange', text: t('attachments.badges.renamed', 'RENAMED') },
    deleted: { color: 'red', text: t('attachments.badges.deleted', 'DELETED') },
  };
  const badge = badges[row.kind];

  const commitRename = () => {
    if (draftName !== null) onRename(row.id, draftName);
    setDraftName(null);
  };

  return (
    <Group
      gap="xs"
      p="xs"
      wrap="nowrap"
      data-testid="attachment-row"
      style={{
        border: `1px ${isStaged ? 'dashed' : 'solid'} var(--border-default)`,
        borderRadius: 'var(--mantine-radius-sm)',
      }}
    >
      {draftName !== null ? (
        <>
          <TextInput
            size="xs"
            autoFocus
            aria-label={t('attachments.rename', 'Rename attachment')}
            value={draftName}
            onChange={(event) => setDraftName(event.currentTarget.value)}
            onKeyDown={(event) => {
              if (event.key === 'Enter') commitRename();
              if (event.key === 'Escape') setDraftName(null);
            }}
            style={{ flex: 1, minWidth: 0 }}
          />
          <RowAction label={t('save', 'Save')} icon={<LocalIcon icon="check-rounded" width="1rem" height="1rem" />} onClick={commitRename} />
          <RowAction label={t('cancel', 'Cancel')} icon={<LocalIcon icon="close-rounded" width="1rem" height="1rem" />} onClick={() => setDraftName(null)} />
        </>
      ) : (
        <>
          <Stack gap={2} style={{ flex: 1, minWidth: 0 }}>
            <Text
              size="sm"
              title={row.kind === 'renamed' ? `${row.originalName} → ${row.name}` : row.name}
              c={isDeleted ? 'dimmed' : undefined}
              td={isDeleted ? 'line-through' : undefined}
              lineClamp={2}
              style={{ overflowWrap: 'anywhere' }}
            >
              {row.name}
            </Text>
            <Group gap="xs">
              {row.size !== undefined && (
                <Text size="xs" c="dimmed">{formatFileSize(row.size)}</Text>
              )}
              {badge && <Badge size="xs" variant="light" color={badge.color}>{badge.text}</Badge>}
            </Group>
          </Stack>
          <Group gap={2} wrap="nowrap" style={{ flexShrink: 0 }}>
            {isDeleted ? (
              <RowAction
                label={t('attachments.restore', 'Undo delete')}
                icon={<LocalIcon icon="undo-rounded" width="1rem" height="1rem" />}
                disabled={disabled}
                onClick={() => onRestore(row.id)}
              />
            ) : (
              <>
                {!isStaged && (
                  <RowAction
                    label={t('attachments.downloadSingle', 'Download attachment')}
                    icon={<LocalIcon icon="download-rounded" width="1rem" height="1rem" />}
                    disabled={disabled}
                    loading={isDownloading}
                    onClick={() => onDownload(row.originalName)}
                  />
                )}
                <RowAction
                  label={t('attachments.rename', 'Rename attachment')}
                  icon={<LocalIcon icon="edit-rounded" width="1rem" height="1rem" />}
                  disabled={disabled}
                  onClick={() => setDraftName(row.name)}
                />
                <RowAction
                  label={t('attachments.remove', 'Remove attachment')}
                  icon={isStaged
                    ? <LocalIcon icon="close-rounded" width="1rem" height="1rem" />
                    : <LocalIcon icon="delete-outline-rounded" width="1rem" height="1rem" />}
                  color="red"
                  disabled={disabled}
                  onClick={() => onDelete(row.id)}
                />
              </>
            )}
          </Group>
        </>
      )}
    </Group>
  );
};
