import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  Check,
  Clock,
  Loader2,
  Pause,
  Play,
  RefreshCw,
  RotateCcw,
  Search,
  Sparkles,
  X,
} from 'lucide-react';
import { usePresence, useRetainedValue } from '../../hooks/usePresence';
import {
  apiApplyLyrics,
  apiGetLyricsWorkspace,
  apiPreviewLyrics,
  apiRescrapeLyrics,
  apiSaveLyricsOffset,
  apiSearchLyrics,
  normalizeIpcError,
} from '../../lib/ipc';
import { formatTime, getSourceFullName } from '../../lib/media';
import { usePlayerStore } from '../../stores/playerStore';
import { SlidingTabs } from '../common/SlidingTabs';
import type {
  LyricsCandidate,
  LyricsPreviewResult,
  LyricsResponse,
  LyricsWorkspaceResponse,
  UnifiedTrack,
} from '../../types/ipc';

export interface LyricsWorkbenchDialogProps {
  track: UnifiedTrack | null;
  onClose: () => void;
}

type WorkbenchTab = 'timeline' | 'candidates';

const OFFSET_MIN_MS = -5000;
const OFFSET_MAX_MS = 5000;
const OFFSET_STEP_MS = 50;

function clampOffset(ms: number): number {
  const snapped = Math.round(ms / OFFSET_STEP_MS) * OFFSET_STEP_MS;
  return Math.max(OFFSET_MIN_MS, Math.min(OFFSET_MAX_MS, snapped));
}

function shiftLyricsForPreview(base: LyricsResponse, deltaMs: number): LyricsResponse {
  if (deltaMs === 0) return base;
  const deltaSec = deltaMs / 1000;
  return {
    ...base,
    offsetMs: (base.offsetMs ?? 0) + deltaMs,
    lines: base.lines.map((line) => ({
      ...line,
      time: line.time != null ? Math.max(0, line.time + deltaSec) : line.time,
      endTime: line.endTime != null ? Math.max(0, line.endTime + deltaSec) : line.endTime,
      words: line.words?.map((w) => ({
        ...w,
        startTime: Math.max(0, w.startTime + deltaSec),
        endTime: Math.max(0, w.endTime + deltaSec),
      })),
    })),
    interludes: base.interludes?.map((it) => ({
      time: Math.max(0, it.time + deltaSec),
      endTime: Math.max(0, it.endTime + deltaSec),
    })),
  };
}

function previewResultToLyricsResponse(
  preview: LyricsPreviewResult,
  base: LyricsResponse | null
): LyricsResponse {
  return {
    version: base?.version ?? 2,
    status: preview.lines.length > 0 ? 'ready' : 'not_found',
    source: preview.source,
    sourceId: preview.providerLyricId,
    format: (preview.format as LyricsResponse['format']) ?? 'lrc',
    syncMode: preview.syncMode,
    lines: preview.lines,
    interludes: preview.interludes,
    translation: preview.translation ?? { supported: false, state: 'unavailable' },
  };
}

function findActiveLineIndex(lines: LyricsResponse['lines'], positionSec: number): number {
  let active = -1;
  for (let i = 0; i < lines.length; i++) {
    const t = lines[i].time;
    if (t != null && t <= positionSec + 0.05) {
      active = i;
    } else if (t != null && t > positionSec + 0.05) {
      break;
    }
  }
  return active;
}

