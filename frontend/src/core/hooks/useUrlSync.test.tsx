import { act, renderHook } from '@testing-library/react';
import type { ReactNode } from 'react';
import { BrowserRouter, useNavigate } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { ToolRegistry } from '@app/data/toolsTaxonomy';
import { useNavigationUrlSync } from '@app/hooks/useUrlSync';

vi.mock('@app/contexts/AppConfigContext', () => ({
  useAppConfig: () => ({ config: { premiumEnabled: false } }),
}));
vi.mock('@app/utils/scarfTracking', () => ({ firePixel: vi.fn() }));

const registry = { compress: { name: 'Compress' } } as unknown as ToolRegistry;
const wrapper = ({ children }: { children: ReactNode }) => <BrowserRouter>{children}</BrowserRouter>;

describe('useNavigationUrlSync', () => {
  beforeEach(() => window.history.replaceState(null, '', '/'));

  it('opens the tool in the address', () => {
    window.history.replaceState(null, '', '/compress');
    const select = vi.fn();
    renderHook(() => useNavigationUrlSync(null, select, vi.fn(), registry), { wrapper });
    expect(select).toHaveBeenCalledWith('compress');
  });

  it('opens the tool that a login leads to', () => {
    window.history.replaceState(null, '', '/login?from=%2Fcompress');
    const select = vi.fn();
    const { result } = renderHook(
      () => {
        useNavigationUrlSync(null, select, vi.fn(), registry);
        return useNavigate();
      },
      { wrapper },
    );
    expect(select).not.toHaveBeenCalled();

    act(() => {
      void result.current('/compress', { replace: true });
    });
    expect(select).toHaveBeenCalledWith('compress');
  });
});
