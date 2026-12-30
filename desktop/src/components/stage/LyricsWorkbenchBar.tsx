import { t as translate, useT, type MessageKey } from '../../i18n';
import { GENERIC_ERROR_KEY } from '../../i18n/keys';
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  Check,
  ChevronLeft,
  ChevronRight,
  Clock,
  Loader2,
  Pause,
  Play,
  RotateCcw,
  Search,
  Sparkles,
  X,
} from 'lucide-react';
import { usePresence, useRetainedValue } from '../../hooks/usePresence';
import {
  apiApplyLyrics,
  apiGetLyricsWorkspace,
  apiListLyricSources,
  apiPreviewLyrics,
  apiRescrapeLyrics,
  apiSaveLyricsOffset,
  apiSearchLyrics,
  normalizeIpcError,
} from '../../lib/ipc';
import { getSourceFullName } from '../../lib/media';
import { usePlayerStore } from '../../stores/playerStore';
import { showToast, toastError } from '../../stores/toastStore';
import type {
  LyricsCandidate,
  LyricsPreviewResult,
  LyricsResponse,
  LyricsWorkspaceResponse,
  UnifiedTrack,
} from '../../types/ipc';
import { SlidingTabs } from '../common/SlidingTabs';

export interface LyricsWorkbenchBarProps {
  track: UnifiedTrack | null;
  onClose: () => void;
}

type WorkbenchTab = 'timeline' | 'candidates';

const OFFSET_MIN_MS = -5000;
const OFFSET_MAX_MS = 5000;
const OFFSET_STEP_MS = 50;
const INSPECTION_BATCH_SIZE = 4;

interface NormalizedInspection {
  lyrics: LyricsResponse;
  score: number | null;
  versionPoints: number;
  durationDeltaSec: number | null;
  translationLanguage: string | null;
  hasWordSync: boolean;
  error?: string | null;
}

function candidateKey(cand: Pick<LyricsCandidate, 'source' | 'providerLyricId'>): string {
  return `${cand.source}::${cand.providerLyricId}`;
}

function formatLyricSourceName(source: string, sourceNames: Record<string, string>): string {
  if (sourceNames[source]) return sourceNames[source];
  switch (source.toLowerCase()) {
    case 'lrclib':
      return 'LRCLIB';
    case 'netease':
      return translate("网易云");
    case 'qq':
      return translate("QQ音乐");
    case 'kugou':
      return translate("酷狗");
    case 'youtube':
      return 'YouTube';
    default:
      return getSourceFullName(source);
  }
}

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

function normalizeInspection(
  item: LyricsPreviewResult,
  base: LyricsResponse | null
): NormalizedInspection {
  if (item.error) {
    return {
      lyrics: {
        version: base?.version ?? 2,
        status: 'not_found',
        source: item.source,
        format: null,
        syncMode: 'none',
        lines: [],
        translation: { supported: false, state: 'unavailable' },
      },
      score: null,
      versionPoints: 0,
      durationDeltaSec: null,
      translationLanguage: null,
      hasWordSync: false,
      error: item.error,
    };
  }

  const nested = item.lyrics;
  const lines = nested?.lines ?? item.lines ?? [];
  const syncMode = nested?.syncMode ?? item.syncMode ?? 'none';
  const format = (nested?.format ?? item.format ?? 'lrc') as LyricsResponse['format'];
  const translation = nested?.translation ?? item.translation ?? { supported: false, state: 'unavailable' };
  const interludes = nested?.interludes ?? item.interludes;

  const ranking = item.ranking;
  let score: number | null = null;
  let versionPoints = 0;
  let durationDeltaSec: number | null = null;
  if (typeof ranking === 'number' && Number.isFinite(ranking)) {
    score = ranking;
  } else if (ranking && typeof ranking === 'object') {
    const rawScore = ranking.total ?? ranking.score;
    if (typeof rawScore === 'number' && Number.isFinite(rawScore)) score = rawScore;
    if (typeof ranking.version === 'number' && Number.isFinite(ranking.version)) {
      versionPoints = ranking.version;
    }
    if (
      typeof ranking.durationDelta === 'number' &&
      Number.isFinite(ranking.durationDelta) &&
      ranking.durationDelta >= 0
    ) {
      durationDeltaSec = ranking.durationDelta;
    }
  }

  return {
    lyrics: {
      version: base?.version ?? 2,
      status: lines.length > 0 ? 'ready' : 'not_found',
      source: item.source,
      sourceId: item.providerLyricId,
      format,
      syncMode,
      lines,
      interludes,
      translation,
    },
    score,
    versionPoints,
    durationDeltaSec,
    translationLanguage: translation.language ?? null,
    hasWordSync: syncMode === 'word',
    error: null,
  };
}

/**
 * Round-robin automatic inspection plan across sources (parity with Android LyricWorkbenchPage.kt).
 */
