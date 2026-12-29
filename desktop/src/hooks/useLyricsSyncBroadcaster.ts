import { useEffect, useRef } from 'react';
import { lyricsEmitSync, miniEmitLyricsSync } from '../lib/ipc';
import { buildLyricsSyncPayload } from '../lib/lyricsEngine';
import { usePlayerStore } from '../stores/playerStore';
import type { LyricsResponse, LyricsSyncEvent } from '../types/ipc';

/**
 * Compute the delay (ms) until the next lyric line or interlude boundary
 * so we only emit IPC events when a meaningful transition happens instead of
 * polling at 33ms.
 */
function computeNextBoundaryDelayMs(lyrics: LyricsResponse | null, effectiveTimeSec: number): number {
  let nextSec = Number.POSITIVE_INFINITY;

  if (lyrics && lyrics.status === 'ready') {
    for (const line of lyrics.lines) {
      if (line.time != null && line.time > effectiveTimeSec + 0.01) {
        if (line.time < nextSec) nextSec = line.time;
        break;
      }
    }
    if (lyrics.interludes && lyrics.interludes.length > 0) {
      for (const interlude of lyrics.interludes) {
        if (interlude.time > effectiveTimeSec + 0.01 && interlude.time < nextSec) {
          nextSec = interlude.time;
        }
        if (interlude.endTime > effectiveTimeSec + 0.01 && interlude.endTime < nextSec) {
          nextSec = interlude.endTime;
        }
      }
    }
  }

  if (!Number.isFinite(nextSec)) {
    // Gentle drift resync heartbeat when no upcoming boundary exists
    return 4000;
  }

  const deltaMs = Math.ceil((nextSec - effectiveTimeSec) * 1000) + 12;
  return Math.max(20, Math.min(4000, deltaMs));
}

/**
 * Event-driven lyrics synchronization broadcaster.
 * Pushes timestamped metadata (`positionSec`, `timestampMs`, `lineStartSec`,
 * `lineEndSec`, `words`, `interludeStartSec`, `interludeEndSec`) on track change,
 * line/interlude boundary, seek, play/pause toggle, or window visibility change.
 * `DesktopLyricsView` and `MiniPlayerView` interpolate locally at 60fps via rAF.
 */
