// @vitest-environment jsdom
import { act, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { LyricsSyncEvent } from '../../types/ipc';
import { useLyricsSettingsStore } from '../../stores/lyricsSettingsStore';

let syncListener: ((payload: LyricsSyncEvent) => void) | null = null;
let textHoverListener: ((payload: { hovered: boolean }) => void) | null = null;
const setHitRectsMock = vi.fn(async () => undefined);

vi.mock('../../lib/ipc', () => ({
  emitMediaKeyAction: async () => undefined,
  isTauriRuntime: () => false,
  listenLyricsSync: async (cb: (payload: LyricsSyncEvent) => void) => {
    syncListener = cb;
    return () => {
      syncListener = null;
    };
  },
  listenLyricsTextHover: async (cb: (payload: { hovered: boolean }) => void) => {
    textHoverListener = cb;
    return () => {
      textHoverListener = null;
    };
  },
  listenLyricsUnlockHover: async () => () => {},
  listenLyricsWindowState: async () => () => {},
  lyricsWindowGetState: async () => ({ visible: true, clickThrough: false }),
  lyricsWindowSetClickThrough: async () => undefined,
  lyricsWindowSetHitRects: (...args: unknown[]) => setHitRectsMock(...(args as [])),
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
    textHoverListener = null;
    setHitRectsMock.mockClear();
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

  it('shows single-layer hover mask with direct drag and flat toolbar (no pill mask or drag handle)', async () => {
    const { container } = render(<DesktopLyricsView />);
    await act(async () => {
      await Promise.resolve();
    });

    act(() => {
      syncListener?.(makeSyncEvent());
    });

    const main = container.querySelector('main') as HTMLElement;
    expect(main).toBeTruthy();
    expect(main.className).toContain('bg-transparent');
    expect(main.className).toContain('border-transparent');
    expect(main.className).not.toContain('backdrop-blur-md');

    act(() => {
      textHoverListener?.({ hovered: true });
    });

    expect(main.className).toContain('bg-zinc-950/60');
    expect(main.className).toContain('border-white/15');
    expect(main.className).toContain('cursor-move');
    expect(main.className).not.toContain('backdrop-blur-md');
    expect(container.querySelector('[title="拖动歌词窗口"]')).toBeNull();
    expect(container.querySelector('.rounded-full.bg-zinc-900\\/90')).toBeNull();
    expect(screen.getByRole('button', { name: '上一首' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '关闭桌面歌词' })).toBeInTheDocument();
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

  it('expands single-layer mask exclusively on lyrics://text-hover and never flickers off on click, blur, or DOM mouseleave', async () => {
    vi.useFakeTimers();
    try {
      const { container } = render(<DesktopLyricsView />);
      await act(async () => {
        await Promise.resolve();
      });

      act(() => {
        syncListener?.(makeSyncEvent());
      });

      const main = container.querySelector('main') as HTMLElement;
      expect(main.className).toContain('bg-transparent');
      expect(setHitRectsMock).toHaveBeenCalled();

      act(() => {
        textHoverListener?.({ hovered: true });
      });
      expect(main.className).toContain('bg-zinc-950/60');

      // Clicking, dragging, window blur, and DOM mouseleave must NOT collapse the mask
      fireEvent.mouseDown(main, { button: 0 });
      fireEvent.blur(window);
      fireEvent.mouseLeave(document);
      fireEvent.mouseLeave(main);

      act(() => {
        vi.advanceTimersByTime(1000);
      });

      expect(main.className).toContain('bg-zinc-950/60');
      expect(main.className).not.toContain('bg-transparent');

      // Only Rust emitting hovered: false collapses the mask
      act(() => {
        textHoverListener?.({ hovered: false });
      });
      expect(main.className).toContain('bg-transparent');
    } finally {
      vi.useRealTimers();
    }
  });

  it('uses Range.getClientRects() with tight 4px pad for lyric text and uses 8px edge / 14px corner resize handles', async () => {
    const origCreateRange = document.createRange;
    const mockRect = {
      left: 100,
      top: 50,
      right: 260,
      bottom: 84,
      width: 160,
      height: 34,
      x: 100,
      y: 50,
      toJSON: () => ({}),
    } as DOMRect;
    const selectNodeContents = vi.fn();
    const getClientRects = vi.fn(() => [mockRect] as unknown as DOMRectList);
    const detach = vi.fn();

    document.createRange = vi.fn(() => ({
      selectNodeContents,
      getClientRects,
      detach,
    })) as unknown as typeof document.createRange;

    try {
      const { container } = render(<DesktopLyricsView />);
      await act(async () => {
        await Promise.resolve();
      });

      act(() => {
        syncListener?.(makeSyncEvent({ syncMode: 'line', text: '素胚勾勒出青花', nextText: null }));
      });

      expect(getClientRects).toHaveBeenCalled();
      const calls = setHitRectsMock.mock.calls as unknown[][];
      const lastCall = (calls[calls.length - 1]?.[0] ?? []) as Array<{
        x: number;
        y: number;
        width: number;
        height: number;
      }>;
      expect(lastCall.length).toBeGreaterThan(0);
      // 100 - 4 = 96, 50 - 4 = 46, (260 + 4) - 96 = 168, (84 + 4) - 46 = 42
      expect(lastCall).toContainEqual({ x: 96, y: 46, width: 168, height: 42 });

      // Edge resize handles are 8px (h-2/w-2) and corner handles are 14px (h-3.5 w-3.5)
      const handles = Array.from(container.querySelectorAll('[data-no-drag="true"]'));
      expect(handles.some((el) => el.className.includes('h-2') && el.className.includes('cursor-ns-resize'))).toBe(true);
      expect(handles.some((el) => el.className.includes('w-2') && el.className.includes('cursor-ew-resize'))).toBe(true);
      expect(handles.some((el) => el.className.includes('h-3.5') && el.className.includes('w-3.5'))).toBe(true);
    } finally {
      document.createRange = origCreateRange;
    }
  });
});
