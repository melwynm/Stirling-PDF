import { useEffect, useMemo, useState } from 'react';
import { ActionIcon, Box, Code, Image, Loader, Modal, ScrollArea, Text, TextInput } from '@mantine/core';
import type { PdfAttachmentObject } from '@embedpdf/models';
import { useTranslation } from 'react-i18next';
import { alert } from '@app/components/toast';
import LocalIcon from '@app/components/shared/LocalIcon';
import { downloadBlob } from '@app/utils/downloadUtils';
import {
  memberExtension,
  memberPreviewKind,
  readPortfolioMemberFile,
} from '@app/utils/portfolioMembers';
import '@app/components/viewer/AttachmentSidebar.css';

const SIDEBAR_WIDTH = '15rem';
const MAX_TEXT_PREVIEW = 200_000;

interface PortfolioSidebarProps {
  visible: boolean;
  thumbnailVisible: boolean;
  file: File;
  members: PdfAttachmentObject[];
  /** Name of the member on screen, if one is being previewed. */
  previewedName: string | null;
  /** An editing tool is open, so a PDF has to be added to the workbench to be worked on. */
  addInsteadOfPreview: boolean;
  onPreview: (file: File) => void;
  onImport: (file: File) => Promise<boolean>;
  /** Runs an action that leaves the current file, once any unsaved changes are dealt with. */
  guardLeaving: (action: () => void) => void;
}

type QuickLook = { name: string } & ({ imageUrl: string } | { text: string });

const MemberIcon = ({ member }: { member: PdfAttachmentObject }) => {
  const size = { width: '1.4rem', height: '1.4rem', style: { flexShrink: 0, color: 'var(--text-secondary)' } };
  const extension = memberExtension(member.name);
  if (['zip', '7z', 'rar', 'gz', 'tar'].includes(extension)) return <LocalIcon icon="folder-zip-outline-rounded" {...size} />;
  if (['csv', 'xls', 'xlsx', 'ods'].includes(extension)) return <LocalIcon icon="table-view-outline-rounded" {...size} />;
  switch (memberPreviewKind(member)) {
    case 'pdf': return <LocalIcon icon="picture-as-pdf-outline-rounded" {...size} />;
    case 'image': return <LocalIcon icon="image-outline-rounded" {...size} />;
    case 'text': return <LocalIcon icon="description-outline-rounded" {...size} />;
    default: return <LocalIcon icon="draft-outline-rounded" {...size} />;
  }
};

const formatSize = (bytes?: number): string => {
  if (bytes === undefined || bytes < 0) return '';
  if (bytes < 1024) return `${bytes} B`;
  const units = ['KB', 'MB', 'GB'];
  const exponent = Math.min(Math.floor(Math.log(bytes) / Math.log(1024)), units.length);
  return `${parseFloat((bytes / 1024 ** exponent).toFixed(1))} ${units[exponent - 1]}`;
};

