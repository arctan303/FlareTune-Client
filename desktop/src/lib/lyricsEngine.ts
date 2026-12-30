import type { LyricLine, LyricWord, LyricsResponse, LyricsSyncEvent, UnifiedTrack } from '../types/ipc';

export interface LyricsFrame {
  lineIndex: number;
  lineProgress: number;
  activeWordIndex: number;
  wordProgress: number;
  isInterlude: boolean;
  interludeProgress: number;
  activeLine: LyricLine | null;
  translation: string | null;
  nextText: string | null;
  words?: LyricWord[];
  effectiveTimeSec: number;
  lineStartSec: number | null;
  lineEndSec: number | null;
  interludeStartSec: number | null;
  interludeEndSec: number | null;
}

export function getLineTranslation(lyrics: LyricsResponse | null, index: number): string | null {
  if (!lyrics || index < 0 || index >= lyrics.lines.length) return null;
  const aligned = lyrics.translation?.lines?.[index];
  if (aligned && aligned.trim().length > 0) {
    return aligned.trim();
  }
  const inline = lyrics.lines[index]?.tlyric;
  if (inline && inline.trim().length > 0) {
    return inline.trim();
  }
  return null;
}

function clamp01(value: number): number {
  if (!Number.isFinite(value)) return 0;
  return Math.max(0, Math.min(1, value));
}

/**
 * Build a clean feathered word-by-word highlight gradient.
 * Strictly solid-dim at pct <= 0 (no 10% left-edge white ghost stripe on unplayed words)
 * and solid-bright at pct >= 100.
 */
export function buildWordSweepGradient(pct: number, dimAlpha = 0.34, feather = 10): string {
  if (pct <= 0) {
    return `linear-gradient(90deg, rgba(255,255,255,${dimAlpha}) 0%, rgba(255,255,255,${dimAlpha}) 100%)`;
  }
  if (pct >= 100) {
    return 'linear-gradient(90deg, rgba(255,255,255,0.98) 0%, rgba(255,255,255,0.98) 100%)';
  }
  const half = feather * 0.5;
  const start = Math.max(0, Math.round(pct - half));
  const end = Math.min(100, Math.round(pct + half));
  return `linear-gradient(90deg, rgba(255,255,255,0.98) ${start}%, rgba(255,255,255,${dimAlpha}) ${end}%)`;
}

/**
 * Compute active lyric line, syllable word progress, and interlude indicator progress
 * for a given playback time (in seconds).
 */
