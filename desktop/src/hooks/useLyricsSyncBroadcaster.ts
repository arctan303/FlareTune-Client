import { useCallback, useEffect, useRef } from 'react';
import { listenLyricsSyncRequest, lyricsEmitSync, miniEmitLyricsSync } from '../lib/ipc';
import {
  buildLyricsSyncPayload,
  computeLyricsFrame,
  resolveCandidateInterludeWindow,
} from '../lib/lyricsEngine';
import { subscribePlaybackClock, usePlayerStore } from '../stores/playerStore';
import type { LyricsResponse, LyricsSyncEvent } from '../types/ipc';

/**
 * Compute the delay (ms) until the next lyric line or interlude boundary
 * so we only emit IPC events when a meaningful transition happens instead of
 * polling at 33ms.
 */
function computeNextBoundaryDelayMs(
  lyrics: LyricsResponse | null,
  effectiveTimeSec: number
): number {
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
    const frame = computeLyricsFrame(lyrics, effectiveTimeSec - (lyrics.offsetMs ?? 0) / 1000);
    const candidate = resolveCandidateInterludeWindow(lyrics, effectiveTimeSec, frame.lineIndex);
    if (candidate) {
      if (candidate.startSec > effectiveTimeSec + 0.01 && candidate.startSec < nextSec) {
        nextSec = candidate.startSec;
      }
      if (candidate.endSec > effectiveTimeSec + 0.01 && candidate.endSec < nextSec) {
        nextSec = candidate.endSec;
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
  const lyricsLoading = usePlayerStore((s) => s.lyricsLoading);
  const lyricsError = usePlayerStore((s) => s.lyricsError);
  const showLyricInterludes = usePlayerStore((s) => s.preferences.showLyricInterludes !== false);

  const anyVisible = lyricsWindowVisible || miniWindowVisible;
  const lastPushRef = useRef<{
    trackId: string | null;
    isPlaying: boolean;
    lineIndex: number;
    isInterlude: boolean;
    lyricsRef: LyricsResponse | null;
    lyricsLoading: boolean;
    lyricsError: boolean;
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

  const pushIfNeeded = useCallback((forceDriftCheck = false, forcePush = false) => {
    const state = usePlayerStore.getState();
    if (!forcePush && !state.lyricsWindowVisible && !state.miniWindowVisible) return;

    const isPlaying = state.status === 'playing';
    const currentPosSec = state.getInterpolatedPositionSec();
    const payload = buildLyricsSyncPayload(
      state.track,
      state.lyrics,
      isPlaying,
      currentPosSec,
      true,
      {
        lyricsLoading: state.lyricsLoading,
        lyricsError: Boolean(state.lyricsError),
        showLyricInterludes: state.preferences.showLyricInterludes !== false,
      }
    );

    const prev = lastPushRef.current;
    const nowPerf = performance.now();
    let shouldPush = !prev || forcePush;

    if (prev && !forcePush) {
      const predictedPos = prev.isPlaying
        ? prev.posSec + Math.max(0, (nowPerf - prev.pushedAtPerfMs) / 1000)
        : prev.posSec;
      const driftedOrSeeked = Math.abs(currentPosSec - predictedPos) > 0.2;

      if (
        prev.trackId !== payload.trackId ||
        prev.isPlaying !== payload.isPlaying ||
        prev.lineIndex !== payload.lineIndex ||
        prev.isInterlude !== payload.isInterlude ||
        prev.lyricsRef !== state.lyrics ||
        prev.lyricsLoading !== Boolean(state.lyricsLoading) ||
        prev.lyricsError !== Boolean(state.lyricsError) ||
        (state.lyricsWindowVisible && !prev.lyricsVis) ||
        (state.miniWindowVisible && !prev.miniVis) ||
        driftedOrSeeked ||
        (forceDriftCheck && nowPerf - prev.pushedAtPerfMs >= 3800)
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
        lyricsLoading: Boolean(state.lyricsLoading),
        lyricsError: Boolean(state.lyricsError),
        posSec: currentPosSec,
        pushedAtPerfMs: nowPerf,
        lyricsVis: state.lyricsWindowVisible,
        miniVis: state.miniWindowVisible,
      };
      emitToTargets(
        payload,
        forcePush || state.lyricsWindowVisible,
        forcePush || state.miniWindowVisible
      );
    }
  }, []);

  // Respond immediately to cold-start sync requests from companion windows
  useEffect(() => {
    let active = true;
    let unlisten: (() => void) | null = null;
    void listenLyricsSyncRequest((req) => {
      if (!active) return;
      if (req?.forceReload) {
        // Read fresh state from the store so this long-lived listener never
        // captures a stale trackId closure.
        const state = usePlayerStore.getState();
        if (state.track) {
          void state.loadLyricsForTrack(state.track.id, true).finally(() => {
            if (active) pushIfNeeded(false, true);
          });
          return;
        }
      }
      pushIfNeeded(false, true);
    }).then((fn) => {
      if (active) unlisten = fn;
      else fn();
    });
    return () => {
      active = false;
      unlisten?.();
    };
  }, [pushIfNeeded]);

  // Push immediately on discrete state changes (track, lyrics, play/pause, visibility, interlude pref)
  useEffect(() => {
    if (!anyVisible) return;
    pushIfNeeded(false);
  }, [
    anyVisible,
    lyricsWindowVisible,
    miniWindowVisible,
    status,
    trackId,
    lyrics,
    lyricsLoading,
    lyricsError,
    showLyricInterludes,
    pushIfNeeded,
  ]);

  // Imperatively observe the external playback clock ONLY when a companion window is visible
  useEffect(() => {
    if (!anyVisible) return;
    return subscribePlaybackClock(() => {
      pushIfNeeded(false);
    });
  }, [anyVisible, pushIfNeeded]);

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
        pushIfNeeded(true);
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
  }, [anyVisible, status, trackId, lyrics, pushIfNeeded]);
}
