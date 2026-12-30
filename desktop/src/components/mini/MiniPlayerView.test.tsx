// @vitest-environment jsdom
import { act, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { SEEK_STEP_SECONDS } from '../../core/shortcuts';
import type { AudioStateEvent, UnifiedTrack } from '../../types/ipc';

const audioSeek = vi.fn(async () => undefined);
const audioSetVolume = vi.fn(async () => undefined);
const emitMediaKeyAction = vi.fn(async () => undefined);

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
  audioGetState: async () => INITIAL_AUDIO_STATE,
  audioSeek: (...args: unknown[]) => audioSeek(...(args as [])),
  audioSetVolume: (...args: unknown[]) => audioSetVolume(...(args as [])),
  emitMediaKeyAction: (...args: unknown[]) => emitMediaKeyAction(...(args as [])),
  listenAudioState: async () => () => {},
  listenLyricsSync: async () => () => {},
  listenMiniWindowState: async () => () => {},
  lyricsWindowToggle: async () => undefined,
  miniWindowGetState: async () => ({ visible: true, expanded: false }),
  miniWindowSetExpanded: async () => undefined,
  miniWindowToggle: async () => undefined,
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
    audioSeek.mockClear();
    audioSetVolume.mockClear();
    emitMediaKeyAction.mockClear();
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
});
