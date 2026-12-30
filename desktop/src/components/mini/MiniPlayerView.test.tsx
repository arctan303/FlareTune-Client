// @vitest-environment jsdom
import { act, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { SEEK_STEP_SECONDS } from '../../core/shortcuts';
import type { AudioStateEvent, UnifiedTrack } from '../../types/ipc';

const audioSeek = vi.fn(async () => undefined);
const audioSetVolume = vi.fn(async () => undefined);
const emitMediaKeyAction = vi.fn(async () => undefined);
const miniWindowSetExpanded = vi.fn(async () => undefined);
const miniWindowToggle = vi.fn(async () => undefined);
const audioGetStateMock = vi.fn(async () => INITIAL_AUDIO_STATE);
let lyricsSyncListener:
  | ((ev: {
      trackId?: string | null;
      title?: string;
      artist?: string;
      coverUrl?: string | null;
      durationSec?: number;
      positionSec?: number;
      text: string;
      isInterlude: boolean;
    }) => void)
  | null = null;

const INITIAL_AUDIO_STATE: AudioStateEvent = {
  status: 'paused',
  track: {
    id: 'track-1',
    mediaType: 'audio',
    source: 'local',
    recordingVersion: 'studio',
    title: '测试歌曲',
    artist: '测试歌手',
    album: '测试专辑',
    artistId: null,
    albumId: null,
    trackNumber: 1,
    discNumber: 1,
    duration: 300,
    fileSize: null,
    trackGainDb: null,
    trackPeak: null,
    updatedAt: null,
    language: null,
    coverUrl: null,
    mediaUrl: 'https://example.invalid/audio.mp3',
    capabilities: { stream: true, seek: true, cacheable: true, offline: false },
    availability: { status: 'available', reason: null },
  } satisfies UnifiedTrack,
  positionSec: 42.5,
  durationSec: 300,
  bufferedSec: 300,
  volume: 0.8,
  crossfadeMs: 0,
  replayGainEnabled: false,
  appliedGainDb: 0,
  quality: 'high',
  timestampMs: 0,
};

vi.mock('../../lib/ipc', () => ({
  apiListFavorites: async () => ({ playlist: { tracks: [] } }),
  apiToggleFavorite: async () => ({ playlist: { tracks: [] } }),
  audioGetState: () => audioGetStateMock(),
  audioSeek: (...args: unknown[]) => audioSeek(...(args as [])),
  audioSetVolume: (...args: unknown[]) => audioSetVolume(...(args as [])),
  emitMediaKeyAction: (...args: unknown[]) => emitMediaKeyAction(...(args as [])),
  listenAudioState: async () => () => {},
  listenLyricsSync: async (cb: typeof lyricsSyncListener) => {
    lyricsSyncListener = cb;
    return () => {
      lyricsSyncListener = null;
    };
  },
  listenMiniWindowState: async () => () => {},
  lyricsWindowToggle: async () => undefined,
  miniWindowGetState: async () => ({ visible: true, expanded: false }),
  miniWindowSetExpanded: (...args: unknown[]) => miniWindowSetExpanded(...(args as [])),
  miniWindowToggle: (...args: unknown[]) => miniWindowToggle(...(args as [])),
  requestLyricsSync: async () => undefined,
  windowStartDragging: async () => undefined,
}));

import { MiniPlayerView } from './MiniPlayerView';

async function flushPromises() {
  await act(async () => {
    await Promise.resolve();
    await Promise.resolve();
    await Promise.resolve();
  });
}

describe('MiniPlayerView progress slider keyboard access', () => {
  beforeEach(() => {
    audioGetStateMock.mockReset();
    audioGetStateMock.mockResolvedValue(INITIAL_AUDIO_STATE);
    audioSeek.mockClear();
    audioSetVolume.mockClear();
    emitMediaKeyAction.mockClear();
    miniWindowSetExpanded.mockClear();
    miniWindowToggle.mockClear();
    lyricsSyncListener = null;
  });

  afterEach(() => {
    vi.clearAllMocks();
  });

  it('exposes the progress bar as a keyboard-focusable slider with ARIA values', async () => {
    render(<MiniPlayerView />);
    await flushPromises();

    const slider = screen.getByRole('slider', { name: '播放进度' });
    expect(slider).toHaveAttribute('tabindex', '0');
    expect(slider).toHaveAttribute('aria-valuemin', '0');
    expect(slider).toHaveAttribute('aria-valuemax', '300');
    expect(slider).toHaveAttribute('aria-valuenow', '42');
    expect(slider).toHaveAttribute('aria-valuetext', '0:42 / 5:00');
  });

  it('seeks by ±SEEK_STEP_SECONDS with arrow keys and supports Home / End', async () => {
    render(<MiniPlayerView />);
    await flushPromises();

    const slider = screen.getByRole('slider', { name: '播放进度' });

    fireEvent.keyDown(slider, { key: 'ArrowRight' });
    expect(audioSeek).toHaveBeenLastCalledWith({ positionSec: 42.5 + SEEK_STEP_SECONDS });

    fireEvent.keyDown(slider, { key: 'ArrowLeft' });
    expect(audioSeek).toHaveBeenLastCalledWith({ positionSec: 42.5 });

    fireEvent.keyDown(slider, { key: 'End' });
    expect(audioSeek).toHaveBeenLastCalledWith({ positionSec: 300 });

    fireEvent.keyDown(slider, { key: 'Home' });
    expect(audioSeek).toHaveBeenLastCalledWith({ positionSec: 0 });
  });

  it('clamps keyboard seeks to the track bounds and ignores unrelated keys', async () => {
    render(<MiniPlayerView />);
    await flushPromises();

    const slider = screen.getByRole('slider', { name: '播放进度' });
    fireEvent.keyDown(slider, { key: 'Home' });
    audioSeek.mockClear();

    fireEvent.keyDown(slider, { key: 'ArrowLeft' });
    expect(audioSeek).toHaveBeenLastCalledWith({ positionSec: 0 });

    fireEvent.keyDown(slider, { key: 'End' });
    audioSeek.mockClear();
    fireEvent.keyDown(slider, { key: 'ArrowRight' });
    expect(audioSeek).toHaveBeenLastCalledWith({ positionSec: 300 });

    audioSeek.mockClear();
    fireEvent.keyDown(slider, { key: 'a' });
    expect(audioSeek).not.toHaveBeenCalled();
  });

  it('renders a cover fallback instead of a broken image when coverUrl is missing', async () => {
    const { container } = render(<MiniPlayerView />);
    await flushPromises();

    expect(container.querySelector('img')).toBeNull();
    expect(screen.getByText('测试歌曲')).toBeInTheDocument();
  });

  it('removes favorite and standalone expand buttons and toggles expansion via the cover button', async () => {
    render(<MiniPlayerView />);
    await flushPromises();

    expect(screen.queryByRole('button', { name: /收藏/ })).toBeNull();
    expect(screen.getByRole('button', { name: '还原主窗口' })).toBeInTheDocument();

    const expandButtons = screen.getAllByRole('button', { name: '展开迷你播放器' });
    expect(expandButtons).toHaveLength(1);
    const coverBtn = expandButtons[0];
    expect(coverBtn).toHaveAttribute('aria-expanded', 'false');

    fireEvent.click(coverBtn);
    await flushPromises();

    expect(miniWindowSetExpanded).toHaveBeenCalledWith({ expanded: true });
    expect(screen.getByRole('button', { name: '收起迷你播放器' })).toHaveAttribute(
      'aria-expanded',
      'true'
    );
    expect(screen.getByRole('button', { name: '还原主窗口' })).toBeInTheDocument();
  });

  it('uses the smart two-line layout when lyrics are available', async () => {
    render(<MiniPlayerView />);
    await flushPromises();

    expect(screen.getByText('测试歌曲')).toBeInTheDocument();
    expect(screen.getByText('测试歌手')).toBeInTheDocument();

    act(() => {
      lyricsSyncListener?.({ text: '这是一句歌词', isInterlude: false });
    });

    expect(screen.getByText('测试歌曲')).toBeInTheDocument();
    expect(screen.getByText('- 测试歌手')).toBeInTheDocument();
    expect(screen.getByText('这是一句歌词')).toBeInTheDocument();
  });

  it('shows cover and metadata from lyrics sync when Rust audio engine has no track loaded yet', async () => {
    audioGetStateMock.mockResolvedValue({
      ...INITIAL_AUDIO_STATE,
      status: 'idle',
      track: null,
      positionSec: 0,
      durationSec: 0,
    });

    const { container } = render(<MiniPlayerView />);
    await flushPromises();

    act(() => {
      lyricsSyncListener?.({
        trackId: 'restored-1',
        title: '冷启动恢复曲目',
        artist: '恢复歌手',
        coverUrl: 'https://example.invalid/cover.jpg',
        durationSec: 215,
        positionSec: 30,
        text: '',
        isInterlude: false,
      });
    });

    expect(screen.getByText('冷启动恢复曲目')).toBeInTheDocument();
    expect(screen.getByText('恢复歌手')).toBeInTheDocument();
    const img = container.querySelector('img');
    expect(img).not.toBeNull();
    expect(img).toHaveAttribute('src', 'https://example.invalid/cover.jpg');
  });

  it('clears synced fallback metadata when the queue is cleared', async () => {
    audioGetStateMock.mockResolvedValue({
      ...INITIAL_AUDIO_STATE,
      status: 'idle',
      track: null,
      positionSec: 0,
      durationSec: 0,
    });

    const { container } = render(<MiniPlayerView />);
    await flushPromises();

    act(() => {
      lyricsSyncListener?.({
        trackId: 'restored-1',
        title: '旧曲目',
        artist: '旧歌手',
        coverUrl: 'https://example.invalid/old.jpg',
        durationSec: 215,
        positionSec: 30,
        text: '',
        isInterlude: false,
      });
    });
    expect(screen.getByText('旧曲目')).toBeInTheDocument();

    act(() => {
      lyricsSyncListener?.({
        trackId: null,
        title: 'FlareTune',
        artist: '',
        coverUrl: null,
        durationSec: 0,
        positionSec: 0,
        text: '',
        isInterlude: false,
      });
    });

    expect(screen.getByText('FlareTune')).toBeInTheDocument();
    expect(screen.getByText('未在播放')).toBeInTheDocument();
    expect(container.querySelector('img')).toBeNull();
  });

  it('does not leak previous synced cover onto a loaded track without coverUrl', async () => {
    const { container } = render(<MiniPlayerView />);
    await flushPromises();

    act(() => {
      lyricsSyncListener?.({
        trackId: 'other-track',
        title: '有封面旧曲',
        artist: '旧歌手',
        coverUrl: 'https://example.invalid/other.jpg',
        durationSec: 200,
        positionSec: 12,
        text: '',
        isInterlude: false,
      });
    });

    expect(screen.getByText('测试歌曲')).toBeInTheDocument();
    expect(screen.getByText('测试歌手')).toBeInTheDocument();
    expect(container.querySelector('img')).toBeNull();
  });

  it('restores the main window on floating restore button click or non-button double-click', async () => {
    render(<MiniPlayerView />);
    await flushPromises();

    fireEvent.doubleClick(screen.getByText('测试歌曲'));
    expect(miniWindowToggle).toHaveBeenCalledWith({ visible: false, hideMain: false });

    miniWindowToggle.mockClear();
    fireEvent.click(screen.getByRole('button', { name: '还原主窗口' }));
    expect(miniWindowToggle).toHaveBeenCalledWith({ visible: false, hideMain: false });
  });
});
