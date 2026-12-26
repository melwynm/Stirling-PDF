import { act, renderHook, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, test, vi } from 'vitest';
import { useAttachmentManager } from '@app/hooks/tools/addAttachments/useAttachmentManager';
import { buildManageAttachmentsFormData } from '@app/hooks/tools/addAttachments/useManageAttachmentsOperation';
import { listAttachments, type AttachmentInfo } from '@app/services/attachmentService';

const translate = (_key: string, fallback: string, values?: Record<string, string>) =>
  fallback.replace('{{name}}', values?.name ?? '');
vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: translate }) }));
vi.mock('@app/services/attachmentService');
vi.mock('@app/services/downloadService');

const pdf = (name: string) => new File(['%PDF'], name, { type: 'application/pdf' });
const names = (rows: { name: string }[]) => rows.map((row) => row.name);

async function openDocument(...filenames: string[]) {
  vi.mocked(listAttachments).mockResolvedValue(filenames.map((filename) => ({ filename, size: 4 })));
  const file = pdf('document.pdf');
  const hook = renderHook(({ activeFile }) => useAttachmentManager(activeFile), {
    initialProps: { activeFile: file },
  });
  await waitFor(() => expect(hook.result.current.rows).toHaveLength(filenames.length));
  return hook;
}

afterEach(() => vi.clearAllMocks());

describe('useAttachmentManager', () => {
  test('keeps files staged while the list is loading', async () => {
    let finish!: (list: AttachmentInfo[]) => void;
    vi.mocked(listAttachments).mockReturnValue(new Promise((resolve) => { finish = resolve; }));
    const file = pdf('document.pdf');
    const { result } = renderHook(() => useAttachmentManager(file));

    act(() => result.current.stageFiles([pdf('new.pdf')]));
    await act(async () => finish([{ filename: 'old.pdf' }]));

    expect(names(result.current.rows)).toEqual(['old.pdf', 'new.pdf']);
    expect(result.current.changeCount).toBe(1);
  });

  test('drops pending changes when another document is opened', async () => {
    const { result, rerender } = await openDocument('old.pdf');
    act(() => result.current.stageFiles([pdf('new.pdf')]));

    vi.mocked(listAttachments).mockResolvedValue([{ filename: 'other.pdf' }]);
    rerender({ activeFile: pdf('second.pdf') });

    await waitFor(() => expect(names(result.current.rows)).toEqual(['other.pdf']));
    expect(result.current.changeCount).toBe(0);
  });

  test('collects renames, deletions and additions for one request', async () => {
    const { result } = await openDocument('a.txt', 'b.txt', 'c.txt');
    act(() => result.current.renameRow('existing-0', ' first.txt '));
    act(() => result.current.deleteRow('existing-1'));
    act(() => result.current.stageFiles([pdf('new.pdf')]));
    act(() => result.current.renameRow('staged-0', 'extra.pdf'));

    const { changes } = result.current;
    expect(changes.renames).toEqual([{ oldName: 'a.txt', newName: 'first.txt' }]);
    expect(changes.deletions).toEqual(['b.txt']);
    expect(names(changes.additions)).toEqual(['extra.pdf']);

    const form = buildManageAttachmentsFormData({ ...changes, convertToPdfA3b: true }, pdf('document.pdf'));
    expect(JSON.parse(form.get('opsJson') as string)).toEqual({
      renames: changes.renames,
      deletions: changes.deletions,
    });
    expect((form.get('attachments') as File).name).toBe('extra.pdf');
    expect(form.get('convertToPdfA3b')).toBe('true');
  });

  test('refuses a name that is already used, also when undoing a deletion', async () => {
    const { result } = await openDocument('a.txt', 'b.txt');
    act(() => result.current.renameRow('existing-0', 'B.TXT'));
    expect(result.current.changeCount).toBe(0);
    expect(result.current.error).toContain('B.TXT');

    act(() => result.current.deleteRow('existing-0'));
    act(() => result.current.stageFiles([pdf('a.txt')]));
    act(() => result.current.restoreRow('existing-0'));
    expect(result.current.changes.deletions).toEqual(['a.txt']);
    expect(result.current.error).toContain('a.txt');
  });

  test('reports a list that cannot be read', async () => {
    vi.mocked(listAttachments).mockRejectedValue(new Error('500'));
    const file = pdf('document.pdf');
    const { result } = renderHook(() => useAttachmentManager(file));
    await waitFor(() => expect(result.current.error).toBe('The attachments could not be read.'));
    expect(result.current.isLoading).toBe(false);
  });
});
