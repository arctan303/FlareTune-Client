import { describe, expect, it } from 'vitest';
import {
  buildLyricsSyncPayload,
  computeInterludeDotFills,
  computeLyricsFrame,
  easeInterludeDotFill,
  getInterludeDotSeekTargets,
  hasReliableWordSync,
} from './lyricsEngine';
import type { LyricsResponse, UnifiedTrack } from '../types/ipc';

const MOCK_TRACK: UnifiedTrack = {
  id: 'track-1',
  mediaType: 'audio',
  source: 'r2',
  recordingVersion: '1',
  title: '青花瓷',
  artist: '周杰伦',
  album: '我很忙',
  artistId: null,
  albumId: null,
  trackNumber: 1,
  discNumber: 1,
  duration: 240,
  fileSize: null,
  trackGainDb: null,
  trackPeak: null,
  updatedAt: null,
  language: 'zh',
  coverUrl: null,
  mediaUrl: '',
  capabilities: { stream: true, seek: true, cacheable: true, offline: false },
  availability: { status: 'available', reason: null },
};

function makeLyrics(overrides: Partial<LyricsResponse>): LyricsResponse {
  return {
    version: 2,
    status: 'ready',
    source: 'kugou',
    format: 'lrc',
    syncMode: 'line',
    lines: [],
    translation: { supported: false, state: 'unavailable' },
    ...overrides,
  };
}

describe('lyricsEngine', () => {
  it('strictly rejects word sync for line-synced lyrics even if stray words exist', () => {
    const lyrics = makeLyrics({
      syncMode: 'line',
      lines: [
        {
          time: 10,
          endTime: 15,
          text: '素胚勾勒出青花',
          words: [
            { text: '素胚', startTime: 10, endTime: 12 },
            { text: '勾勒出青花', startTime: 12, endTime: 15 },
          ],
        },
      ],
    });

    expect(hasReliableWordSync('line', lyrics.lines[0])).toBe(false);
    const frame = computeLyricsFrame(lyrics, 11);
    expect(frame.lineIndex).toBe(0);
    expect(frame.words).toBeUndefined();
    expect(frame.activeWordIndex).toBe(-1);
  });

  it('enables word sync only when syncMode is word and word timing matches text', () => {
    const lyrics = makeLyrics({
      syncMode: 'word',
      format: 'krc',
      lines: [
        {
          time: 10,
          endTime: 14,
          text: '素胚勾勒',
          words: [
            { text: '素胚', startTime: 10, endTime: 12 },
            { text: '勾勒', startTime: 12, endTime: 14 },
          ],
        },
      ],
    });

    expect(hasReliableWordSync('word', lyrics.lines[0])).toBe(true);
    const frame = computeLyricsFrame(lyrics, 13);
    expect(frame.words).toHaveLength(2);
    expect(frame.activeWordIndex).toBe(1);
    expect(frame.wordProgress).toBeCloseTo(0.5, 2);
  });

  it('auto-detects intro and between-lines interludes aligned with Web/Android', () => {
    const lyrics = makeLyrics({
      syncMode: 'line',
      lines: [
        { time: 14, text: '第一句歌词' },
        { time: 30, text: '第二句歌词' },
      ],
    });

    // Intro: 0 .. (14 - 2.0) = 12.0s
    const introFrame = computeLyricsFrame(lyrics, 5);
    expect(introFrame.lineIndex).toBe(-1);
    expect(introFrame.isInterlude).toBe(true);
    expect(introFrame.interludeKind).toBe('intro');
    expect(introFrame.interludeStartSec).toBe(0);
    expect(introFrame.interludeEndSec).toBe(12);
    expect(introFrame.nextText).toBe('第一句歌词');
    expect(introFrame.nextNextText).toBe('第二句歌词');

    // Past intro prepare lead (12..14s): interlude ended before line 0 starts
    const prepareFrame = computeLyricsFrame(lyrics, 13);
    expect(prepareFrame.isInterlude).toBe(false);

    // Between lines: 14 -> 30 (gap 16s >= 7.5s), active interlude between sing end and 28.4s
    const betweenFrame = computeLyricsFrame(lyrics, 24);
    expect(betweenFrame.lineIndex).toBe(0);
    expect(betweenFrame.isInterlude).toBe(true);
    expect(betweenFrame.interludeKind).toBe('between-lines');
    expect(betweenFrame.interludeEndSec).toBeCloseTo(28.4, 2);
  });

  it('completes dot 3 early by STAGE_3_LEAD_SECONDS and computes seek targets', () => {
    const win = {
      kind: 'between-lines' as const,
      basis: 'exact' as const,
      startSec: 10,
      endSec: 20,
      durationSec: 10,
    };

    // Dot 3 finishes at 10 + 10 * (1 - 0.6/10) = 19.4s
    const fillsAtFinish = computeInterludeDotFills(19.4, win);
    expect(fillsAtFinish).toEqual([1, 1, 1]);

    const fillsMid = computeInterludeDotFills(15, win);
    expect(fillsMid[0]).toBe(1);
    expect(fillsMid[1]).toBeCloseTo(0.5, 2);
    expect(fillsMid[2]).toBe(0);

    expect(easeInterludeDotFill(0)).toBe(0);
    expect(easeInterludeDotFill(1)).toBe(1);
    expect(easeInterludeDotFill(0.5)).toBeGreaterThan(0.5);

    const targets = getInterludeDotSeekTargets(win);
    expect(targets).not.toBeNull();
    expect(targets![0]).toBeGreaterThan(13.3);
    expect(targets![1]).toBeGreaterThan(16.6);
    expect(targets![2]).toBeGreaterThan(19.4);
  });

  it('respects showLyricInterludes=false when building desktop lyrics sync payload', () => {
    const lyrics = makeLyrics({
      syncMode: 'line',
      lines: [
        { time: 14, text: '第一句歌词' },
        { time: 30, text: '第二句歌词' },
      ],
    });

    const enabled = buildLyricsSyncPayload(MOCK_TRACK, lyrics, true, 5, true, {
      showLyricInterludes: true,
    });
    expect(enabled.isInterlude).toBe(true);
    expect(enabled.nextText).toBe('第一句歌词');
    expect(enabled.nextNextText).toBe('第二句歌词');

    const disabled = buildLyricsSyncPayload(MOCK_TRACK, lyrics, true, 5, true, {
      showLyricInterludes: false,
    });
    expect(disabled.isInterlude).toBe(false);
    expect(disabled.interludeStartSec).toBeNull();
    expect(disabled.interludeEndSec).toBeNull();
  });
});
