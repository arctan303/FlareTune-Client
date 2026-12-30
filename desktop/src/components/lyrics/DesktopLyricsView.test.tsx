// @vitest-environment jsdom
import { act, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { LyricsSyncEvent } from '../../types/ipc';
import { useLyricsSettingsStore } from '../../stores/lyricsSettingsStore';

let syncListener: ((payload: LyricsSyncEvent) => void) | null = null;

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
  lyricsWindowSetClickThrough: async () => undefined,
  lyricsWindowToggle: async () => undefined,
  openMainLyricsSettings: async () => undefined,
  requestLyricsSync: async () => undefined,
  retryLyricsSync: async () => false,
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
    syncMode: 'line',
    lineIndex: 0,
    text: '素胚勾勒出青花笔锋浓转淡',
    translation: null,
    nextText: '瓶身描绘的牡丹一如你初妆',
    nextNextText: '冉冉檀香透过窗心事我了然',
    lineProgress: 0.45,
    activeWordIndex: -1,
    wordProgress: 0,
    isInterlude: false,
    interludeKind: null,
    interludeProgress: 0,
    positionSec: 12,
    timestampMs: Date.now(),
    lineStartSec: 10,
    lineEndSec: 15,
    interludeStartSec: null,
    interludeEndSec: null,
    lyricsStatus: 'ready',
    ...overrides,
  };
}

describe('DesktopLyricsView', () => {
  beforeEach(() => {
    syncListener = null;
    useLyricsSettingsStore.getState().resetDefaults();
    useLyricsSettingsStore.getState().setLayout('double');
    useLyricsSettingsStore.getState().setShowTranslation(false);
    useLyricsSettingsStore.getState().setFontSize(30);
  });

  afterEach(() => {
    vi.clearAllMocks();
  });

  it('never applies clip-path word sweep to line-synced lyrics', async () => {
    const { container } = render(<DesktopLyricsView />);
    await act(async () => {
      await Promise.resolve();
    });

    act(() => {
      syncListener?.(makeSyncEvent({ syncMode: 'line', lineProgress: 0.5 }));
    });

    const rows = container.querySelectorAll('[data-lyric-render-mode]');
    expect(rows).toHaveLength(2);
    expect(rows[0].getAttribute('data-lyric-render-mode')).toBe('line-active');
    expect(rows[1].getAttribute('data-lyric-render-mode')).toBe('line-inactive');

    // No clipPath anywhere in DOM for line-synced lyrics
    const spans = Array.from(container.querySelectorAll('span'));
    for (const span of spans) {
      expect(span.style.clipPath).toBe('');
    }

    // Both double-line rows use equal fontSize (Kugou classic style)
    const fontSizedRows = Array.from(rows).map(
      (r) => (r.querySelector('[style*="font-size"]') as HTMLElement | null)?.style.fontSize
    );
    expect(fontSizedRows).toEqual(['30px', '30px']);
  });

  it('applies per-word karaoke sweep only for word-synced lyrics', async () => {
    const { container } = render(<DesktopLyricsView />);
    await act(async () => {
      await Promise.resolve();
    });

    act(() => {
      syncListener?.(
        makeSyncEvent({
          syncMode: 'word',
          text: '素胚勾勒',
          positionSec: 11,
          words: [
            { text: '素胚', startTime: 10, endTime: 12 },
            { text: '勾勒', startTime: 12, endTime: 14 },
          ],
        })
      );
    });

    const rows = container.querySelectorAll('[data-lyric-render-mode]');
    expect(rows[0].getAttribute('data-lyric-render-mode')).toBe('word');
  });

  it('keeps both lyric rows intact during interlude and shows countdown on its own dedicated row', async () => {
    render(<DesktopLyricsView />);
    await act(async () => {
      await Promise.resolve();
    });

    act(() => {
      syncListener?.(
        makeSyncEvent({
          lineIndex: 0,
          isInterlude: true,
          interludeKind: 'between-lines',
          interludeStartSec: 15,
          interludeEndSec: 25,
          positionSec: 17,
        })
      );
    });

    // Both lyric lines remain visible (NOT replaced by interlude indicator!)
    expect(screen.getAllByText('素胚勾勒出青花笔锋浓转淡').length).toBeGreaterThan(0);
    expect(screen.getAllByText('瓶身描绘的牡丹一如你初妆').length).toBeGreaterThan(0);

    const countdown = screen.getByTestId('desktop-interlude-countdown');
    expect(countdown.getAttribute('aria-hidden')).toBe('false');

    // When interlude is disabled / off, countdown hides while lyrics stay
    act(() => {
      syncListener?.(makeSyncEvent({ lineIndex: 0, isInterlude: false }));
    });
    expect(countdown.getAttribute('aria-hidden')).toBe('true');
  });
});
