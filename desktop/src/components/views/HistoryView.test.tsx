// @vitest-environment jsdom
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { UnifiedTrack } from '../../types/ipc';
import { useLibraryStore } from '../../stores/libraryStore';
import { usePlayerStore } from '../../stores/playerStore';
import { HistoryView } from './HistoryView';

function makeTrack(id: string, title = id, playable = true): UnifiedTrack {
  return {
    id,
    title,
    displayTitle: title,
    artist: 'A',
    source: 'local',
    availability: { status: playable ? 'available' : 'source_disabled' },
  } as unknown as UnifiedTrack;
}

const QUEUE_KEY = 'flaretune:desktop:past-queues:v1:default';

describe('HistoryView queue snapshot save & restore', () => {
  const playTrackMock = vi.fn().mockResolvedValue(undefined);

  beforeEach(() => {
    localStorage.clear();
    playTrackMock.mockClear();
    usePlayerStore.setState({
      queue: [],
      queueIndex: -1,
      track: null,
      playTrack: playTrackMock,
    });
    useLibraryStore.setState({
      history: { tracks: [], artists: [], collections: [] },
      historyLoading: false,
      historyError: null,
      playStats: null,
      playStatsLoading: false,
      playStatsError: null,
      sources: [],
      fetchHistory: vi.fn().mockResolvedValue(undefined),
      fetchPlayStats: vi.fn().mockResolvedValue(undefined),
    } as unknown as Partial<ReturnType<typeof useLibraryStore.getState>>);
  });

  it('restores the exact second duplicate from a saved snapshot with currentQueueIndex', async () => {
    const a0 = makeTrack('a', 'first-copy');
    const disabled = makeTrack('u', 'disabled', false);
    const a2 = makeTrack('a', 'second-copy');
    localStorage.setItem(
      QUEUE_KEY,
      JSON.stringify([
        {
          id: 'q1',
          savedAt: Date.now(),
          tracks: [a0, disabled, a2],
          currentTrackId: 'a',
          currentQueueIndex: 2,
        },
      ])
    );

    const user = userEvent.setup();
    render(<HistoryView />);
    await user.click(screen.getByRole('tab', { name: '历史队列' }));
    await user.click(screen.getByRole('button', { name: '恢复并播放此队列' }));

    expect(playTrackMock).toHaveBeenCalledTimes(1);
    const [target, playableQueue, opts] = playTrackMock.mock.calls[0];
    expect(playableQueue).toEqual([a0, a2]);
    expect(opts).toEqual({ startIndex: 1 });
    expect(target).toEqual(a2);
    expect(playableQueue[opts.startIndex]).toBe(target);
  });

  it('falls back to first id match for legacy snapshots without currentQueueIndex', async () => {
    const a0 = makeTrack('a', 'first-copy');
    const a2 = makeTrack('a', 'second-copy');
    localStorage.setItem(
      QUEUE_KEY,
      JSON.stringify([
        {
          id: 'legacy',
          savedAt: Date.now(),
          tracks: [a0, a2],
          currentTrackId: 'a',
        },
      ])
    );

    const user = userEvent.setup();
    render(<HistoryView />);
    await user.click(screen.getByRole('tab', { name: '历史队列' }));
    await user.click(screen.getByRole('button', { name: '恢复并播放此队列' }));

    expect(playTrackMock).toHaveBeenCalledTimes(1);
    const [target, playableQueue, opts] = playTrackMock.mock.calls[0];
    expect(target).toEqual(a0);
    expect(opts).toEqual({ startIndex: 0 });
    expect(playableQueue[opts.startIndex]).toBe(target);
  });

  it('writes currentQueueIndex when saving a queue snapshot', async () => {
    const a0 = makeTrack('a', 'first');
    const a1 = makeTrack('a', 'second');
    usePlayerStore.setState({ queue: [a0, a1], queueIndex: 1, track: a1 });
    render(<HistoryView />);

    await waitFor(() => {
      const saved = JSON.parse(localStorage.getItem(QUEUE_KEY) || '[]');
      expect(saved).toHaveLength(1);
      expect(saved[0].currentQueueIndex).toBe(1);
      expect(saved[0].currentTrackId).toBe('a');
    });
  });
});
