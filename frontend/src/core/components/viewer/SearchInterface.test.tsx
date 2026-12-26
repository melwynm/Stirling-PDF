import { act, fireEvent, render, screen } from '@testing-library/react';
import { MantineProvider } from '@mantine/core';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { SearchInterface } from '@app/components/viewer/SearchInterface';
import { ViewerContext } from '@app/contexts/ViewerContext';

describe('SearchInterface', () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it('shows the number of results that arrive after the search call returns', async () => {
    let state: { results: unknown[] | null; activeIndex: number } = { results: null, activeIndex: 0 };
    const viewer = {
      getSearchState: () => state,
      searchActions: { search: vi.fn().mockResolvedValue(null), clear: vi.fn() },
    } as unknown as React.ContextType<typeof ViewerContext>;

    render(
      <MantineProvider>
        <ViewerContext.Provider value={viewer}>
          <SearchInterface visible onClose={() => {}} />
        </ViewerContext.Provider>
      </MantineProvider>
    );
    fireEvent.change(screen.getByPlaceholderText('search.placeholder'), { target: { value: 'total' } });
    state = { results: [], activeIndex: 1 };
    await act(() => vi.advanceTimersByTimeAsync(1000));

    state = { results: [{}, {}, {}], activeIndex: 1 };
    await act(() => vi.advanceTimersByTimeAsync(1000));

    expect(screen.getByText(/of 3/)).toBeTruthy();
  });
});
