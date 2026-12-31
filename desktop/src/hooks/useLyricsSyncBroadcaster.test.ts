// @vitest-environment jsdom
import { act, renderHook } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { LyricsSyncRequestPayload } from '../lib/ipc';
import type { UnifiedTrack } from '../types/ipc';

const ipcMock = vi.hoisted(() => ({
  requestHandler: null as ((payload: LyricsSyncRequestPayload) => void) | null,
  lyricsEmitSync: vi.fn(async (_payload: unknown) => undefined),
  miniEmitLyricsSync: vi.fn(async (_payload: unknown) => undefined),
}));

vi.mock('../lib/ipc', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../lib/ipc')>();
  return {
    ...actual,
    listenLyricsSyncRequest: vi.fn(async (handler: (payload: LyricsSyncRequestPayload) => void) => {
      ipcMock.requestHandler = handler;
      return () => {
        ipcMock.requestHandler = null;
      };
    }),
    lyricsEmitSync: ipcMock.lyricsEmitSync,
    miniEmitLyricsSync: ipcMock.miniEmitLyricsSync,
  };
});

import { useLyricsSyncBroadcaster } from './useLyricsSyncBroadcaster';
import { usePlayerStore } from '../stores/playerStore';

function makeTrack(id: string): UnifiedTrack {
  return { id, title: `Song ${id}`, artist: 'Artist' } as unknown as UnifiedTrack;
}

async function flushPromises() {
  await act(async () => {
    await Promise.resolve();
    await Promise.resolve();
    await Promise.resolve();
  });
}

describe('useLyricsSyncBroadcaster sync requests', () => {
  beforeEach(() => {
    ipcMock.requestHandler = null;
    ipcMock.lyricsEmitSync.mockClear();
    ipcMock.miniEmitLyricsSync.mockClear();
    usePlayerStore.setState({
      track: makeTrack('t1'),
      status: 'paused',
      lyricsWindowVisible: true,
      miniWindowVisible: false,
      lyrics: null,
      lyricsLoading: false,
      lyricsError: null,
    });
  });

  it('only pushes cached state for a plain sync request', async () => {
    const loadSpy = vi.fn(async () => undefined);
    usePlayerStore.setState({ loadLyricsForTrack: loadSpy });

    renderHook(() => useLyricsSyncBroadcaster());
    await flushPromises();
    ipcMock.lyricsEmitSync.mockClear();

    act(() => {
      ipcMock.requestHandler?.({});
      ipcMock.requestHandler?.({ forceReload: false });
    });

    expect(loadSpy).not.toHaveBeenCalled();
    expect(ipcMock.lyricsEmitSync).toHaveBeenCalledTimes(2);
  });

  it('force-reloads lyrics for the latest current track and pushes the result', async () => {
    const loadSpy = vi.fn(async () => {
      usePlayerStore.setState({ lyricsLoading: false });
    });
    usePlayerStore.setState({ loadLyricsForTrack: loadSpy });

    renderHook(() => useLyricsSyncBroadcaster());
    await flushPromises();

    act(() => {
      ipcMock.requestHandler?.({ forceReload: true });
    });
    expect(loadSpy).toHaveBeenCalledWith('t1', true);

    // Switch tracks mid-session: the long-lived listener must not use a stale trackId.
    act(() => {
      usePlayerStore.setState({ track: makeTrack('t2') });
    });
    await flushPromises();

    act(() => {
      ipcMock.requestHandler?.({ forceReload: true });
    });
    expect(loadSpy).toHaveBeenLastCalledWith('t2', true);
    expect(loadSpy).toHaveBeenCalledTimes(2);
    await flushPromises();
    expect(ipcMock.lyricsEmitSync).toHaveBeenCalled();
  });

  it('falls back to pushing state on forceReload when there is no current track', async () => {
    const loadSpy = vi.fn(async () => undefined);
    usePlayerStore.setState({ loadLyricsForTrack: loadSpy, track: null });

    renderHook(() => useLyricsSyncBroadcaster());
    await flushPromises();
    ipcMock.lyricsEmitSync.mockClear();

    act(() => {
      ipcMock.requestHandler?.({ forceReload: true });
    });

    expect(loadSpy).not.toHaveBeenCalled();
    expect(ipcMock.lyricsEmitSync).toHaveBeenCalledTimes(1);
  });
});