function buildInitialInspectionPlan(candidates: LyricsCandidate[]): LyricsCandidate[] {
  const seen = new Map<string, number>();
  const first: LyricsCandidate[] = [];
  const second: LyricsCandidate[] = [];
  const rest: LyricsCandidate[] = [];
  for (const cand of candidates) {
    const count = seen.get(cand.source) ?? 0;
    seen.set(cand.source, count + 1);
    if (count === 0) first.push(cand);
    else if (count === 1) second.push(cand);
    else rest.push(cand);
  }
  const rounds = [...first, ...second];
  const pad = Math.max(0, INSPECTION_BATCH_SIZE - rounds.length);
  return [...rounds, ...rest.slice(0, pad)];
}

function rankCandidates(
  candidates: LyricsCandidate[],
  inspections: Record<string, NormalizedInspection>
): LyricsCandidate[] {
  const tier = (c: LyricsCandidate): number => {
    const info = inspections[candidateKey(c)];
    if (!info) return 1; // unchecked
    if (!info.error && info.score != null) return 0; // scored
    return 2; // failed or unqualified
  };
  return [...candidates].sort((a, b) => {
    const ta = tier(a);
    const tb = tier(b);
    if (ta !== tb) return ta - tb;
    const ia = inspections[candidateKey(a)];
    const ib = inspections[candidateKey(b)];
    if (ta === 0 && ia && ib) {
      if ((ib.score ?? 0) !== (ia.score ?? 0)) return (ib.score ?? 0) - (ia.score ?? 0);
      if (ib.versionPoints !== ia.versionPoints) return ib.versionPoints - ia.versionPoints;
      return (ia.durationDeltaSec ?? Infinity) - (ib.durationDeltaSec ?? Infinity);
    }
    return 0;
  });
}

interface ErrorNotice {
  key: MessageKey;
  params?: Record<string, string | number>;
}

function errorNotice(err: unknown, fallback: MessageKey): ErrorNotice {
  const normalized = normalizeIpcError(err);
  return normalized.messageKey === GENERIC_ERROR_KEY
    ? { key: fallback }
    : { key: normalized.messageKey, params: normalized.params };
}