export const LyricsWorkbenchDialog: React.FC<LyricsWorkbenchDialogProps> = ({ track, onClose }) => {
  const [activeTab, setActiveTab] = useState<WorkbenchTab>('timeline');
  const [workspace, setWorkspace] = useState<LyricsWorkspaceResponse | null>(null);
  const [savedLyrics, setSavedLyrics] = useState<LyricsResponse | null>(null);
  const [loadingWorkspace, setLoadingWorkspace] = useState(false);
  const [statusMessage, setStatusMessage] = useState<string | null>(null);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);

  // Timeline offset calibration state (delta relative to loaded workspace)
  const [deltaMs, setDeltaMs] = useState(0);
  const [savingOffset, setSavingOffset] = useState(false);
  const [rescraping, setRescraping] = useState(false);

  // Candidate search & preview state
  const [searchTitle, setSearchTitle] = useState('');
  const [searchArtist, setSearchArtist] = useState('');
  const [searching, setSearching] = useState(false);
  const [candidates, setCandidates] = useState<LyricsCandidate[]>([]);
  const [selectedCandidateKey, setSelectedCandidateKey] = useState<string | null>(null);
  const [previewingKey, setPreviewingKey] = useState<string | null>(null);
  const [previewMap, setPreviewMap] = useState<Record<string, LyricsPreviewResult>>({});
  const [applyingCandidate, setApplyingCandidate] = useState(false);

  // Live playback position ticker for synchronized preview
  const [livePosSec, setLivePosSec] = useState(0);

  const currentTrack = usePlayerStore((s) => s.track);
  const playerStatus = usePlayerStore((s) => s.status);
  const storeLyrics = usePlayerStore((s) => s.lyrics);
  const getInterpolatedPositionSec = usePlayerStore((s) => s.getInterpolatedPositionSec);
  const togglePlayPause = usePlayerStore((s) => s.togglePlayPause);
  const playTrack = usePlayerStore((s) => s.playTrack);
  const applyLyricsUpdate = usePlayerStore((s) => s.applyLyricsUpdate);

  const savedLyricsRef = useRef<LyricsResponse | null>(null);
  savedLyricsRef.current = savedLyrics;

  const isCurrentPlayingTrack = Boolean(track && currentTrack?.id === track.id);

  // Load workspace when dialog opens
  useEffect(() => {
    if (!track) return;
    let cancelled = false;

    setActiveTab('timeline');
    setDeltaMs(0);
    setSearchTitle(track.title || '');
    setSearchArtist(track.artist || '');
    setCandidates([]);
    setSelectedCandidateKey(null);
    setPreviewMap({});
    setStatusMessage(null);
    setErrorMessage(null);
    setLoadingWorkspace(true);

    void apiGetLyricsWorkspace({ trackId: track.id })
      .then((ws) => {
        if (cancelled) return;
        setWorkspace(ws);
        const initialLyrics =
          ws.lyrics ?? (currentTrack?.id === track.id ? storeLyrics : null);
        setSavedLyrics(initialLyrics);
      })
      .catch((err) => {
        if (cancelled) return;
        setErrorMessage(normalizeIpcError(err).message || '加载歌词工作区失败');
        if (currentTrack?.id === track.id && storeLyrics) {
          setSavedLyrics(storeLyrics);
        }
      })
      .finally(() => {
        if (!cancelled) setLoadingWorkspace(false);
      });

    return () => {
      cancelled = true;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [track?.id]);

  // Restore saved lyrics to playerStore if user closes while previewing unsaved changes
  const handleClose = useCallback(() => {
    if (track && savedLyricsRef.current && currentTrack?.id === track.id) {
      applyLyricsUpdate(track.id, savedLyricsRef.current);
    }
    onClose();
  }, [track, currentTrack?.id, applyLyricsUpdate, onClose]);

  useEffect(() => {
    if (!track) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !savingOffset && !applyingCandidate && !rescraping) {
        handleClose();
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [track, savingOffset, applyingCandidate, rescraping, handleClose]);

  // Live position ticker when this track is playing
  useEffect(() => {
    if (!track || !isCurrentPlayingTrack) return;
    const timer = window.setInterval(() => {
      setLivePosSec(getInterpolatedPositionSec());
    }, 120);
    return () => window.clearInterval(timer);
  }, [track, isCurrentPlayingTrack, getInterpolatedPositionSec]);

  // Push live shifted lyrics to playerStore during timeline calibration
  useEffect(() => {
    if (!track || !isCurrentPlayingTrack || activeTab !== 'timeline' || !savedLyrics) return;
    const shifted = shiftLyricsForPreview(savedLyrics, deltaMs);
    applyLyricsUpdate(track.id, shifted);
  }, [track, isCurrentPlayingTrack, activeTab, savedLyrics, deltaMs, applyLyricsUpdate]);

  const displayedTimelineLyrics = useMemo(() => {
    if (!savedLyrics) return null;
    return shiftLyricsForPreview(savedLyrics, deltaMs);
  }, [savedLyrics, deltaMs]);

  const selectedPreview = selectedCandidateKey ? previewMap[selectedCandidateKey] ?? null : null;

  const activeLineIndex = useMemo(() => {
    if (!isCurrentPlayingTrack) return -1;
    const lines =
      activeTab === 'candidates' && selectedPreview
        ? selectedPreview.lines
        : displayedTimelineLyrics?.lines ?? [];
    return findActiveLineIndex(lines, livePosSec);
  }, [isCurrentPlayingTrack, activeTab, selectedPreview, displayedTimelineLyrics, livePosSec]);

  const handleSaveOffset = async () => {
    if (!track || deltaMs === 0) return;
    setSavingOffset(true);
    setErrorMessage(null);
    setStatusMessage(null);
    try {
      const updated = await apiSaveLyricsOffset({
        trackId: track.id,
        deltaMs,
        etag: workspace?.etag ?? savedLyrics?.etag ?? null,
      });
      setSavedLyrics(updated);
      setDeltaMs(0);
      setWorkspace((prev) =>
        prev
          ? {
              ...prev,
              etag: updated.etag ?? prev.etag,
              revision: updated.revision ?? prev.revision + 1,
              offsetMs: updated.offsetMs ?? prev.offsetMs + deltaMs,
              lyrics: updated,
            }
          : prev
      );
      applyLyricsUpdate(track.id, updated);
      setStatusMessage('时间轴校准已保存');
    } catch (err) {
      setErrorMessage(normalizeIpcError(err).message || '保存时间轴失败');
    } finally {
      setSavingOffset(false);
    }
  };

  const handleRescrape = async () => {
    if (!track) return;
    setRescraping(true);
    setErrorMessage(null);
    setStatusMessage(null);
    try {
      const updated = await apiRescrapeLyrics({
        trackId: track.id,
        expectedRevision: workspace?.revision ?? savedLyrics?.revision ?? 0,
        recordingVersion: workspace?.recordingVersion ?? track.recordingVersion,
        etag: workspace?.etag ?? savedLyrics?.etag ?? null,
      });
      setSavedLyrics(updated);
      setDeltaMs(0);
      setWorkspace((prev) =>
        prev
          ? {
              ...prev,
              etag: updated.etag ?? prev.etag,
              revision: updated.revision ?? prev.revision + 1,
              offsetMs: updated.offsetMs ?? 0,
              lyrics: updated,
            }
          : prev
      );
      applyLyricsUpdate(track.id, updated);
      setStatusMessage('已重新刮削并更新歌词');
    } catch (err) {
      setErrorMessage(normalizeIpcError(err).message || '重新刮削失败');
    } finally {
      setRescraping(false);
    }
  };

  const handleSearchCandidates = async (e?: React.FormEvent) => {
    e?.preventDefault();
    if (!track) return;
    setSearching(true);
    setErrorMessage(null);
    setStatusMessage(null);
    try {
      const res = await apiSearchLyrics({
        trackId: track.id,
        title: searchTitle.trim() || undefined,
        artist: searchArtist.trim() || undefined,
        source: 'all',
      });
      setCandidates(res.candidates ?? []);
      setSelectedCandidateKey(null);
      if ((res.candidates ?? []).length === 0) {
        setStatusMessage('未找到匹配的候选歌词，请尝试调整歌名或歌手关键词');
      }
    } catch (err) {
      setErrorMessage(normalizeIpcError(err).message || '搜索候选歌词失败');
    } finally {
      setSearching(false);
    }
  };

  const handleSelectCandidate = async (cand: LyricsCandidate) => {
    if (!track) return;
    const key = `${cand.source}::${cand.providerLyricId}`;
    setSelectedCandidateKey(key);
    setErrorMessage(null);

    const existing = previewMap[key];
    if (existing) {
      if (isCurrentPlayingTrack) {
        applyLyricsUpdate(track.id, previewResultToLyricsResponse(existing, savedLyrics));
      }
      return;
    }

    setPreviewingKey(key);
    try {
      const res = await apiPreviewLyrics({
        trackId: track.id,
        candidates: [{ source: cand.source, providerLyricId: cand.providerLyricId }],
        searchTitle: searchTitle.trim() || undefined,
        searchArtist: searchArtist.trim() || undefined,
      });
      const result = res.results?.[0];
      if (result) {
        setPreviewMap((prev) => ({ ...prev, [key]: result }));
        if (isCurrentPlayingTrack) {
          applyLyricsUpdate(track.id, previewResultToLyricsResponse(result, savedLyrics));
        }
      }
    } catch (err) {
      setErrorMessage(normalizeIpcError(err).message || '预览候选歌词失败');
    } finally {
      setPreviewingKey(null);
    }
  };

  const handleApplyCandidate = async () => {
    if (!track || !selectedCandidateKey) return;
    const cand = candidates.find((c) => `${c.source}::${c.providerLyricId}` === selectedCandidateKey);
    if (!cand) return;

    setApplyingCandidate(true);
    setErrorMessage(null);
    setStatusMessage(null);
    try {
      const updated = await apiApplyLyrics({
        trackId: track.id,
        expectedRevision: workspace?.revision ?? savedLyrics?.revision ?? 0,
        recordingVersion: workspace?.recordingVersion ?? track.recordingVersion,
        etag: workspace?.etag ?? savedLyrics?.etag ?? null,
        source: cand.source,
        providerLyricId: cand.providerLyricId,
        searchTitle: searchTitle.trim() || undefined,
        searchArtist: searchArtist.trim() || undefined,
      });
      setSavedLyrics(updated);
      setDeltaMs(0);
      setWorkspace((prev) =>
        prev
          ? {
              ...prev,
              etag: updated.etag ?? prev.etag,
              revision: updated.revision ?? prev.revision + 1,
              offsetMs: updated.offsetMs ?? 0,
              lyrics: updated,
            }
          : prev
      );
      applyLyricsUpdate(track.id, updated);
      setStatusMessage('已选用并发布该候选歌词');
    } catch (err) {
      setErrorMessage(normalizeIpcError(err).message || '应用候选歌词失败');
    } finally {
      setApplyingCandidate(false);
    }
  };

  const open = track !== null;
  const { mounted, exiting } = usePresence(open, 145);
  const displayTrack = useRetainedValue(track);

  if (!mounted || !displayTrack) return null;

  return (
    <div
      className={`fixed inset-0 z-[110] bg-black/70 backdrop-blur-sm flex items-center justify-center p-4 ${
        exiting ? 'ft-backdrop-exit pointer-events-none' : 'ft-backdrop-enter'
      }`}
      onClick={() => !savingOffset && !applyingCandidate && !rescraping && handleClose()}
    >
      <div
        role="dialog"
        aria-modal="true"
        aria-label="歌词工作台"
        onClick={(e) => e.stopPropagation()}
        className={`w-full max-w-3xl h-[82vh] max-h-[680px] flex flex-col rounded-2xl bg-ft-popover border border-ft-border-strong shadow-ft-popover backdrop-blur-xl overflow-hidden text-ft-primary ${
          exiting ? 'ft-dialog-exit' : 'ft-dialog-enter'
        }`}
      >
        {/* Header */}
        <header className="shrink-0 px-5 py-3.5 border-b border-ft-border flex items-center justify-between gap-3">
          <div className="min-w-0">
            <h2 className="text-ft-section font-semibold text-ft-primary truncate">歌词工作台</h2>
            <p className="text-ft-meta text-ft-secondary truncate mt-0.5">
              {displayTrack.displayTitle || displayTrack.title} · {displayTrack.artist}
            </p>
          </div>

          <div className="flex items-center gap-2 shrink-0">
            {/* Playback control right inside workbench for listen-while-calibrating */}
            <button
              type="button"
              onClick={() => {
                if (isCurrentPlayingTrack) {
                  void togglePlayPause();
                } else {
                  void playTrack(displayTrack);
                }
              }}
              className="h-8 px-3 rounded-full bg-ft-elevated hover:bg-ft-active text-ft-meta text-ft-primary flex items-center gap-1.5 transition-colors"
            >
              {isCurrentPlayingTrack && playerStatus === 'playing' ? (
                <>
                  <Pause className="w-3.5 h-3.5" />
                  <span>暂停试听</span>
                </>
              ) : (
                <>
                  <Play className="w-3.5 h-3.5 fill-current" />
                  <span>{isCurrentPlayingTrack ? '继续试听' : '播放此曲'}</span>
                </>
              )}
            </button>

            <button
              type="button"
              onClick={handleClose}
              aria-label="关闭"
              className="h-8 w-8 rounded-full flex items-center justify-center text-ft-secondary hover:text-ft-primary hover:bg-ft-hover transition-colors"
            >
              <X className="w-4 h-4" />
            </button>
          </div>
        </header>

        {/* Sub-navigation tabs + Rescrape action */}
        <div className="shrink-0 px-5 py-2.5 border-b border-ft-border flex items-center justify-between gap-3 flex-wrap">
          <SlidingTabs<WorkbenchTab>
            items={[
              { id: 'timeline', label: '时间轴校准', icon: <Clock className="w-3.5 h-3.5" /> },
              { id: 'candidates', label: '搜词候选', icon: <Search className="w-3.5 h-3.5" /> },
            ]}
            value={activeTab}
            onChange={setActiveTab}
            ariaLabel="歌词工作台标签页"
            className="inline-flex p-1 rounded-full bg-ft-elevated border border-ft-border"
            indicatorClassName="rounded-full bg-ft-accent"
            tabClassName="h-7 px-3.5 rounded-full text-ft-meta font-medium"
            activeTabClassName="text-ft-accent-fg"
            inactiveTabClassName="text-ft-secondary hover:text-ft-primary"
          />

          <button
            type="button"
            disabled={rescraping || loadingWorkspace}
            onClick={() => void handleRescrape()}
            className="h-8 px-3 rounded-full bg-ft-elevated hover:bg-ft-active text-ft-meta text-ft-primary flex items-center gap-1.5 transition-colors disabled:opacity-45"
          >
            {rescraping ? (
              <Loader2 className="w-3.5 h-3.5 animate-spin" />
            ) : (
              <Sparkles className="w-3.5 h-3.5" />
            )}
            <span>重新刮削</span>
          </button>
        </div>

        {/* Status / Error Banner */}
        {(statusMessage || errorMessage) && (
          <div
            className={`shrink-0 px-5 py-2 text-ft-meta border-b border-ft-border ${
              errorMessage ? 'bg-rose-500/15 text-rose-500 dark:text-rose-300' : 'bg-ft-hover text-ft-primary'
            }`}
          >
            {errorMessage || statusMessage}
          </div>
        )}

        {/* Main Body */}
        {loadingWorkspace ? (
          <div className="flex-1 flex items-center justify-center gap-2 text-ft-body text-ft-secondary">
            <Loader2 className="w-4 h-4 animate-spin" />
            <span>正在加载歌词工作区…</span>
          </div>
        ) : activeTab === 'timeline' ? (
          /* TAB 1: Timeline Offset Calibration (±5000ms, 50ms step) */
          <div className="flex-1 flex flex-col min-h-0">
            <div className="flex-1 overflow-y-auto px-5 py-4">
              {!displayedTimelineLyrics || displayedTimelineLyrics.lines.length === 0 ? (
                <div className="h-full flex flex-col items-center justify-center gap-2 text-ft-body text-ft-muted">
                  <p>当前曲目暂无可用歌词</p>
                  <button
                    type="button"
                    onClick={() => setActiveTab('candidates')}
                    className="h-8 px-4 rounded-full bg-ft-elevated hover:bg-ft-active text-ft-meta text-ft-primary transition-colors"
                  >
                    前往搜词候选
                  </button>
                </div>
              ) : (
                <div className="space-y-1.5">
                  {displayedTimelineLyrics.lines.map((line, idx) => {
                    const isActive = idx === activeLineIndex;
                    const translation =
                      line.tlyric ?? displayedTimelineLyrics.translation?.lines?.[idx];
                    return (
                      <div
                        key={idx}
                        className={`px-3 py-1.5 rounded-xl flex items-baseline gap-3 transition-colors ${
                          isActive ? 'bg-ft-active text-ft-primary' : 'text-ft-secondary'
                        }`}
                      >
                        <span className="text-ft-meta font-mono tabular-nums text-ft-muted w-12 shrink-0">
                          {line.time != null ? formatTime(line.time) : '--:--'}
                        </span>
                        <div className="min-w-0 flex-1">
                          <p className={`text-ft-body ${isActive ? 'font-medium text-ft-primary' : ''}`}>
                            {line.text || '…'}
                          </p>
                          {translation && (
                            <p className="text-ft-meta text-ft-muted mt-0.5">{translation}</p>
                          )}
                        </div>
                      </div>
                    );
                  })}
                </div>
              )}
            </div>

            {/* Calibration Control Bar */}
            <div className="shrink-0 px-5 py-4 border-t border-ft-border bg-ft-sidebar space-y-3">
              <div className="flex items-center justify-between gap-2">
                <span className="text-ft-meta text-ft-secondary">
                  偏移调整（正值推后，负值提前 · 实时生效预览）
                </span>
                <span className="text-ft-body font-mono font-semibold tabular-nums text-ft-primary">
                  {deltaMs > 0 ? `+${deltaMs}` : deltaMs} ms
                </span>
              </div>

              <input
                type="range"
                min={OFFSET_MIN_MS}
                max={OFFSET_MAX_MS}
                step={OFFSET_STEP_MS}
                value={deltaMs}
                onChange={(e) => setDeltaMs(clampOffset(Number(e.target.value)))}
                className="w-full ft-slider"
              />

              <div className="flex items-center justify-between gap-2 flex-wrap">
                <div className="flex items-center gap-1.5">
                  {[-500, -50, 50, 500].map((step) => (
                    <button
                      key={step}
                      type="button"
                      onClick={() => setDeltaMs((prev) => clampOffset(prev + step))}
                      className="h-8 px-2.5 rounded-lg bg-ft-elevated hover:bg-ft-active text-ft-meta font-mono tabular-nums text-ft-primary transition-colors"
                    >
                      {step > 0 ? `+${step}ms` : `${step}ms`}
                    </button>
                  ))}
                  <button
                    type="button"
                    disabled={deltaMs === 0}
                    onClick={() => setDeltaMs(0)}
                    className="h-8 px-2.5 rounded-lg bg-ft-elevated hover:bg-ft-active text-ft-meta text-ft-secondary hover:text-ft-primary flex items-center gap-1 disabled:opacity-40 transition-colors"
                  >
                    <RotateCcw className="w-3.5 h-3.5" />
                    <span>归零</span>
                  </button>
                </div>

                <div className="flex items-center gap-2">
                  <button
                    type="button"
                    onClick={handleClose}
                    className="h-9 px-4 rounded-full bg-ft-elevated hover:bg-ft-active text-ft-nav text-ft-primary transition-colors"
                  >
                    关闭
                  </button>
                  <button
                    type="button"
                    disabled={deltaMs === 0 || savingOffset || !savedLyrics}
                    onClick={() => void handleSaveOffset()}
                    className="h-9 px-5 rounded-full bg-ft-accent hover:bg-ft-accent-hover text-ft-accent-fg text-ft-nav font-medium flex items-center gap-1.5 disabled:opacity-40 transition-colors"
                  >
                    {savingOffset ? (
                      <Loader2 className="w-3.5 h-3.5 animate-spin" />
                    ) : (
                      <Check className="w-3.5 h-3.5" />
                    )}
                    <span>保存校准</span>
                  </button>
                </div>
              </div>
            </div>
          </div>
        ) : (
          /* TAB 2: Search & Preview Candidates */
          <div className="flex-1 flex flex-col min-h-0">
            <form
              onSubmit={handleSearchCandidates}
              className="shrink-0 px-5 py-3 border-b border-ft-border flex items-center gap-2 flex-wrap sm:flex-nowrap"
            >
              <input
                type="text"
                value={searchTitle}
                onChange={(e) => setSearchTitle(e.target.value)}
                placeholder="歌名"
                className="flex-1 min-w-[140px] h-9 px-3 rounded-xl bg-ft-input border border-ft-border-strong text-ft-body text-ft-primary placeholder-ft-muted focus:outline-none focus:border-ft-primary/40"
              />
              <input
                type="text"
                value={searchArtist}
                onChange={(e) => setSearchArtist(e.target.value)}
                placeholder="歌手"
                className="flex-1 min-w-[120px] h-9 px-3 rounded-xl bg-ft-input border border-ft-border-strong text-ft-body text-ft-primary placeholder-ft-muted focus:outline-none focus:border-ft-primary/40"
              />
              <button
                type="submit"
                disabled={searching}
                className="h-9 px-4 rounded-xl bg-ft-accent hover:bg-ft-accent-hover text-ft-accent-fg text-ft-nav font-medium flex items-center gap-1.5 shrink-0 disabled:opacity-50 transition-colors"
              >
                {searching ? (
                  <Loader2 className="w-3.5 h-3.5 animate-spin" />
                ) : (
                  <RefreshCw className="w-3.5 h-3.5" />
                )}
                <span>搜索候选</span>
              </button>
            </form>

            <div className="flex-1 min-h-0 grid grid-cols-1 md:grid-cols-2 divide-y md:divide-y-0 md:divide-x divide-ft-border">
              {/* Left: Candidates List */}
              <div className="overflow-y-auto p-3 space-y-1.5">
                {candidates.length === 0 ? (
                  <div className="h-full flex items-center justify-center text-ft-meta text-ft-muted p-6 text-center">
                    点击「搜索候选」拉取各歌词源候选列表，点击任意候选可实时联动播放器预览。
                  </div>
                ) : (
                  candidates.map((cand) => {
                    const key = `${cand.source}::${cand.providerLyricId}`;
                    const selected = selectedCandidateKey === key;
                    const loadingPreview = previewingKey === key;
                    return (
                      <button
                        key={key}
                        type="button"
                        onClick={() => void handleSelectCandidate(cand)}
                        className={`w-full text-left p-3 rounded-xl border transition-colors ${
                          selected
                            ? 'bg-ft-active border-ft-border-strong'
                            : 'bg-ft-input border-ft-border hover:bg-ft-hover'
                        }`}
                      >
                        <div className="flex items-start justify-between gap-2">
                          <p className="text-ft-body font-medium text-ft-primary truncate">{cand.title}</p>
                          {loadingPreview && (
                            <Loader2 className="w-3.5 h-3.5 animate-spin text-ft-secondary shrink-0 mt-0.5" />
                          )}
                        </div>
                        <p className="text-ft-meta text-ft-secondary truncate mt-0.5">
                          {cand.artist || '未知歌手'}
                          {cand.album ? ` · ${cand.album}` : ''}
                        </p>
                        <div className="mt-2 flex items-center gap-1.5 flex-wrap text-ft-meta">
                          <span className="px-2 py-0.5 rounded-full bg-ft-elevated text-ft-secondary">
                            {getSourceFullName(cand.source)}
                          </span>
                          {cand.durationSec != null && (
                            <span className="text-ft-muted tabular-nums">
                              {formatTime(cand.durationSec)}
                            </span>
                          )}
                          {cand.hasWordSync && (
                            <span className="px-1.5 py-0.5 rounded bg-ft-active text-ft-primary">
                              逐字
                            </span>
                          )}
                          {cand.hasTranslation && (
                            <span className="px-1.5 py-0.5 rounded bg-ft-active text-ft-primary">
                              译文
                            </span>
                          )}
                          {cand.score != null && (
                            <span className="ml-auto text-ft-secondary tabular-nums">
                              匹配 {Math.round(cand.score)}
                            </span>
                          )}
                        </div>
                      </button>
                    );
                  })
                )}
              </div>

              {/* Right: Live Preview Pane */}
              <div className="flex flex-col min-h-0">
                <div className="flex-1 overflow-y-auto p-4">
                  {previewingKey ? (
                    <div className="h-full flex items-center justify-center gap-2 text-ft-meta text-ft-secondary">
                      <Loader2 className="w-4 h-4 animate-spin" />
                      <span>正在加载候选歌词预览…</span>
                    </div>
                  ) : !selectedPreview ? (
                    <div className="h-full flex items-center justify-center text-ft-meta text-ft-muted text-center px-4">
                      选择左侧候选歌词即可在此预览，并同步至播放器边听边对。
                    </div>
                  ) : selectedPreview.error ? (
                    <div className="h-full flex items-center justify-center text-ft-meta text-rose-500 text-center px-4">
                      {selectedPreview.error}
                    </div>
                  ) : (
                    <div className="space-y-1.5">
                      {selectedPreview.lines.map((line, idx) => {
                        const isActive = idx === activeLineIndex;
                        const translation =
                          line.tlyric ?? selectedPreview.translation?.lines?.[idx];
                        return (
                          <div
                            key={idx}
                            className={`px-2.5 py-1 rounded-lg flex items-baseline gap-2.5 text-ft-meta ${
                              isActive ? 'bg-ft-active text-ft-primary' : 'text-ft-secondary'
                            }`}
                          >
                            <span className="font-mono tabular-nums text-ft-muted w-10 shrink-0">
                              {line.time != null ? formatTime(line.time) : '--:--'}
                            </span>
                            <div className="min-w-0 flex-1">
                              <p className={isActive ? 'font-medium text-ft-primary' : ''}>
                                {line.text || '…'}
                              </p>
                              {translation && (
                                <p className="text-ft-meta text-ft-muted mt-0.5">{translation}</p>
                              )}
                            </div>
                          </div>
                        );
                      })}
                    </div>
                  )}
                </div>

                {/* Apply Candidate Footer */}
                <div className="shrink-0 px-4 py-3 border-t border-ft-border bg-ft-sidebar flex items-center justify-end gap-2">
                  <button
                    type="button"
                    onClick={handleClose}
                    className="h-9 px-4 rounded-full bg-ft-elevated hover:bg-ft-active text-ft-nav text-ft-primary transition-colors"
                  >
                    取消
                  </button>
                  <button
                    type="button"
                    disabled={!selectedCandidateKey || applyingCandidate}
                    onClick={() => void handleApplyCandidate()}
                    className="h-9 px-5 rounded-full bg-ft-accent hover:bg-ft-accent-hover text-ft-accent-fg text-ft-nav font-medium flex items-center gap-1.5 disabled:opacity-40 transition-colors"
                  >
                    {applyingCandidate ? (
                      <Loader2 className="w-3.5 h-3.5 animate-spin" />
                    ) : (
                      <Check className="w-3.5 h-3.5" />
                    )}
                    <span>使用此歌词</span>
                  </button>
                </div>
              </div>
            </div>
          </div>
        )}
      </div>
    </div>
  );
};

export default LyricsWorkbenchDialog;
