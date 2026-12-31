import type {
  LyricInterlude,
  LyricLine,
  LyricSyncMode,
  LyricWord,
  LyricsResponse,
  LyricsSyncEvent,
  UnifiedTrack,
} from '../types/ipc';

export const INTERLUDE_CONFIG = {
  MIN_GAP_SECONDS: 7.5,
  MIN_ACTIVE_SECONDS: 3.2,
  INTRO_PREPARE_SECONDS: 2.0,
  BASE_CHAR_TIME: 0.28,
  LINE_TAIL_HOLD: 1.2,
  MIN_SING_DURATION: 2.5,
  RETURN_LEAD_TIME: 1.6,
  STAGE_3_LEAD_SECONDS: 0.6,
} as const;

export type InterludeKind = 'intro' | 'between-lines';
export type InterludeBasis = 'source' | 'exact' | 'estimate';

export interface InterludeWindow {
  kind: InterludeKind;
  basis: InterludeBasis;
  startSec: number;
  endSec: number;
  durationSec: number;
}

export interface LyricsFrame {
  lineIndex: number;
  lineProgress: number;
  activeWordIndex: number;
  wordProgress: number;
  isInterlude: boolean;
  interludeKind: InterludeKind | null;
  interludeProgress: number;
  interludeWindow: InterludeWindow | null;
  activeLine: LyricLine | null;
  translation: string | null;
  nextText: string | null;
  nextNextText: string | null;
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

function finiteNonNegative(value: number | null | undefined): number | null {
  return typeof value === 'number' && Number.isFinite(value) && value >= 0 ? value : null;
}

/**
 * Evaluate Android `InterludeDotFillEasing = CubicBezierEasing(0f, 0.5f, 1f, 0.6f)`.
 * Smoothly accelerates luminance at the start and settles softly into full brightness.
 */
export function easeInterludeDotFill(x: number): number {
  const t = clamp01(x);
  if (t <= 0) return 0;
  if (t >= 1) return 1;
  // Control points: P1=(0, 0.5), P2=(1, 0.6)
  // Solve B_x(u) = 3*(1-u)*u^2 + u^3 = t via Newton-Raphson
  let u = t;
  for (let i = 0; i < 5; i += 1) {
    const u2 = u * u;
    const inv = 1 - u;
    const bx = 3 * inv * u2 + u2 * u;
    const dbx = 6 * u * inv;
    if (Math.abs(dbx) < 1e-5) break;
    u = Math.max(0, Math.min(1, u - (bx - t) / dbx));
  }
  const inv = 1 - u;
  const u2 = u * u;
  return clamp01(3 * inv * inv * u * 0.5 + 3 * inv * u2 * 0.6 + u2 * u);
}

/**
 * Validate a line's word-timing axis and return its audible vocal bounds,
 * matching Android `ClassicInterlude.kt` and Web `lyricTimeline.js`.
 */
export function getReliableWordBounds(
  line: LyricLine | null | undefined
): { startSec: number; endSec: number } | null {
  const words = line?.words;
  if (!Array.isArray(words) || words.length === 0) return null;

  let prevStart = -Infinity;
  let vocalStart = Number.NaN;
  let vocalEnd = -Infinity;

  for (const word of words) {
    if (
      typeof word?.text !== 'string' ||
      word.text.length === 0 ||
      !Number.isFinite(word.startTime) ||
      !Number.isFinite(word.endTime) ||
      word.startTime < 0 ||
      word.endTime < word.startTime ||
      word.startTime < prevStart
    ) {
      return null;
    }
    prevStart = word.startTime;
    if (word.text.trim().length > 0) {
      if (Number.isNaN(vocalStart)) {
        vocalStart = word.startTime;
      }
      if (word.endTime > vocalEnd) {
        vocalEnd = word.endTime;
      }
    }
  }

  if (Number.isNaN(vocalStart) || vocalEnd === -Infinity) return null;
  return { startSec: vocalStart, endSec: vocalEnd };
}

/**
 * Strict gate for word-by-word karaoke rendering:
 * ONLY true when `syncMode === 'word'` and the line carries a valid word-timing axis
 * matching the line text. Line-synced (`'line'`) lyrics NEVER pass this gate.
 */
export function hasReliableWordSync(
  syncMode: LyricSyncMode | undefined,
  line: LyricLine | null | undefined
): boolean {
  if (syncMode !== 'word' || !line) return false;
  const words = line.words;
  if (!Array.isArray(words) || words.length === 0) return false;
  if (!getReliableWordBounds(line)) return false;
  const joined = words.map((w) => w.text).join('');
  return joined === line.text || joined.trim() === line.text.trim();
}

function firstVocalStart(line: LyricLine | null | undefined): number | null {
  return getReliableWordBounds(line)?.startSec ?? finiteNonNegative(line?.time);
}

function reliableLineEnd(line: LyricLine | null | undefined): number | null {
  const start = finiteNonNegative(line?.time);
  const end = finiteNonNegative(line?.endTime);
  return end !== null && (start === null || end >= start) ? end : null;
}

export function estimateLyricSingDuration(text: string, gapSec: number): number {
  const trimmed = typeof text === 'string' ? text.trim() : '';
  const charCount = [...trimmed].filter((ch) => !/\s/.test(ch)).length;
  const estimated = INTERLUDE_CONFIG.LINE_TAIL_HOLD + charCount * INTERLUDE_CONFIG.BASE_CHAR_TIME;
  const safeGap =
    Number.isFinite(gapSec) && gapSec > 0 ? gapSec : INTERLUDE_CONFIG.MIN_GAP_SECONDS;
  const maxAllowed = Math.max(INTERLUDE_CONFIG.MIN_SING_DURATION, safeGap * 0.55);
  return Math.min(Math.max(INTERLUDE_CONFIG.MIN_SING_DURATION, estimated), maxAllowed);
}

function resolveIntroWindow(firstLine: LyricLine, syncMode: LyricSyncMode): InterludeWindow | null {
  const wordStart = getReliableWordBounds(firstLine)?.startSec ?? null;
  if (syncMode === 'word' && wordStart === null) return null;
  const vocalStart = wordStart ?? finiteNonNegative(firstLine.time);
  if (vocalStart === null) return null;
  if (syncMode === 'line' && wordStart === null && vocalStart < INTERLUDE_CONFIG.MIN_GAP_SECONDS) {
    return null;
  }
  const end = vocalStart - INTERLUDE_CONFIG.INTRO_PREPARE_SECONDS;
  if (end < INTERLUDE_CONFIG.MIN_ACTIVE_SECONDS) return null;
  return {
    kind: 'intro',
    basis: 'exact',
    startSec: 0,
    endSec: end,
    durationSec: end,
  };
}

function resolveBetweenLinesWindow(
  currentLine: LyricLine,
  nextLine: LyricLine,
  syncMode: LyricSyncMode
): InterludeWindow | null {
  const currentStart = finiteNonNegative(currentLine.time);
  const nextLineStart = finiteNonNegative(nextLine.time);
  const vocalEnd = getReliableWordBounds(currentLine)?.endSec ?? reliableLineEnd(currentLine);
  const nextVocalStart =
    getReliableWordBounds(nextLine)?.startSec ?? (syncMode === 'word' ? null : nextLineStart);

  if (vocalEnd !== null && nextVocalStart !== null) {
    if (nextVocalStart < vocalEnd) return null;
    const end = nextVocalStart - INTERLUDE_CONFIG.RETURN_LEAD_TIME;
    if (end - vocalEnd < INTERLUDE_CONFIG.MIN_ACTIVE_SECONDS) return null;
    return {
      kind: 'between-lines',
      basis: 'exact',
      startSec: vocalEnd,
      endSec: end,
      durationSec: end - vocalEnd,
    };
  }

  if (syncMode !== 'line') return null;
  if (currentStart === null || nextLineStart === null || nextLineStart <= currentStart) return null;
  const gap = nextLineStart - currentStart;
  if (gap < INTERLUDE_CONFIG.MIN_GAP_SECONDS) return null;
  const start = currentStart + estimateLyricSingDuration(currentLine.text, gap);
  const end = nextLineStart - INTERLUDE_CONFIG.RETURN_LEAD_TIME;
  if (end - start < INTERLUDE_CONFIG.MIN_ACTIVE_SECONDS) return null;
  return {
    kind: 'between-lines',
    basis: 'estimate',
    startSec: start,
    endSec: end,
    durationSec: end - start,
  };
}

function findSourceInterludeForGap(
  interludes: LyricInterlude[] | undefined,
  kind: InterludeKind,
  effectiveTimeSec: number,
  gapStart: number | null,
  gapEnd: number | null
): { resolved: InterludeWindow | null; suppressedHeuristic: boolean } {
  if (!Array.isArray(interludes) || interludes.length === 0) {
    return { resolved: null, suppressedHeuristic: false };
  }

  const activeExplicit = interludes.find(
    (item) =>
      Number.isFinite(item.time) &&
      Number.isFinite(item.endTime) &&
      item.endTime > item.time &&
      effectiveTimeSec >= item.time &&
      effectiveTimeSec < item.endTime
  );
  if (activeExplicit) {
    return {
      resolved: {
        kind,
        basis: 'source',
        startSec: activeExplicit.time,
        endSec: activeExplicit.endTime,
        durationSec: activeExplicit.endTime - activeExplicit.time,
      },
      suppressedHeuristic: true,
    };
  }

  if (gapStart !== null && gapEnd !== null) {
    const overlapsGap = interludes.some(
      (item) =>
        Number.isFinite(item.time) &&
        Number.isFinite(item.endTime) &&
        item.endTime > item.time &&
        item.endTime > gapStart &&
        item.time < gapEnd
    );
    if (overlapsGap) {
      return { resolved: null, suppressedHeuristic: true };
    }
  }

  return { resolved: null, suppressedHeuristic: false };
}

/**
 * Resolve the canonical interlude window for the current playback position
 * (aligned with Web `interludeState.js` and Android `ClassicInterlude.kt`).
 * Returns the candidate window for the current slot (intro or current line gap),
 * regardless of whether `effectiveTimeSec` is currently inside `[startSec, endSec)`.
 */
export function resolveCandidateInterludeWindow(
  lyrics: LyricsResponse | null,
  effectiveTimeSec: number,
  lineIndex: number
): InterludeWindow | null {
  if (!lyrics || lyrics.status !== 'ready' || lyrics.lines.length === 0) return null;
  if (lyrics.syncMode === 'none') return null;

  const syncMode: LyricSyncMode = lyrics.syncMode === 'word' ? 'word' : 'line';
  const lines = lyrics.lines;
  const firstLine = lines[0];
  const introBoundary = firstVocalStart(firstLine);
  const validTime = Number.isFinite(effectiveTimeSec) && effectiveTimeSec >= 0 ? effectiveTimeSec : 0;

  const isBeforeFirstVocal =
    lineIndex < 0 ||
    (lineIndex === 0 && introBoundary !== null && validTime < introBoundary);

  if (isBeforeFirstVocal) {
    const source = findSourceInterludeForGap(
      lyrics.interludes,
      'intro',
      validTime,
      0,
      introBoundary
    );
    if (source.resolved) return source.resolved;
    if (source.suppressedHeuristic) return null;
    return resolveIntroWindow(firstLine, syncMode);
  }

  if (lineIndex < 0 || lineIndex >= lines.length) return null;
  const currentLine = lines[lineIndex];
  const nextLine = lines[lineIndex + 1] ?? null;

  const source = findSourceInterludeForGap(
    lyrics.interludes,
    'between-lines',
    validTime,
    firstVocalStart(currentLine),
    nextLine ? firstVocalStart(nextLine) : Number.POSITIVE_INFINITY
  );
  if (source.resolved) return source.resolved;
  if (source.suppressedHeuristic) return null;
  if (!nextLine) return null;

  return resolveBetweenLinesWindow(currentLine, nextLine, syncMode);
}

/**
 * Resolve the 3 dot completion milestones (`[t1, t2, t3]`) for an interlude window.
 * Dot 3 completes `STAGE_3_LEAD_SECONDS` (0.6s) early so all 3 dots shine before lyrics resume.
 */
export function getInterludeStageTimes(
  window: Pick<InterludeWindow, 'startSec' | 'durationSec'>
): [number, number, number] | null {
  if (!Number.isFinite(window.startSec) || !Number.isFinite(window.durationSec) || window.durationSec <= 0) {
    return null;
  }
  const stage3Threshold = Math.max(
    0.75,
    1 - INTERLUDE_CONFIG.STAGE_3_LEAD_SECONDS / window.durationSec
  );
  return [
    window.startSec + window.durationSec / 3,
    window.startSec + (window.durationSec * 2) / 3,
    window.startSec + window.durationSec * stage3Threshold,
  ];
}

/**
 * Compute continuous `[dot0, dot1, dot2]` fill fractions (`0..1`) at `effectiveTimeSec`,
 * aligned 1:1 with Web `getInterludeDotProgress` and Android `interludeDotProgress`.
 */
export function computeInterludeDotFills(
  effectiveTimeSec: number,
  window: Pick<InterludeWindow, 'startSec' | 'durationSec'> | null
): [number, number, number] {
  if (!window || !Number.isFinite(effectiveTimeSec)) return [0, 0, 0];
  const ends = getInterludeStageTimes(window);
  if (!ends) return [0, 0, 0];
  const starts: [number, number, number] = [window.startSec, ends[0], ends[1]];
  return [
    clamp01((effectiveTimeSec - starts[0]) / Math.max(1e-4, ends[0] - starts[0])),
    clamp01((effectiveTimeSec - starts[1]) / Math.max(1e-4, ends[1] - starts[1])),
    clamp01((effectiveTimeSec - starts[2]) / Math.max(1e-4, ends[2] - starts[2])),
  ];
}

/**
 * Compute clickable seek targets (`[s1, s2, s3]`) for the 3 interlude dots.
 */
export function getInterludeDotSeekTargets(
  window: Pick<InterludeWindow, 'startSec' | 'endSec' | 'durationSec'> | null
): [number, number, number] | null {
  if (!window) return null;
  const ends = getInterludeStageTimes(window);
  if (!ends) return null;
  const pad = (t: number) => Math.min(t + 0.05, t + Math.max(0, window.endSec - t) / 2);
  return [pad(ends[0]), pad(ends[1]), pad(ends[2])];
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
 * Compute active lyric line, syllable word progress, and canonical interlude window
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
      interludeKind: null,
      interludeProgress: 0,
      interludeWindow: null,
      activeLine: null,
      translation: null,
      nextText: null,
      nextNextText: null,
      effectiveTimeSec: timeSec,
      lineStartSec: null,
      lineEndSec: null,
      interludeStartSec: null,
      interludeEndSec: null,
    };
  }

  const offsetSec = (lyrics.offsetMs ?? 0) / 1000;
  const t = Math.max(0, timeSec + offsetSec);

  if (lyrics.syncMode === 'none') {
    return {
      lineIndex: -1,
      lineProgress: 0,
      activeWordIndex: -1,
      wordProgress: 0,
      isInterlude: false,
      interludeKind: null,
      interludeProgress: 0,
      interludeWindow: null,
      activeLine: null,
      translation: null,
      nextText: lyrics.lines[0]?.text ?? null,
      nextNextText: lyrics.lines[1]?.text ?? null,
      effectiveTimeSec: t,
      lineStartSec: null,
      lineEndSec: null,
      interludeStartSec: null,
      interludeEndSec: null,
    };
  }

  // Find the latest line whose start time <= t
  const lines = lyrics.lines;
  let lineIndex = -1;
  for (let i = 0; i < lines.length; i += 1) {
    const lineTime = lines[i].time;
    if (lineTime != null && lineTime <= t) {
      lineIndex = i;
    } else if (lineTime != null && lineTime > t) {
      break;
    }
  }

  const activeLine = lineIndex >= 0 ? lines[lineIndex] : null;
  const nextLine = lineIndex + 1 < lines.length ? lines[lineIndex + 1] : null;
  const nextNextLine = lineIndex + 2 < lines.length ? lines[lineIndex + 2] : null;

  // Canonical interlude resolution (explicit interludes[] + automatic intro / gap detection)
  const candidateWindow = resolveCandidateInterludeWindow(lyrics, t, lineIndex);
  const isInterlude = Boolean(
    candidateWindow && t >= candidateWindow.startSec && t < candidateWindow.endSec
  );
  const activeInterludeWindow = isInterlude ? candidateWindow : null;
  const interludeProgress = activeInterludeWindow
    ? clamp01((t - activeInterludeWindow.startSec) / Math.max(1e-4, activeInterludeWindow.durationSec))
    : 0;

  let lineProgress = 0;
  let activeWordIndex = -1;
  let wordProgress = 0;
  let lineStartSec: number | null = null;
  let lineEndSec: number | null = null;
  const validWords =
    activeLine && hasReliableWordSync(lyrics.syncMode, activeLine) ? activeLine.words : undefined;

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

    if (validWords && validWords.length > 0) {
      for (let w = 0; w < validWords.length; w += 1) {
        const word = validWords[w];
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
    interludeKind: activeInterludeWindow?.kind ?? null,
    interludeProgress,
    interludeWindow: activeInterludeWindow,
    activeLine,
    translation: lineIndex >= 0 ? getLineTranslation(lyrics, lineIndex) : null,
    nextText: nextLine?.text ?? null,
    nextNextText: nextNextLine?.text ?? null,
    words: validWords,
    effectiveTimeSec: t,
    lineStartSec,
    lineEndSec,
    interludeStartSec: activeInterludeWindow?.startSec ?? null,
    interludeEndSec: activeInterludeWindow?.endSec ?? null,
  };
}