export function useLyricsSyncBroadcaster(): void {
  const lyricsWindowVisible = usePlayerStore((s) => s.lyricsWindowVisible);
  const miniWindowVisible = usePlayerStore((s) => s.miniWindowVisible);
  const status = usePlayerStore((s) => s.status);
  const trackId = usePlayerStore((s) => s.track?.id ?? null);
  const lyrics = usePlayerStore((s) => s.lyrics);
  const localPerfTimestampMs = usePlayerStore((s) => s.localPerfTimestampMs);

  const anyVisible = lyricsWindowVisible || miniWindowVisible;
  const lastPushRef = useRef<{
    trackId: string | null;
    isPlaying: boolean;
    lineIndex: number;
    isInterlude: boolean;
    lyricsRef: LyricsResponse | null;
    posSec: number;
    pushedAtPerfMs: number;
    lyricsVis: boolean;
    miniVis: boolean;
  } | null>(null);

  const emitToTargets = (payload: LyricsSyncEvent, sendLyrics: boolean, sendMini: boolean) => {
    if (sendLyrics) {
      void lyricsEmitSync(payload);
    }
    if (sendMini) {
      void miniEmitLyricsSync(payload);
    }
  };

  // Push immediately on meaningful state changes (track, lyrics, play/pause, visibility, seek)
  useEffect(() => {
    if (!anyVisible) return;

    const state = usePlayerStore.getState();
    const isPlaying = state.status === 'playing';
    const currentPosSec = state.getInterpolatedPositionSec();
    const payload = buildLyricsSyncPayload(
      state.track,
      state.lyrics,
      isPlaying,
      currentPosSec,
      true
    );

    const prev = lastPushRef.current;
    const nowPerf = performance.now();
    let shouldPush = !prev;

    if (prev) {
      const predictedPos = prev.isPlaying
        ? prev.posSec + Math.max(0, (nowPerf - prev.pushedAtPerfMs) / 1000)
        : prev.posSec;
      const driftedOrSeeked = Math.abs(currentPosSec - predictedPos) > 0.35;

      if (
        prev.trackId !== payload.trackId ||
        prev.isPlaying !== payload.isPlaying ||
        prev.lineIndex !== payload.lineIndex ||
        prev.isInterlude !== payload.isInterlude ||
        prev.lyricsRef !== state.lyrics ||
        (state.lyricsWindowVisible && !prev.lyricsVis) ||
        (state.miniWindowVisible && !prev.miniVis) ||
        driftedOrSeeked
      ) {
        shouldPush = true;
      }
    }

    if (shouldPush) {
      lastPushRef.current = {
        trackId: payload.trackId,
        isPlaying: payload.isPlaying,
        lineIndex: payload.lineIndex,
        isInterlude: payload.isInterlude,
        lyricsRef: state.lyrics,
        posSec: currentPosSec,
        pushedAtPerfMs: nowPerf,
        lyricsVis: state.lyricsWindowVisible,
        miniVis: state.miniWindowVisible,
      };
      emitToTargets(payload, state.lyricsWindowVisible, state.miniWindowVisible);
    }
  }, [anyVisible, lyricsWindowVisible, miniWindowVisible, status, trackId, lyrics, localPerfTimestampMs]);

  // Event-driven boundary timer while playing & any companion window is visible
  useEffect(() => {
    if (!anyVisible || status !== 'playing') return;

    let cancelled = false;
    let timerId: number | null = null;

    const scheduleNext = () => {
      if (cancelled) return;
      const state = usePlayerStore.getState();
      if ((!state.lyricsWindowVisible && !state.miniWindowVisible) || state.status !== 'playing') {
        return;
      }

      const posSec = state.getInterpolatedPositionSec();
      const offsetSec = (state.lyrics?.offsetMs ?? 0) / 1000;
      const delayMs = computeNextBoundaryDelayMs(state.lyrics, posSec + offsetSec);

      timerId = window.setTimeout(() => {
        if (cancelled) return;
        const nextState = usePlayerStore.getState();
        if (
          (!nextState.lyricsWindowVisible && !nextState.miniWindowVisible) ||
          nextState.status !== 'playing'
        ) {
          return;
        }

        const nextPosSec = nextState.getInterpolatedPositionSec();
        const payload = buildLyricsSyncPayload(
          nextState.track,
          nextState.lyrics,
          true,
          nextPosSec,
          true
        );

        const nowPerf = performance.now();
        const prev = lastPushRef.current;
        const changed =
          !prev ||
          prev.trackId !== payload.trackId ||
          prev.lineIndex !== payload.lineIndex ||
          prev.isInterlude !== payload.isInterlude ||
          nowPerf - prev.pushedAtPerfMs >= 3800;

        if (changed) {
          lastPushRef.current = {
            trackId: payload.trackId,
            isPlaying: true,
            lineIndex: payload.lineIndex,
            isInterlude: payload.isInterlude,
            lyricsRef: nextState.lyrics,
            posSec: nextPosSec,
            pushedAtPerfMs: nowPerf,
            lyricsVis: nextState.lyricsWindowVisible,
            miniVis: nextState.miniWindowVisible,
          };
          emitToTargets(payload, nextState.lyricsWindowVisible, nextState.miniWindowVisible);
        }

        scheduleNext();
      }, delayMs);
    };

    scheduleNext();

    return () => {
      cancelled = true;
      if (timerId !== null) {
        window.clearTimeout(timerId);
      }
    };
  }, [anyVisible, status, trackId, lyrics]);
}