export function computeLyricsFrame(lyrics: LyricsResponse | null, timeSec: number): LyricsFrame {
  if (!lyrics || lyrics.status !== 'ready' || lyrics.lines.length === 0) {
    return {
      lineIndex: -1,
      lineProgress: 0,
      activeWordIndex: -1,
      wordProgress: 0,
      isInterlude: false,
      interludeProgress: 0,
      activeLine: null,
      translation: null,
      nextText: null,
      effectiveTimeSec: timeSec,
      lineStartSec: null,
      lineEndSec: null,
      interludeStartSec: null,
      interludeEndSec: null,
    };
  }

  const offsetSec = (lyrics.offsetMs ?? 0) / 1000;
  const t = timeSec + offsetSec;

  // Check active interlude first
  let isInterlude = false;
  let interludeProgress = 0;
  let interludeStartSec: number | null = null;
  let interludeEndSec: number | null = null;
  if (lyrics.interludes && lyrics.interludes.length > 0) {
    for (const interlude of lyrics.interludes) {
      if (t >= interlude.time && t < interlude.endTime && interlude.endTime > interlude.time) {
        isInterlude = true;
        interludeStartSec = interlude.time;
        interludeEndSec = interlude.endTime;
        interludeProgress = clamp01((t - interlude.time) / (interlude.endTime - interlude.time));
        break;
      }
    }
  }

  if (lyrics.syncMode === 'none') {
    return {
      lineIndex: -1,
      lineProgress: 0,
      activeWordIndex: -1,
      wordProgress: 0,
      isInterlude,
      interludeProgress,
      activeLine: null,
      translation: null,
      nextText: lyrics.lines[0]?.text ?? null,
      effectiveTimeSec: t,
      lineStartSec: null,
      lineEndSec: null,
      interludeStartSec,
      interludeEndSec,
    };
  }

  // Binary / linear search for the latest line with time <= t
  const lines = lyrics.lines;
  let lineIndex = -1;
  for (let i = 0; i < lines.length; i++) {
    const lineTime = lines[i].time;
    if (lineTime != null && lineTime <= t) {
      lineIndex = i;
    } else if (lineTime != null && lineTime > t) {
      break;
    }
  }

  const activeLine = lineIndex >= 0 ? lines[lineIndex] : null;
  const nextLine = lineIndex + 1 < lines.length ? lines[lineIndex + 1] : null;

  let lineProgress = 0;
  let activeWordIndex = -1;
  let wordProgress = 0;
  let lineStartSec: number | null = null;
  let lineEndSec: number | null = null;

  if (activeLine && activeLine.time != null) {
    const lineStart = activeLine.time;
    const lineEnd =
      activeLine.endTime != null && activeLine.endTime > lineStart
        ? activeLine.endTime
        : nextLine?.time != null && nextLine.time > lineStart
          ? nextLine.time
          : lineStart + 5;
    lineStartSec = lineStart;
    lineEndSec = lineEnd;
    lineProgress = clamp01((t - lineStart) / Math.max(0.05, lineEnd - lineStart));

    if (activeLine.words && activeLine.words.length > 0) {
      for (let w = 0; w < activeLine.words.length; w++) {
        const word = activeLine.words[w];
        if (t >= word.startTime && t <= word.endTime) {
          activeWordIndex = w;
          wordProgress = clamp01((t - word.startTime) / Math.max(0.02, word.endTime - word.startTime));
          break;
        }
        if (t > word.endTime) {
          activeWordIndex = w;
          wordProgress = 1;
        }
      }
    }
  }

  return {
    lineIndex,
    lineProgress,
    activeWordIndex,
    wordProgress,
    isInterlude,
    interludeProgress,
    activeLine,
    translation: lineIndex >= 0 ? getLineTranslation(lyrics, lineIndex) : null,
    nextText: nextLine?.text ?? null,
    words: activeLine?.words,
    effectiveTimeSec: t,
    lineStartSec,
    lineEndSec,
    interludeStartSec,
    interludeEndSec,
  };
}

export function buildLyricsSyncPayload(
  track: UnifiedTrack | null,
  lyrics: LyricsResponse | null,
  isPlaying: boolean,
  timeSec: number,
  showTranslation: boolean,
  opts?: { lyricsLoading?: boolean; lyricsError?: boolean }
): LyricsSyncEvent {
  const frame = computeLyricsFrame(lyrics, timeSec);
  const lyricsStatus: LyricsSyncEvent['lyricsStatus'] = !track
    ? undefined
    : opts?.lyricsLoading
      ? 'loading'
      : opts?.lyricsError
        ? 'error'
        : lyrics?.status ?? 'not_found';
  return {
    trackId: track?.id ?? null,
    title: track?.displayTitle || track?.title || 'FlareTune',
    artist: track?.artist || '',
    isPlaying,
    syncMode: lyrics?.syncMode ?? 'none',
    lineIndex: frame.lineIndex,
    text: frame.activeLine?.text ?? (track ? `${track.displayTitle || track.title} — ${track.artist}` : ''),
    translation: showTranslation ? frame.translation : null,
    nextText: frame.nextText,
    lineProgress: frame.lineProgress,
    activeWordIndex: frame.activeWordIndex,
    wordProgress: frame.wordProgress,
    words: frame.words,
    isInterlude: frame.isInterlude,
    interludeProgress: frame.interludeProgress,
    positionSec: frame.effectiveTimeSec,
    timestampMs: Date.now(),
    lineStartSec: frame.lineStartSec,
    lineEndSec: frame.lineEndSec,
    interludeStartSec: frame.interludeStartSec,
    interludeEndSec: frame.interludeEndSec,
    lyricsStatus,
    lyricsReason: lyrics?.reason ?? null,
  };
}