export function buildLyricsSyncPayload(
  track: UnifiedTrack | null,
  lyrics: LyricsResponse | null,
  isPlaying: boolean,
  timeSec: number,
  showTranslation: boolean,
  opts?: { lyricsLoading?: boolean; lyricsError?: boolean; showLyricInterludes?: boolean }
): LyricsSyncEvent {
  const frame = computeLyricsFrame(lyrics, timeSec);
  const allowInterlude = opts?.showLyricInterludes !== false;
  const isInterlude = allowInterlude && frame.isInterlude;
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
    coverUrl: track?.coverUrl ?? null,
    durationSec: track?.duration ?? 0,
    isPlaying,
    syncMode: lyrics?.syncMode ?? 'none',
    lineIndex: frame.lineIndex,
    text: frame.activeLine?.text ?? (track ? `${track.displayTitle || track.title} — ${track.artist}` : ''),
    translation: showTranslation ? frame.translation : null,
    nextText: frame.nextText,
    nextNextText: frame.nextNextText,
    lineProgress: frame.lineProgress,
    activeWordIndex: frame.activeWordIndex,
    wordProgress: frame.wordProgress,
    words: frame.words,
    isInterlude,
    interludeKind: isInterlude ? frame.interludeKind : null,
    interludeProgress: isInterlude ? frame.interludeProgress : 0,
    positionSec: frame.effectiveTimeSec,
    timestampMs: Date.now(),
    lineStartSec: frame.lineStartSec,
    lineEndSec: frame.lineEndSec,
    interludeStartSec: isInterlude ? frame.interludeStartSec : null,
    interludeEndSec: isInterlude ? frame.interludeEndSec : null,
    lyricsStatus,
    lyricsReason: lyrics?.reason ?? null,
  };
}
