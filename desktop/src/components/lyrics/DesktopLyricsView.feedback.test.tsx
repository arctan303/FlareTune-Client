// @vitest-environment jsdom
import { act, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { LyricsSyncEvent } from '../../types/ipc';
import { useLyricsSettingsStore } from '../../stores/lyricsSettingsStore';
import { useToastStore } from '../../stores/toastStore';

let syncListener: ((payload: LyricsSyncEvent) => void) | null = null;
const requestLyricsSync = vi.fn(async () => undefined);
const lyricsWindowSetClickThrough = vi.fn(async (_params: { enabled: boolean }) => ({
  visible: true,
  clickThrough: false,
}));

vi.mock('../../lib/ipc', () => ({
  emitMediaKeyAction: async () => undefined,
  isTauriRuntime: () => false,
  listenLyricsSync: async (cb: (payload: LyricsSyncEvent) => void) => {
    syncListener = cb;
    return () => {
      syncListener = null;
    };
  },
  listenLyricsUnlockHover: async () => () => {},
  listenLyricsWindowState: async () => () => {},
  lyricsWindowGetState: async () => ({ visible: true, clickThrough: false }),
  lyricsWindowSetClickThrough: (params: { enabled: boolean }) =>
    lyricsWindowSetClickThrough(params),
  lyricsWindowToggle: async () => undefined,
  openMainLyricsSettings: async () => undefined,
  requestLyricsSync: () => requestLyricsSync(),
  windowStartDragging: async () => undefined,
  windowStartResizeDragging: async () => undefined,
}));

import { DesktopLyricsView } from './DesktopLyricsView';

function makeSyncEvent(overrides: Partial<LyricsSyncEvent> = {}): LyricsSyncEvent {
  return {
    trackId: 'track-1',
    title: '青花瓷',
    artist: '周杰伦',
    isPlaying: false,
    syncMode: 'none',
    lineIndex: -1,
    text: '',
    translation: null,
    nextText: null,
    nextNextText: null,
    lineProgress: 0,
    activeWordIndex: -1,
    wordProgress: 0,
    isInterlude: false,
    interludeKind: null,
    interludeProgress: 0,
    positionSec: 0,
    timestampMs: Date.now(),
    lineStartSec: null,
    lineEndSec: null,
    interludeStartSec: null,
    interludeEndSec: null,
    lyricsStatus: 'error',
    ...overrides,
  };
}

async function flushPromises() {
  await act(async () => {
    await Promise.resolve();
    await Promise.resolve();
    await Promise.resolve();
  });
}

describe('DesktopLyricsView failure feedback', () => {
  beforeEach(() => {
    syncListener = null;
    requestLyricsSync.mockClear();
    lyricsWindowSetClickThrough.mockReset();
    lyricsWindowSetClickThrough.mockResolvedValue({ visible: true, clickThrough: false });
    useLyricsSettingsStore.getState().resetDefaults();
    useLyricsSettingsStore.getState().setLayout('double');
    useLyricsSettingsStore.getState().setShowTranslation(false);
    useToastStore.getState().clear();
  });

  afterEach(() => {
    vi.clearAllMocks();
  });

  it('shows a retry button when lyrics fail to load and asks main to re-sync on click', async () => {
    render(<DesktopLyricsView />);
    await flushPromises();

    act(() => {
      syncListener?.(makeSyncEvent({ lyricsStatus: 'error' }));
    });

    expect(screen.getAllByText('歌词加载失败').length).toBeGreaterThan(0);
    const retry = screen.getByRole('button', { name: '重试加载歌词' });

    requestLyricsSync.mockClear();
    await act(async () => {
      fireEvent.click(retry);
      await Promise.resolve();
    });

    expect(requestLyricsSync).toHaveBeenCalledTimes(1);
  });

  it('does not show the retry button when lyrics are ready', async () => {
    render(<DesktopLyricsView />);
    await flushPromises();

    act(() => {
      syncListener?.(
        makeSyncEvent({
          syncMode: 'line',
          lineIndex: 0,
          text: '素胚勾勒出青花笔锋浓转淡',
          nextText: '瓶身描绘的牡丹一如你初妆',
          lyricsStatus: 'ready',
        })
      );
    });

    expect(screen.queryByRole('button', { name: '重试加载歌词' })).toBeNull();
  });

  it('rolls back the lock toggle and reports an error toast when click-through fails', async () => {
    lyricsWindowSetClickThrough.mockRejectedValueOnce(new Error('系统拒绝了穿透设置'));

    render(<DesktopLyricsView />);
    await flushPromises();

    const lockButton = screen.getByRole('button', { name: '锁定鼠标穿透' });
    await act(async () => {
      fireEvent.click(lockButton);
      await Promise.resolve();
      await Promise.resolve();
    });

    // Locked UI (unlock capsule) must not appear; original toolbar stays in place.
    expect(screen.queryByText('解锁歌词')).toBeNull();
    expect(screen.getByRole('button', { name: '锁定鼠标穿透' })).toBeInTheDocument();

    const toasts = useToastStore.getState().toasts;
    expect(toasts).toHaveLength(1);
    expect(toasts[0].kind).toBe('error');
    expect(toasts[0].messageKey).toBe('开启鼠标穿透失败');
    expect(toasts[0].message).toBe('开启鼠标穿透失败');
  });
});