export const PortfolioSidebar = ({
  visible,
  thumbnailVisible,
  file,
  members,
  previewedName,
  addInsteadOfPreview,
  onPreview,
  onImport,
  guardLeaving,
}: PortfolioSidebarProps) => {
  const { t } = useTranslation();
  const [searchTerm, setSearchTerm] = useState('');
  const [busyName, setBusyName] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [quickLook, setQuickLook] = useState<QuickLook | null>(null);

  useEffect(() => {
    const url = quickLook && 'imageUrl' in quickLook ? quickLook.imageUrl : null;
    return () => {
      if (url) URL.revokeObjectURL(url);
    };
  }, [quickLook]);

  const filteredMembers = useMemo(() => {
    const term = searchTerm.trim().toLowerCase();
    return term ? members.filter((member) => member.name.toLowerCase().includes(term)) : members;
  }, [members, searchTerm]);

  const withMember = async (member: PdfAttachmentObject, use: (memberFile: File) => void | Promise<void>) => {
    if (busyName) return;
    setBusyName(member.name);
    setError(null);
    try {
      const memberFile = await readPortfolioMemberFile(file, member);
      if (memberFile) {
        await use(memberFile);
      } else {
        setError(t('viewer.portfolio.memberUnavailable', 'This file could not be read from the portfolio.'));
      }
    } finally {
      setBusyName(null);
    }
  };

  const addMember = (member: PdfAttachmentObject) =>
    withMember(member, async (memberFile) => {
      if (!(await onImport(memberFile))) {
        setError(t('viewer.portfolio.importFailed', 'This file could not be added to your workspace.'));
      } else if (memberPreviewKind(member) !== 'pdf') {
        // Only a PDF opens in the viewer, so say where the others went.
        alert({
          alertType: 'success',
          title: t('viewer.portfolio.imported', '{{name}} was added to your files', { name: member.name }),
          expandable: false,
        });
      }
    });

  const download = (member: PdfAttachmentObject) =>
    withMember(member, (memberFile) => downloadBlob(memberFile, member.name));

  const open = (member: PdfAttachmentObject) => {
    const kind = memberPreviewKind(member);
    if (kind === 'none') return download(member);
    if (kind === 'pdf' && addInsteadOfPreview) return addMember(member);
    return withMember(member, async (memberFile) => {
      if (kind === 'pdf') {
        onPreview(memberFile);
      } else if (kind === 'image') {
        setQuickLook({ name: member.name, imageUrl: URL.createObjectURL(memberFile) });
      } else {
        const text = await memberFile.text();
        setQuickLook({
          name: member.name,
          text: text.length > MAX_TEXT_PREVIEW ? `${text.slice(0, MAX_TEXT_PREVIEW)}…` : text,
        });
      }
    });
  };

  const runForMember = (member: PdfAttachmentObject, action: (member: PdfAttachmentObject) => Promise<void>) => {
    if (memberPreviewKind(member) === 'pdf') {
      guardLeaving(() => void action(member));
    } else {
      void action(member);
    }
  };

  const openLabel = (member: PdfAttachmentObject) =>
    memberPreviewKind(member) === 'none'
      ? t('viewer.portfolio.download', 'Download {{name}}', { name: member.name })
      : t('viewer.portfolio.open', 'Open {{name}}', { name: member.name });

  if (!visible) return null;

  return (
    <Box
      className="attachment-sidebar"
      data-testid="portfolio-sidebar"
      style={{
        position: 'fixed',
        right: thumbnailVisible ? SIDEBAR_WIDTH : 0,
        top: 0,
        bottom: 0,
        width: SIDEBAR_WIDTH,
        zIndex: 998,
      }}
    >
      <div className="attachment-sidebar__header">
        <div className="attachment-sidebar__header-title">
          <span className="attachment-sidebar__header-icon">
            <LocalIcon icon="library-books-outline-rounded" width="1.3rem" height="1.3rem" />
          </span>
          <Text fw={600} size="sm" tt="uppercase" lts={0.5}>
            {t('viewer.portfolio.title', 'Portfolio')}
          </Text>
        </div>
      </div>

      <Box px="sm" pb="sm" className="attachment-sidebar__search">
        <TextInput
          value={searchTerm}
          placeholder={t('viewer.portfolio.searchPlaceholder', 'Search files')}
          aria-label={t('viewer.portfolio.searchPlaceholder', 'Search files')}
          onChange={(event) => setSearchTerm(event.currentTarget.value)}
          leftSection={<LocalIcon icon="search" width="1.1rem" height="1.1rem" />}
          size="xs"
        />
      </Box>

      <ScrollArea style={{ flex: 1 }}>
        <Box p="sm" className="attachment-sidebar__content">
          {error && (
            <Text size="sm" c="red" ta="center" pb="sm" role="alert">{error}</Text>
          )}

          <div className="attachment-list">
            {filteredMembers.map((member) => {
              const isCurrent = member.name === previewedName;
              return (
                <div
                  key={member.name}
                  className={`attachment-item portfolio-item${isCurrent ? ' portfolio-item--current' : ''}`}
                >
                  <button
                    type="button"
                    className="portfolio-item__open"
                    aria-label={openLabel(member)}
                    aria-current={isCurrent || undefined}
                    onClick={() => runForMember(member, open)}
                  >
                    <MemberIcon member={member} />
                    <span className="attachment-item__content">
                      <Text component="span" size="sm" fw={500} className="attachment-item__title">
                        {member.name}
                      </Text>
                      <Text component="span" size="xs" c="dimmed" className="attachment-item__meta">
                        {[formatSize(member.size), member.creationDate?.toLocaleDateString()].filter(Boolean).join(' • ')}
                      </Text>
                    </span>
                  </button>
                  {busyName === member.name ? (
                    <Loader size="xs" />
                  ) : (
                    <div className="portfolio-item__actions">
                      <ActionIcon
                        variant="subtle"
                        size="sm"
                        c="var(--text-secondary)"
                        aria-label={t('viewer.portfolio.import', 'Add {{name}} to your files', { name: member.name })}
                        title={t('viewer.portfolio.importShort', 'Add to your files')}
                        onClick={() => runForMember(member, addMember)}
                      >
                        <LocalIcon icon="add-rounded" width="1.2rem" height="1.2rem" />
                      </ActionIcon>
                      <ActionIcon
                        variant="subtle"
                        size="sm"
                        c="var(--text-secondary)"
                        aria-label={t('viewer.portfolio.download', 'Download {{name}}', { name: member.name })}
                        title={t('viewer.portfolio.downloadShort', 'Download')}
                        onClick={() => void download(member)}
                      >
                        <LocalIcon icon="download-rounded" width="1.2rem" height="1.2rem" />
                      </ActionIcon>
                    </div>
                  )}
                </div>
              );
            })}
          </div>

          {filteredMembers.length === 0 && (
            <div className="attachment-sidebar__empty-state">
              <Text size="sm" c="dimmed" ta="center">
                {members.length === 0
                  ? t('viewer.portfolio.empty', 'This portfolio has no files')
                  : t('viewer.portfolio.noMatch', 'No files match your search')}
              </Text>
            </div>
          )}
        </Box>
      </ScrollArea>

      <Modal opened={quickLook !== null} onClose={() => setQuickLook(null)} title={quickLook?.name} size="xl" centered>
        {quickLook && ('imageUrl' in quickLook ? (
          <Image src={quickLook.imageUrl} alt={quickLook.name} fit="contain" mah="70vh" />
        ) : (
          <Code block mah="70vh" style={{ overflow: 'auto', whiteSpace: 'pre-wrap' }}>{quickLook.text}</Code>
        ))}
      </Modal>
    </Box>
  );
};
