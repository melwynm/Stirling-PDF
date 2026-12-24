import { act, render } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import ShowJS from '@app/tools/ShowJS';

const mocks = vi.hoisted(() => ({
  renders: 0,
  workflow: {
    registerCustomWorkbenchView: vi.fn(),
    unregisterCustomWorkbenchView: vi.fn(),
    setCustomWorkbenchViewData: vi.fn(),
    clearCustomWorkbenchViewData: vi.fn(),
  },
  navigation: { actions: { setWorkbench: vi.fn() } },
  t: (key: string, fallback?: string) => fallback ?? key,
}));

vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: mocks.t }) }));
vi.mock('@app/services/apiClient', () => ({ default: { post: vi.fn() } }));
vi.mock('@app/contexts/ToolWorkflowContext', () => ({ useToolWorkflow: () => mocks.workflow }));
vi.mock('@app/contexts/NavigationContext', () => ({
  useNavigationActions: () => mocks.navigation,
  useNavigationState: () => ({ selectedTool: 'showJS', workbench: 'viewer' }),
}));
vi.mock('@app/contexts/file/fileHooks', () => ({
  useFileSelection: () => ({ clearSelections: vi.fn() }),
}));
vi.mock('@app/components/tools/showJS/ShowJSView', () => ({ default: () => null }));
vi.mock('@app/hooks/tools/shared/useBaseTool', () => ({
  useBaseTool: (_name: string, _useParams: unknown, useOperation: () => unknown) => ({
    operation: useOperation(),
    selectedFiles: [],
    hasFiles: false,
  }),
}));
vi.mock('@app/components/tools/shared/createToolFlow', () => ({
  createToolFlow: () => {
    mocks.renders += 1;
    // Fail instead of hanging if the component keeps re-rendering itself.
    if (mocks.renders > 20) throw new Error('ShowJS re-renders without end');
    return null;
  },
}));

describe('ShowJS', () => {
  beforeEach(() => {
    mocks.renders = 0;
  });

  it('settles when no file is selected', async () => {
    render(<ShowJS />);
    await act(async () => {
      await Promise.resolve();
    });

    expect(mocks.renders).toBeLessThan(5);
  });
});