export const LyricsWorkbenchBar: React.FC<LyricsWorkbenchBarProps> = ({ track, onClose }) => {
  const translate = useT();
  const open = track !== null;
  const { mounted, exiting } = usePresence(open, 145);
  const displayTrack = useRetainedValue(track);

  const [activeTab, setActiveTab] = useState<WorkbenchTab>('timeline');
  const [workspace, setWorkspace] = useState<LyricsWorkspaceResponse | null>(null);
  const [savedLyrics, setSavedLyrics] = useState<LyricsResponse | null>(null);
  const [loadingWorkspace, setLoadingWorkspace] = useState(false);
  const [timelineUnavailable, setTimelineUnavailable] = useState(false);
  const [errorMessage, setErrorMessage] = useState<ErrorNotice | null>(null);

  // Timeline calibration state
  const [deltaMs, setDeltaMs] = useState(0);
  const [savingOffset, setSavingOffset] = useState(false);
  const [rescraping, setRescraping] = useState(false);

  // Candidate search & batched inspection state
  const [searchTitle, setSearchTitle] = useState('');
  const [searchArtist, setSearchArtist] = useState('');
  const [searching, setSearching] = useState(false);
  const [searchedOnce, setSearchedOnce] = useState(false);
  const [candidates, setCandidates] = useState<LyricsCandidate[]>([]);
  const [sourceNames, setSourceNames] = useState<Record<string, string>>({});
  const [inspections, setInspections] = useState<Record<string, NormalizedInspection>>({});
  const [inspectingKeys, setInspectingKeys] = useState<Set<string>>(() => new Set());
  const [frozenOrder, setFrozenOrder] = useState<LyricsCandidate[] | null>(null);
  const [selectedCandidateKey, setSelectedCandidateKey] = useState<string | null>(null);
  const [userSelected, setUserSelected] = useState(false);
  const [applyingCandidate, setApplyingCandidate] = useState(false);
  const candidatesScrollRef = useRef<HTMLDivElement | null>(null);
  const [scrollState, setScrollState] = useState({ left: false, right: false });

  const updateScrollState = useCallback(() => {
    const el = candidatesScrollRef.current;
    if (!el) return;
    setScrollState({
      left: el.scrollLeft > 4,
      right: el.scrollWidth - el.clientWidth - el.scrollLeft > 4,
    });
  }, []);

  const currentTrackId = usePlayerStore((s) => s.track?.id ?? null);
  const playerStatus = usePlayerStore((s) => s.status);
  const togglePlayPause = usePlayerStore((s) => s.togglePlayPause);
  const playTrack = usePlayerStore((s) => s.playTrack);
  const applyLyricsUpdate = usePlayerStore((s) => s.applyLyricsUpdate);
  const setLyricsPreview = usePlayerStore((s) => s.setLyricsPreview);
  const clearLyricsPreview = usePlayerStore((s) => s.clearLyricsPreview);

  const isCurrentPlayingTrack = Boolean(track && currentTrackId === track.id);
  const autoSearchDoneForTrackRef = useRef<string | null>(null);
  const inspectionSessionRef = useRef(0);
  const savedLyricsRef = useRef<LyricsResponse | null>(null);
  savedLyricsRef.current = savedLyrics;

  // Clear preview on unmount
  useEffect(() => {
    return () => {
      inspectionSessionRef.current += 1;
      usePlayerStore.getState().clearLyricsPreview();
    };
  }, []);

  const loadWorkspace = useCallback(async (target: UnifiedTrack) => {
    setLoadingWorkspace(true);
    setTimelineUnavailable(false);
    const fallbackStoreLyrics =
      usePlayerStore.getState().track?.id === target.id
        ? usePlayerStore.getState().lyrics
        : null;
    try {
      const ws = await apiGetLyricsWorkspace({ trackId: target.id });
      setWorkspace(ws);
      setSavedLyrics(ws.lyrics ?? fallbackStoreLyrics);
      setTimelineUnavailable(false);
    } catch (err) {
      const normalized = normalizeIpcError(err);
      if (normalized.status === 404 || normalized.status === 422) {
        setTimelineUnavailable(true);
      } else {
        setErrorMessage(errorNotice(normalized, "加载歌词工作区失败"));
      }
      if (fallbackStoreLyrics) setSavedLyrics(fallbackStoreLyrics);
    } finally {
      setLoadingWorkspace(false);
    }
  }, []);

  // Load workspace when track opens or changes
  useEffect(() => {
    if (!track) {
      inspectionSessionRef.current += 1;
      clearLyricsPreview();
      return;
    }

    inspectionSessionRef.current += 1;
    autoSearchDoneForTrackRef.current = null;
    clearLyricsPreview();

    setActiveTab('timeline');
    setDeltaMs(0);
    setSearchTitle(track.title || '');
    setSearchArtist(track.artist || '');
    setCandidates([]);
    setInspections({});
    setInspectingKeys(new Set());
    setFrozenOrder(null);
    setSearchedOnce(false);
    setSelectedCandidateKey(null);
    setUserSelected(false);
    setErrorMessage(null);

    void loadWorkspace(track);
  }, [track, clearLyricsPreview, loadWorkspace]);

  // Stage-only live preview for timeline offset calibration (does NOT trigger companion window jitter)
  useEffect(() => {
    if (!track || !isCurrentPlayingTrack || activeTab !== 'timeline' || !savedLyrics) return;
    if (deltaMs === 0) {
      clearLyricsPreview();
    } else {
      setLyricsPreview(track.id, shiftLyricsForPreview(savedLyrics, deltaMs));
    }
  }, [track, isCurrentPlayingTrack, activeTab, savedLyrics, deltaMs, setLyricsPreview, clearLyricsPreview]);

  const rankedCandidates = useMemo(
    () => rankCandidates(candidates, inspections),
    [candidates, inspections]
  );
  const displayedCandidates = frozenOrder ?? rankedCandidates;

  useEffect(() => {
    updateScrollState();
    const el = candidatesScrollRef.current;
    if (!el || typeof ResizeObserver === 'undefined') return;
    const ro = new ResizeObserver(updateScrollState);
    ro.observe(el);
    return () => ro.disconnect();
  }, [displayedCandidates.length, activeTab, updateScrollState]);

  // Auto-preview top-ranked candidate when inspecting completes and user hasn't picked one manually
  useEffect(() => {
    if (!track || !isCurrentPlayingTrack || activeTab !== 'candidates') return;
    if (userSelected && selectedCandidateKey) return;
    const top = displayedCandidates.find((c) => {
      const info = inspections[candidateKey(c)];
      return info && !info.error && info.lyrics.lines.length > 0;
    });
    if (top) {
      const k = candidateKey(top);
      setSelectedCandidateKey(k);
      setLyricsPreview(track.id, inspections[k].lyrics);
    }
  }, [
    track,
    isCurrentPlayingTrack,
    activeTab,
    userSelected,
    selectedCandidateKey,
    displayedCandidates,
    inspections,
    setLyricsPreview,
  ]);

  const handleClose = useCallback(() => {
    inspectionSessionRef.current += 1;
    clearLyricsPreview();
    onClose();
  }, [clearLyricsPreview, onClose]);

  const handleTabChange = (nextTab: WorkbenchTab) => {
    setActiveTab(nextTab);
    setErrorMessage(null);
    if (nextTab === 'timeline') {
      if (track && isCurrentPlayingTrack && savedLyrics && deltaMs !== 0) {
        setLyricsPreview(track.id, shiftLyricsForPreview(savedLyrics, deltaMs));
      } else {
        clearLyricsPreview();
      }
    } else if (nextTab === 'candidates' && track && isCurrentPlayingTrack) {
      const info = selectedCandidateKey ? inspections[selectedCandidateKey] : null;
      if (info && !info.error && info.lyrics.lines.length > 0) {
        setLyricsPreview(track.id, info.lyrics);
      } else {
        clearLyricsPreview();
      }
    }
  };

  const handleSaveOffset = async () => {
    if (!track || deltaMs === 0 || savingOffset) return;
    setSavingOffset(true);
    setErrorMessage(null);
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
      clearLyricsPreview();
      showToast('success', "时间轴校准已保存");
    } catch (err) {
      const normalized = normalizeIpcError(err);
      if (normalized.status === 409) {
        setErrorMessage({ key: "歌词版本已更新，已重新加载最新状态，请重试保存。" });
        await loadWorkspace(track);
      } else if (normalized.status === 404 || normalized.status === 422) {
        setTimelineUnavailable(true);
        setErrorMessage({ key: "当前歌词不支持时间轴校准" });
      } else {
        setErrorMessage(errorNotice(normalized, "保存时间轴失败"));
        toastError(err, "保存时间轴失败");
      }
    } finally {
      setSavingOffset(false);
    }
  };

  const handleRescrape = async () => {
    if (!track || rescraping) return;
    setRescraping(true);
    setErrorMessage(null);
    try {
      const updated = await apiRescrapeLyrics({
        trackId: track.id,
        expectedRevision: workspace?.revision ?? savedLyrics?.revision ?? 0,
        recordingVersion: workspace?.recordingVersion ?? track.recordingVersion,
        etag: workspace?.etag ?? savedLyrics?.etag ?? null,
      });
      setSavedLyrics(updated);
      setDeltaMs(0);
      setTimelineUnavailable(false);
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
      clearLyricsPreview();
      showToast('success', "已重新刮削并更新歌词");
    } catch (err) {
      const normalized = normalizeIpcError(err);
      if (normalized.status === 409) {
        setErrorMessage({ key: "歌词版本冲突，已刷新最新状态。" });
        await loadWorkspace(track);
      } else {
        setErrorMessage(errorNotice(normalized, "重新刮削失败"));
        toastError(err, "重新刮削失败");
      }
    } finally {
      setRescraping(false);
    }
  };

  const inspectBatch = useCallback(
    async (
      sessionId: number,
      target: UnifiedTrack,
      batch: LyricsCandidate[],
      titleQ: string,
      artistQ: string
    ): Promise<Record<string, NormalizedInspection>> => {
      if (batch.length === 0) return {};
      const keys = batch.map(candidateKey);
      setInspectingKeys((prev) => {
        const next = new Set(prev);
        keys.forEach((k) => next.add(k));
        return next;
      });
      try {
        const res = await apiPreviewLyrics({
          trackId: target.id,
          candidates: batch.map((c) => ({
            source: c.source,
            providerLyricId: c.providerLyricId,
          })),
          searchTitle: titleQ.trim() || undefined,
          searchArtist: artistQ.trim() || undefined,
        });
        if (inspectionSessionRef.current !== sessionId) return {};
        const parsed: Record<string, NormalizedInspection> = {};
        for (const item of res.results ?? []) {
          const k = candidateKey(item);
          parsed[k] = normalizeInspection(item, savedLyricsRef.current);
        }
        // Mark any candidate missing from response as failed
        for (const c of batch) {
          const k = candidateKey(c);
          if (!parsed[k]) {
            parsed[k] = {
              lyrics: {
                version: 2,
                status: 'not_found',
                source: c.source,
                format: null,
                syncMode: 'none',
                lines: [],
                translation: { supported: false, state: 'unavailable' },
              },
              score: null,
              versionPoints: 0,
              durationDeltaSec: null,
              translationLanguage: null,
              hasWordSync: false,
              error: translate("预览失败"),
            };
          }
        }
        setInspections((prev) => ({ ...prev, ...parsed }));
        return parsed;
      } catch {
        if (inspectionSessionRef.current !== sessionId) return {};
        const failed: Record<string, NormalizedInspection> = {};
        for (const c of batch) {
          failed[candidateKey(c)] = {
            lyrics: {
              version: 2,
              status: 'not_found',
              source: c.source,
              format: null,
              syncMode: 'none',
              lines: [],
              translation: { supported: false, state: 'unavailable' },
            },
            score: null,
            versionPoints: 0,
            durationDeltaSec: null,
            translationLanguage: null,
            hasWordSync: false,
            error: translate("预览失败"),
          };
        }
        setInspections((prev) => ({ ...prev, ...failed }));
        return failed;
      } finally {
        if (inspectionSessionRef.current === sessionId) {
          setInspectingKeys((prev) => {
            const next = new Set(prev);
            keys.forEach((k) => next.delete(k));
            return next;
          });
        }
      }
    },
    [ translate ]
  );

  const runCandidateSearch = useCallback(async () => {
    if (!track) return;
    const sessionId = ++inspectionSessionRef.current;
    setSearching(true);
    setSearchedOnce(true);
    setErrorMessage(null);
    setInspections({});
    setInspectingKeys(new Set());
    setFrozenOrder(null);
    setSelectedCandidateKey(null);
    setUserSelected(false);
    clearLyricsPreview();

    try {
      const [res, names] = await Promise.all([
        apiSearchLyrics({
          trackId: track.id,
          title: searchTitle.trim() || undefined,
          artist: searchArtist.trim() || undefined,
          source: 'all',
        }),
        apiListLyricSources(track.id),
      ]);
      if (inspectionSessionRef.current !== sessionId) return;
      setSourceNames(names);
      const list = res.candidates ?? [];
      setCandidates(list);
      setSearching(false);

      // Run Android-aligned round-robin automatic inspection in batches of 4
      const plan = buildInitialInspectionPlan(list);
      const accumulated: Record<string, NormalizedInspection> = {};
      for (let i = 0; i < plan.length; i += INSPECTION_BATCH_SIZE) {
        if (inspectionSessionRef.current !== sessionId) return;
        const batch = plan.slice(i, i + INSPECTION_BATCH_SIZE);
        const batchRes = await inspectBatch(sessionId, track, batch, searchTitle, searchArtist);
        Object.assign(accumulated, batchRes);
      }
      if (inspectionSessionRef.current === sessionId && list.length > 0) {
        setFrozenOrder(rankCandidates(list, accumulated));
      }
    } catch (err) {
      if (inspectionSessionRef.current === sessionId) {
        setErrorMessage(errorNotice(err, "搜索候选歌词失败"));
        setSearching(false);
      }
    }
  }, [track, searchTitle, searchArtist, clearLyricsPreview, inspectBatch]);

  // Auto-search once when first switching to candidates tab
  useEffect(() => {
    if (
      activeTab === 'candidates' &&
      track &&
      autoSearchDoneForTrackRef.current !== track.id &&
      candidates.length === 0 &&
      !searching
    ) {
      autoSearchDoneForTrackRef.current = track.id;
      void runCandidateSearch();
    }
  }, [activeTab, track, candidates.length, searching, runCandidateSearch]);

  const handleSelectCandidate = async (cand: LyricsCandidate) => {
    if (!track) return;
    const key = candidateKey(cand);
    setSelectedCandidateKey(key);
    setUserSelected(true);
    setErrorMessage(null);

    const existing = inspections[key];
    if (existing && !existing.error) {
      if (isCurrentPlayingTrack) {
        setLyricsPreview(track.id, existing.lyrics);
      }
      return;
    }

    const parsed = await inspectBatch(
      inspectionSessionRef.current,
      track,
      [cand],
      searchTitle,
      searchArtist
    );
    const result = parsed[key];
    if (result && !result.error && isCurrentPlayingTrack) {
      setLyricsPreview(track.id, result.lyrics);
    }
  };

  const handleApplyCandidate = async () => {
    if (!track || !selectedCandidateKey || applyingCandidate) return;
    const cand = candidates.find((c) => candidateKey(c) === selectedCandidateKey);
    if (!cand) return;

    setApplyingCandidate(true);
    setErrorMessage(null);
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
      setTimelineUnavailable(false);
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
      clearLyricsPreview();
      showToast('success', "已应用所选歌词");
    } catch (err) {
      const normalized = normalizeIpcError(err);
      if (normalized.status === 409) {
        setErrorMessage({ key: "歌词版本冲突，已刷新最新状态，请重试应用。" });
        await loadWorkspace(track);
      } else {
        setErrorMessage(errorNotice(normalized, "应用候选歌词失败"));
        toastError(err, "应用候选歌词失败");
      }
    } finally {
      setApplyingCandidate(false);
    }
  };

  if (!mounted || !displayTrack) return null;

  const isPlayingCurrent = isCurrentPlayingTrack && playerStatus === 'playing';
  const offsetDirectionLabel =
    deltaMs < 0
      ? translate("提前 {p0} ms", { p0: (-deltaMs) })
      : deltaMs > 0
        ? translate("推后 {p0} ms", { p0: (deltaMs) })
        : translate("未偏移");
  const hasSavedLyrics = Boolean(savedLyrics && savedLyrics.lines.length > 0);

  return (
    <div
      className="pointer-events-none absolute inset-x-0 bottom-0 z-30 flex justify-center px-5 pb-5"
      onMouseMove={(e) => e.stopPropagation()}
    >
      <div
        role="region"
        aria-label={translate("歌词工作台")}
        data-ft-modal="true"
        className={`pointer-events-auto w-full max-w-[860px] rounded-[22px] border border-white/[0.14] bg-zinc-950/86 px-4 py-3 text-white shadow-[0_18px_52px_rgba(0,0,0,0.58)] backdrop-blur-2xl ${
          exiting ? 'ft-bar-exit' : 'ft-bar-enter'
        }`}
      >
        {/* Top Row */}
        <div className="flex flex-wrap items-center justify-between gap-2 pb-2.5">
          <div className="flex min-w-0 items-center gap-2.5">
            <SlidingTabs<WorkbenchTab>
              items={[
                { id: 'timeline', label: translate("时间轴校准"), icon: <Clock className="h-3.5 w-3.5" /> },
                { id: 'candidates', label: translate("搜词候选"), icon: <Search className="h-3.5 w-3.5" /> },
              ]}
              value={activeTab}
              onChange={handleTabChange}
              ariaLabel={translate("歌词工作台模式")}
              className="flex shrink-0 items-center gap-0.5 rounded-full bg-white/[0.08] p-0.5 ring-1 ring-white/[0.1]"
              indicatorClassName="rounded-full bg-white/[0.2]"
              tabClassName="rounded-full px-3 py-1 text-[11px] font-medium"
              activeTabClassName="text-white"
              inactiveTabClassName="text-white/65 hover:text-white"
            />

            <div className="hidden min-w-0 items-center gap-1.5 sm:flex">
              {activeTab === 'timeline' && deltaMs !== 0 && (
                <button
                  type="button"
                  onClick={() => setDeltaMs(0)}
                  title={translate("点击归零偏移")}
                  className="shrink-0 rounded-full bg-white/[0.16] px-2 py-0.5 text-[10px] font-medium tabular-nums text-white hover:bg-white/[0.24]"
                >
                  {offsetDirectionLabel}
                </button>
              )}
              {loadingWorkspace && (
                <Loader2 className="h-3.5 w-3.5 shrink-0 animate-spin text-white/50" />
              )}
            </div>
          </div>

          <div className="flex shrink-0 items-center gap-1.5">
            <button
              type="button"
              onClick={() => {
                if (!track) return;
                if (isCurrentPlayingTrack) void togglePlayPause();
                else void playTrack(track);
              }}
              className="inline-flex h-7 items-center gap-1.5 rounded-full bg-white/[0.1] px-2.5 text-[11px] font-medium text-white/90 transition-colors hover:bg-white/[0.18]"
            >
              {isPlayingCurrent ? (
                <Pause className="h-3 w-3 fill-current" />
              ) : (
                <Play className="h-3 w-3 translate-x-[0.5px] fill-current" />
              )}
              <span>{isCurrentPlayingTrack ? (isPlayingCurrent ? translate("暂停") : translate("播放")) : translate("试听")}</span>
            </button>

            <button
              type="button"
              disabled={rescraping || !track}
              onClick={() => void handleRescrape()}
              className="inline-flex h-7 items-center gap-1 rounded-full bg-white/[0.08] px-2.5 text-[11px] font-medium text-white/80 transition-colors hover:bg-white/[0.16] hover:text-white disabled:opacity-40"
            >
              {rescraping ? (
                <Loader2 className="h-3 w-3 animate-spin" />
              ) : (
                <Sparkles className="h-3 w-3" />
              )}
              <span>{translate("重新刮削")}</span>
            </button>

            <button
              type="button"
              onClick={handleClose}
              aria-label={translate("关闭歌词工作台")}
              title={translate("关闭 (Esc)")}
              className="flex h-7 w-7 items-center justify-center rounded-full text-white/65 transition-colors hover:bg-white/[0.14] hover:text-white"
            >
              <X className="h-4 w-4" />
            </button>
          </div>
        </div>

        {/* Body */}
        {activeTab === 'timeline' ? (
          <div className="space-y-2 border-t border-white/[0.08] pt-2.5">
            {(!hasSavedLyrics || timelineUnavailable) && !loadingWorkspace ? (
              <div className="flex items-center justify-between gap-3 py-1 text-xs text-white/65">
                <span>{timelineUnavailable ? translate("不支持时间轴校准") : translate("暂无歌词")}</span>
                <button
                  type="button"
                  onClick={() => handleTabChange('candidates')}
                  className="shrink-0 rounded-full bg-white/90 px-3 py-1 text-[11px] font-medium text-zinc-950 transition-colors hover:bg-white"
                >
                  
                  {translate("搜词候选")}
                </button>
              </div>
            ) : (
              <div className="flex flex-wrap items-center gap-2">
                <div className="flex items-center gap-1">
                  <button
                    type="button"
                    onClick={() => setDeltaMs((v) => clampOffset(v - 500))}
                    className="h-7 rounded-full bg-white/[0.08] px-2.5 text-[11px] tabular-nums text-white/85 transition-colors hover:bg-white/[0.16]"
                  >
                    -500ms
                  </button>
                  <button
                    type="button"
                    onClick={() => setDeltaMs((v) => clampOffset(v - 50))}
                    className="h-7 rounded-full bg-white/[0.08] px-2.5 text-[11px] tabular-nums text-white/85 transition-colors hover:bg-white/[0.16]"
                  >
                    -50ms
                  </button>
                </div>

                <div className="flex min-w-[160px] flex-1 items-center gap-2.5 px-1">
                  <input
                    type="range"
                    min={OFFSET_MIN_MS}
                    max={OFFSET_MAX_MS}
                    step={OFFSET_STEP_MS}
                    value={deltaMs}
                    onChange={(e) => setDeltaMs(clampOffset(Number(e.target.value)))}
                    aria-label={translate("歌词时间轴偏移")}
                    className="ft-slider flex-1"
                  />
                  <span className="w-[78px] text-right text-xs font-medium tabular-nums text-white/90">
                    {offsetDirectionLabel}
                  </span>
                </div>

                <div className="flex items-center gap-1">
                  <button
                    type="button"
                    onClick={() => setDeltaMs((v) => clampOffset(v + 50))}
                    className="h-7 rounded-full bg-white/[0.08] px-2.5 text-[11px] tabular-nums text-white/85 transition-colors hover:bg-white/[0.16]"
                  >
                    +50ms
                  </button>
                  <button
                    type="button"
                    onClick={() => setDeltaMs((v) => clampOffset(v + 500))}
                    className="h-7 rounded-full bg-white/[0.08] px-2.5 text-[11px] tabular-nums text-white/85 transition-colors hover:bg-white/[0.16]"
                  >
                    +500ms
                  </button>
                  <button
                    type="button"
                    disabled={deltaMs === 0}
                    onClick={() => setDeltaMs(0)}
                    title={translate("归零偏移")}
                    aria-label={translate("归零偏移")}
                    className="flex h-7 w-7 items-center justify-center rounded-full bg-white/[0.08] text-white/80 transition-colors hover:bg-white/[0.16] disabled:opacity-35"
                  >
                    <RotateCcw className="h-3.5 w-3.5" />
                  </button>
                </div>

                <div className="ml-auto flex items-center gap-1.5">
                  <button
                    type="button"
                    disabled={savingOffset}
                    onClick={handleClose}
                    className="h-7 rounded-full px-3 text-[11px] font-medium text-white/75 transition-colors hover:bg-white/[0.1] hover:text-white disabled:opacity-40"
                  >
                    
                    {translate("取消")}
                  </button>
                  <button
                    type="button"
                    disabled={deltaMs === 0 || savingOffset}
                    onClick={() => void handleSaveOffset()}
                    className="inline-flex h-7 items-center gap-1 rounded-full bg-white px-3.5 text-[11px] font-semibold text-zinc-950 transition-opacity hover:bg-white/90 disabled:opacity-35"
                  >
                    {savingOffset ? (
                      <Loader2 className="h-3 w-3 animate-spin" />
                    ) : (
                      <Check className="h-3 w-3 stroke-[2.5]" />
                    )}
                    <span>{translate("保存校准")}</span>
                  </button>
                </div>
              </div>
            )}

            {errorMessage && (
              <p className="text-[11px] text-rose-400">{translate(errorMessage.key, errorMessage.params)}</p>
            )}
          </div>
        ) : (
          <div className="space-y-2.5 border-t border-white/[0.08] pt-2.5">
            {/* Search inputs */}
            <form
              onSubmit={(e) => {
                e.preventDefault();
                void runCandidateSearch();
              }}
              className="flex items-center gap-2"
            >
              <input
                type="text"
                value={searchTitle}
                onChange={(e) => setSearchTitle(e.target.value)}
                placeholder={translate("歌名")}
                className="h-8 min-w-0 flex-1 rounded-xl border border-white/[0.12] bg-white/[0.07] px-3 text-xs text-white placeholder-white/40 outline-none focus:border-white/30"
              />
              <input
                type="text"
                value={searchArtist}
                onChange={(e) => setSearchArtist(e.target.value)}
                placeholder={translate("歌手")}
                className="h-8 min-w-0 flex-1 rounded-xl border border-white/[0.12] bg-white/[0.07] px-3 text-xs text-white placeholder-white/40 outline-none focus:border-white/30"
              />
              <button
                type="submit"
                disabled={searching}
                className="inline-flex h-8 shrink-0 items-center gap-1.5 rounded-xl bg-white/[0.14] px-3.5 text-xs font-medium text-white transition-colors hover:bg-white/[0.22] disabled:opacity-50"
              >
                {searching ? (
                  <Loader2 className="h-3.5 w-3.5 animate-spin" />
                ) : (
                  <Search className="h-3.5 w-3.5" />
                )}
                <span>{translate("搜索")}</span>
              </button>
            </form>

            {/* Horizontal candidate strip with automatic batched scoring, wheel scroll & chevrons */}
            {searching ? (
              <div className="flex h-[82px] items-center justify-center gap-2 text-xs text-white/60">
                <Loader2 className="h-4 w-4 animate-spin" />
              </div>
            ) : displayedCandidates.length === 0 ? (
              <div className="flex h-[82px] items-center justify-center text-xs text-white/55">
                {searchedOnce ? translate("无匹配结果") : ''}
              </div>
            ) : (
              <div className="group/cand relative">
                <div
                  ref={candidatesScrollRef}
                  onScroll={updateScrollState}
                  onWheel={(e) => {
                    const el = candidatesScrollRef.current;
                    if (!el) return;
                    const delta = Math.abs(e.deltaY) >= Math.abs(e.deltaX) ? e.deltaY : e.deltaX;
                    if (delta !== 0) {
                      e.preventDefault();
                      e.stopPropagation();
                      el.scrollLeft += delta;
                    }
                  }}
                  className="no-scrollbar flex gap-2 overflow-x-auto scroll-smooth pb-0.5"
                >
                  {displayedCandidates.map((cand) => {
                    const key = candidateKey(cand);
                    const selected = selectedCandidateKey === key;
                    const info = inspections[key];
                    const loading = inspectingKeys.has(key);
                    const failed = Boolean(info?.error);
                    const isWord = info ? info.hasWordSync : Boolean(cand.hasWordSync);
                    const scoreVal = info && !info.error ? info.score : null;
                    const transLabel = info?.translationLanguage || (cand.hasTranslation ? translate("译") : null);
                    const cardTitle =
                      cand.matchedTitle?.trim() ||
                      cand.title?.trim() ||
                      searchTitle.trim() ||
                      displayTrack.displayTitle ||
                      displayTrack.title;
                    const cardArtist =
                      cand.matchedArtist?.trim() ||
                      cand.artist?.trim() ||
                      searchArtist.trim() ||
                      displayTrack.artist ||
                      '';
                    const sourceLabel = formatLyricSourceName(cand.source, sourceNames);

                    return (
                      <div
                        key={key}
                        role="button"
                        tabIndex={0}
                        onClick={() => void handleSelectCandidate(cand)}
                        onKeyDown={(e) => {
                          if (e.key === 'Enter' || e.key === ' ') {
                            e.preventDefault();
                            void handleSelectCandidate(cand);
                          }
                        }}
                        className={`w-[228px] shrink-0 cursor-pointer rounded-2xl border p-2.5 text-left transition-all ${
                          selected
                            ? 'border-white/45 bg-white/[0.16]'
                            : 'border-white/[0.1] bg-white/[0.05] hover:border-white/25 hover:bg-white/[0.1]'
                        }`}
                      >
                        <div className="flex items-center justify-between gap-2">
                          <span className="truncate text-xs font-medium text-white">
                            {cardTitle}
                          </span>
                          {loading ? (
                            <Loader2 className="h-3 w-3 shrink-0 animate-spin text-white/70" />
                          ) : selected ? (
                            <Check className="h-3.5 w-3.5 shrink-0 text-white" />
                          ) : scoreVal != null ? (
                            <span className="shrink-0 rounded-full bg-white/[0.14] px-1.5 py-0.5 text-[10px] font-semibold tabular-nums text-white/90">
                              {Math.round(scoreVal)}
                            </span>
                          ) : null}
                        </div>

                        {cardArtist && (
                          <div className="mt-0.5 truncate text-[11px] text-white/60">
                            {cardArtist}
                          </div>
                        )}

                        <div className="mt-1.5 flex items-center gap-1.5 text-[10px] text-white/55">
                          <span className="truncate">{sourceLabel}</span>
                          {!failed && isWord && (
                            <span className="shrink-0 rounded bg-white/[0.12] px-1 py-0.5 text-white/80">
                              
                              {translate("逐字")}
                            </span>
                          )}
                          {!failed && !isWord && info && (
                            <span className="shrink-0 rounded bg-white/[0.08] px-1 py-0.5 text-white/65">
                              
                              {translate("逐行")}
                            </span>
                          )}
                          {!failed && transLabel && (
                            <span className="shrink-0 rounded bg-white/[0.12] px-1 py-0.5 text-white/80">
                              {transLabel}
                            </span>
                          )}
                          {info?.durationDeltaSec != null && (
                            <span className="ml-auto shrink-0 tabular-nums text-white/55">
                              ±{info.durationDeltaSec.toFixed(1)}s
                            </span>
                          )}
                          {failed && (
                            <span className="ml-auto shrink-0 text-rose-400">{translate("重试")}</span>
                          )}
                        </div>
                      </div>
                    );
                  })}
                </div>

                {scrollState.left && (
                  <button
                    type="button"
                    aria-label={translate("向左滚动候选")}
                    onClick={() =>
                      candidatesScrollRef.current?.scrollBy({ left: -472, behavior: 'smooth' })
                    }
                    className="absolute left-1 top-1/2 z-10 flex h-7 w-7 -translate-y-1/2 items-center justify-center rounded-full border border-white/20 bg-zinc-900/90 text-white opacity-0 shadow-lg backdrop-blur-md transition-opacity hover:bg-zinc-800 group-hover/cand:opacity-100 focus:opacity-100"
                  >
                    <ChevronLeft className="h-4 w-4" />
                  </button>
                )}

                {scrollState.right && (
                  <button
                    type="button"
                    aria-label={translate("向右滚动候选")}
                    onClick={() =>
                      candidatesScrollRef.current?.scrollBy({ left: 472, behavior: 'smooth' })
                    }
                    className="absolute right-1 top-1/2 z-10 flex h-7 w-7 -translate-y-1/2 items-center justify-center rounded-full border border-white/20 bg-zinc-900/90 text-white opacity-0 shadow-lg backdrop-blur-md transition-opacity hover:bg-zinc-800 group-hover/cand:opacity-100 focus:opacity-100"
                  >
                    <ChevronRight className="h-4 w-4" />
                  </button>
                )}
              </div>
            )}

            {/* Footer */}
            <div className="flex items-center justify-between gap-3">
              <div className="min-w-0 flex-1 truncate text-[11px]">
                {errorMessage ? (
                  <span className="text-rose-400">{translate(errorMessage.key, errorMessage.params)}</span>
                ) : inspectingKeys.size > 0 ? (
                  <span className="text-white/50">{translate("评分中…")}</span>
                ) : null}
              </div>
              <div className="flex shrink-0 items-center gap-1.5">
                <button
                  type="button"
                  disabled={applyingCandidate}
                  onClick={handleClose}
                  className="h-7 rounded-full px-3 text-[11px] font-medium text-white/75 transition-colors hover:bg-white/[0.1] hover:text-white disabled:opacity-40"
                >
                  
                  {translate("取消")}
                </button>
                <button
                  type="button"
                  disabled={!selectedCandidateKey || applyingCandidate}
                  onClick={() => void handleApplyCandidate()}
                  className="inline-flex h-7 items-center gap-1 rounded-full bg-white px-3.5 text-[11px] font-semibold text-zinc-950 transition-opacity hover:bg-white/90 disabled:opacity-35"
                >
                  {applyingCandidate ? (
                    <Loader2 className="h-3 w-3 animate-spin" />
                  ) : (
                    <Check className="h-3 w-3 stroke-[2.5]" />
                  )}
                  <span>{translate("应用此歌词")}</span>
                </button>
              </div>
            </div>
          </div>
        )}
      </div>
    </div>
  );
};
