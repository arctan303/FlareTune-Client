// @vitest-environment jsdom
import { fireEvent, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import type { CascadeMenuItem } from '../common/CascadeMenu';
import { openContextMenu } from '../common/ContextMenuHost';
import type { HistoryTrackItem, UnifiedTrack } from '../../types/ipc';
import { useLibraryStore } from '../../stores/libraryStore';
import { usePlayerStore } from '../../stores/playerStore';
import { HomeView } from './HomeView';

vi.mock('../common/ContextMenuHost', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../common/ContextMenuHost')>()),
  openContextMenu: vi.fn(),
}));

function makeTrack(id: string, title = id, playable = true): HistoryTrackItem {
  return {
    id,
    title,
    displayTitle: title,
    artist: 'A',
    source: 'local',
    playedAt: Date.now(),
    availability: { status: playable ? 'available' : 'source_disabled' },
  } as unknown as HistoryTrackItem;
}

describe('HomeView continue-listening track tiles', () => {
  const playTrackMock = vi.fn().mockResolvedValue(undefined);

  beforeAll(() => {
    globalThis.ResizeObserver = class {
      observe() {}
      unobserve() {}
      disconnect() {}
    } as unknown as typeof ResizeObserver;
  });

  beforeEach(() => {
    playTrackMock.mockClear();
    vi.mocked(openContextMenu).mockClear();
    usePlayerStore.setState({
      queue: [makeTrack('existing') as UnifiedTrack],
      queueIndex: 0,
      track: makeTrack('existing') as UnifiedTrack,
      playTrack: playTrackMock,
    });
    const unplayable = makeTrack('disabled-first', '不可用', false);
    const t1 = makeTrack('continue-1', '继续收听1');
    const t2 = makeTrack('continue-2', '继续收听2');
    useLibraryStore.setState({
      tracks: [t1, t2] as UnifiedTrack[],
      randomTracks: [t1, t2] as UnifiedTrack[],
      randomLoading: false,
      randomError: null,
      history: {
        tracks: [unplayable, t1, t2],
        artists: [],
        collections: [],
      },
      historyError: null,
      error: null,
      loading: false,
      sources: [],
      fetchTracks: vi.fn().mockResolvedValue(undefined),
      fetchRandomTracks: vi.fn().mockResolvedValue(undefined),
      fetchHistory: vi.fn().mockResolvedValue(undefined),
    } as unknown as Partial<ReturnType<typeof useLibraryStore.getState>>);
  });

  it('replaces queue with playable continueTracks at the exact filtered startIndex on tile click', async () => {
    const user = userEvent.setup();
    render(<HomeView />);

    // Unplayable first item is not clickable as playback; click the second playable tile.
    await user.click(screen.getByRole('button', { name: '继续收听2' }));

    expect(playTrackMock).toHaveBeenCalledTimes(1);
    const [target, queueArg, opts] = playTrackMock.mock.calls[0];
    expect(queueArg.map((t: UnifiedTrack) => t.id)).toEqual(['continue-1', 'continue-2']);
    expect(target.id).toBe('continue-2');
    expect(opts).toMatchObject({ mode: 'manual', startIndex: 1 });
    expect(queueArg[opts.startIndex]).toBe(target);
  });

  it('routes context menu 播放 through the exact same action as tile click', async () => {
    render(<HomeView />);
    fireEvent.contextMenu(screen.getByRole('button', { name: '继续收听2' }));

    expect(openContextMenu).toHaveBeenCalledTimes(1);
    const items = vi.mocked(openContextMenu).mock.calls[0][2] as CascadeMenuItem[];
    const playNow = items.find((i) => i.id === 'play-now');
    expect(playNow).toBeDefined();
    playNow?.onSelect?.();

    expect(playTrackMock).toHaveBeenCalledTimes(1);
    const [target, queueArg, opts] = playTrackMock.mock.calls[0];
    expect(queueArg.map((t: UnifiedTrack) => t.id)).toEqual(['continue-1', 'continue-2']);
    expect(target.id).toBe('continue-2');
    expect(opts).toMatchObject({ mode: 'manual', startIndex: 1 });
    expect(queueArg[opts.startIndex]).toBe(target);
  });
});
