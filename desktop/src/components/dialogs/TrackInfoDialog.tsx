import { t as translate, useT, type MessageKey } from '../../i18n';
import { GENERIC_ERROR_KEY } from '../../i18n/keys';
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  Check,
  ChevronRight,
  Copy,
  Disc3,
  Edit3,
  Hash,
  ImagePlus,
  Loader2,
  Music,
  Plus,
  Search,
  Trash2,
  User,
  X,
} from 'lucide-react';
import { displayAlbumName, displayArtistName, isUnknownArtistName } from '../../core/unknownValues';
import { useRetainedValue } from '../../hooks/usePresence';
import { Modal } from '../common/Modal';
import {
  apiCreateLocalCatalogAlbum,
  apiCreateLocalCatalogArtist,
  apiGetCatalogTrack,
  apiSearchLocalCatalogAlbums,
  apiSearchLocalCatalogArtists,
  apiUpdateTrack,
  apiUploadCatalogCover,
  normalizeIpcError,
} from '../../lib/ipc';
import {
  formatFileSize,
  formatTime,
  formatTrackInfoForCopy,
  getSourceFullName,
  LANGUAGE_PILLS,
  resolveMediaUrl,
} from '../../lib/media';
import { useAuthStore } from '../../stores/authStore';
import { useLibraryStore } from '../../stores/libraryStore';
import { useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { showToast } from '../../stores/toastStore';
import { resolveAndOpenArtist } from '../../lib/menuBuilders';
import type {
  CatalogArtistCredit,
  CatalogEntityCandidate,
  CatalogTrackDetail,
  UnifiedTrack,
} from '../../types/ipc';

export interface TrackInfoDialogProps {
  track: UnifiedTrack | null;
  initialEditing?: boolean;
  onClose: () => void;
  onTrackUpdated?: (track: UnifiedTrack) => void;
}

const EDIT_LANGUAGE_OPTIONS = LANGUAGE_PILLS.filter((p) => p.value !== '');
const MAX_COVER_BYTES = 10 * 1024 * 1024;
const ALLOWED_COVER_TYPES = new Set(['image/jpeg', 'image/jpg', 'image/png', 'image/webp']);
const CONFLICT_SAVE_ERROR_KEY: MessageKey = '曲目已被其他设备修改，已自动刷新最新数据，请确认后重新保存';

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

interface PendingCover {
  bytes: Uint8Array;
  mimeType: string;
  previewUrl: string;
}

function getLanguageLabel(lang: string | null | undefined): string {
  if (!lang) return translate("未标注");
  const found = LANGUAGE_PILLS.find((p) => p.value === lang);
  return found ? translate(found.label) : lang;
}

function isLocalTrack(detail: CatalogTrackDetail | null, track: UnifiedTrack): boolean {
  if (detail) {
    return detail.source === 'local' || detail.id.startsWith('trk_loc_');
  }
  return track.source === 'local' || track.id.startsWith('trk_loc_');
}

export const TrackInfoDialog: React.FC<TrackInfoDialogProps> = ({
  track,
  initialEditing = false,
  onClose,
  onTrackUpdated,
}) => {
  const translate = useT();
  const user = useAuthStore((s) => s.user);
  const isAdmin = user?.role === 'admin';

  const openAlbum = useNavStore((s) => s.openAlbum);
  const syncPlayerTrack = usePlayerStore((s) => s.syncTrackMetadata);
  const syncLibraryTrack = useLibraryStore((s) => s.syncTrackMetadata);

  const [copiedKey, setCopiedKey] = useState<'info' | 'id' | null>(null);
  const [editing, setEditing] = useState(false);

  // Hydrated catalog detail & optimistic concurrency state
  const [detail, setDetail] = useState<CatalogTrackDetail | null>(null);
  const [loadingDetail, setLoadingDetail] = useState(false);
  const [readVersion, setReadVersion] = useState(0);

  // Editable fields
  const [titleInput, setTitleInput] = useState('');
  const [languageInput, setLanguageInput] = useState('');

  // Structured artist relation editor
  const [selectedArtists, setSelectedArtists] = useState<CatalogEntityCandidate[]>([]);
  const [initialArtistKeys, setInitialArtistKeys] = useState<string[]>([]);
  const [artistPickerOpen, setArtistPickerOpen] = useState(false);
  const [artistQuery, setArtistQuery] = useState('');
  const [artistResults, setArtistResults] = useState<CatalogEntityCandidate[]>([]);
  const [artistSearching, setArtistSearching] = useState(false);
  const [creatingArtistName, setCreatingArtistName] = useState('');
  const [creatingArtistOpen, setCreatingArtistOpen] = useState(false);

  // Structured album relation editor
  const [selectedAlbum, setSelectedAlbum] = useState<CatalogEntityCandidate | null>(null);
  const [initialAlbumId, setInitialAlbumId] = useState<string | null>(null);
  const [albumCleared, setAlbumCleared] = useState(false);
  const [albumPickerOpen, setAlbumPickerOpen] = useState(false);
  const [albumQuery, setAlbumQuery] = useState('');
  const [albumResults, setAlbumResults] = useState<CatalogEntityCandidate[]>([]);
  const [albumSearching, setAlbumSearching] = useState(false);
  const [creatingAlbumTitle, setCreatingAlbumTitle] = useState('');
  const [creatingAlbumOpen, setCreatingAlbumOpen] = useState(false);

  const [creatingEntity, setCreatingEntity] = useState(false);

  // Cover editing state
  const [pendingCover, setPendingCover] = useState<PendingCover | null>(null);
  const [uploadedCoverRef, setUploadedCoverRef] = useState<string | null>(null);
  const [removeCover, setRemoveCover] = useState(false);
  const fileInputRef = useRef<HTMLInputElement | null>(null);

  const [saving, setSaving] = useState(false);
  const [saveError, setSaveError] = useState<ErrorNotice | null>(null);

  // Cleanup object URL for pending cover preview
  useEffect(() => {
    return () => {
      if (pendingCover?.previewUrl) {
        URL.revokeObjectURL(pendingCover.previewUrl);
      }
    };
  }, [pendingCover]);

  useEffect(() => {
    if (!track) return;
    setEditing(Boolean(initialEditing && isAdmin));
    setSaveError(null);
    setCopiedKey(null);
    setDetail(null);
    setTitleInput(track.title || '');
    setLanguageInput(track.language || '');
    setSelectedArtists([]);
    setInitialArtistKeys([]);
    setSelectedAlbum(null);
    setInitialAlbumId(null);
    setAlbumCleared(false);
    setArtistPickerOpen(false);
    setAlbumPickerOpen(false);
    setArtistQuery('');
    setAlbumQuery('');
    setCreatingArtistOpen(false);
    setCreatingAlbumOpen(false);
    setCreatingArtistName('');
    setCreatingAlbumTitle('');
    setPendingCover(null);
    setUploadedCoverRef(null);
    setRemoveCover(false);
  }, [track, initialEditing, isAdmin]);

  // Fetch authoritative catalog detail when editing
  useEffect(() => {
    if (!track || !editing || !isAdmin) return;
    let cancelled = false;
    setLoadingDetail(true);
    setSaveError((prev) => (prev?.key === CONFLICT_SAVE_ERROR_KEY ? prev : null));

    void apiGetCatalogTrack(track.id)
      .then((loaded) => {
        if (cancelled) return;
        setDetail(loaded);
        setTitleInput(loaded.title || track.title || '');
        setLanguageInput(loaded.language || '');

        const local = loaded.source === 'local' || loaded.id.startsWith('trk_loc_');
        const canRel = local || Boolean(loaded.cataloged);
        if (canRel) {
          const seededArtists: CatalogEntityCandidate[] = [];
          if (Array.isArray(loaded.artists) && loaded.artists.length > 0) {
            loaded.artists.forEach((credit, index) => {
              const cid = credit.id?.trim() || '';
              if (cid && (!local || cid.startsWith('art_loc_'))) {
                seededArtists.push({
                  id: cid,
                  name: credit.name || cid,
                  source: credit.source || loaded.source || 'local',
                });
              } else if (!local && credit.name?.trim()) {
                seededArtists.push({
                  id: `keep:${index}`,
                  name: credit.name.trim(),
                  source: credit.source || loaded.source || 'external',
                  keepIndex: index,
                });
              }
            });
          }
          if (
            seededArtists.length === 0 &&
            loaded.artistId &&
            (!local || loaded.artistId.startsWith('art_loc_'))
          ) {
            seededArtists.push({
              id: loaded.artistId,
              name: loaded.artist || loaded.artistId,
              source: loaded.source || 'local',
            });
          }
          setSelectedArtists(seededArtists);
          setInitialArtistKeys(seededArtists.map((a) => a.id));

          const seededAlbum =
            loaded.albumId && (!local || loaded.albumId.startsWith('alb_loc_'))
              ? {
                  id: loaded.albumId,
                  name: loaded.album || loaded.albumId,
                  source: loaded.source || 'local',
                }
              : null;
          setSelectedAlbum(seededAlbum);
          setInitialAlbumId(seededAlbum?.id ?? null);
          setAlbumCleared(false);
        }
      })
      .catch((err) => {
        if (cancelled) return;
        setSaveError(errorNotice(err, "加载曲目详情失败"));
      })
      .finally(() => {
        if (!cancelled) setLoadingDetail(false);
      });

    return () => {
      cancelled = true;
    };
  }, [track, editing, isAdmin, readVersion, translate]);

  // Debounced local artist search
  useEffect(() => {
    if (!editing || !artistPickerOpen) return;
    let cancelled = false;
    setArtistSearching(true);
    const timer = window.setTimeout(() => {
      void apiSearchLocalCatalogArtists(artistQuery)
        .then((rows) => {
          if (!cancelled) setArtistResults(rows);
        })
        .catch(() => {
          if (!cancelled) setArtistResults([]);
        })
        .finally(() => {
          if (!cancelled) setArtistSearching(false);
        });
    }, artistQuery.trim() ? 200 : 0);

    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [editing, artistPickerOpen, artistQuery]);

  // Debounced local album search
  useEffect(() => {
    if (!editing || !albumPickerOpen) return;
    let cancelled = false;
    setAlbumSearching(true);
    const timer = window.setTimeout(() => {
      void apiSearchLocalCatalogAlbums(albumQuery)
        .then((rows) => {
          if (!cancelled) setAlbumResults(rows);
        })
        .catch(() => {
          if (!cancelled) setAlbumResults([]);
        })
        .finally(() => {
          if (!cancelled) setAlbumSearching(false);
        });
    }, albumQuery.trim() ? 200 : 0);

    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [editing, albumPickerOpen, albumQuery]);

  const open = track !== null;
  const displayTrack = useRetainedValue(track);

  const artistRefs = useMemo(() => {
    if (!displayTrack) return [];
    const isUnknown = isUnknownArtistName;
    if (displayTrack.artists && displayTrack.artists.length > 0) {
      const normalized = displayTrack.artists
        .map((ref) => ({
          id: ref.id || (displayTrack.artists!.length === 1 ? displayTrack.artistId ?? '' : ''),
          name: (ref.name || '').trim(),
          source: ref.source || displayTrack.source,
        }))
        .filter((ref) => !isUnknown(ref.name));
      if (normalized.length > 0) return normalized;
    }
    const fallbackName = (displayTrack.artist || '').trim();
    if (!isUnknown(fallbackName)) {
      return [{ id: displayTrack.artistId ?? '', name: fallbackName, source: displayTrack.source }];
    }
    return [];
  }, [displayTrack]);

  const handlePickCoverFile = useCallback(async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file) return;
    const mime = (file.type || 'image/jpeg').toLowerCase();
    if (!ALLOWED_COVER_TYPES.has(mime)) {
      setSaveError({ key: "仅支持 JPG、PNG 或 WebP 格式的封面图片" });
      return;
    }
    if (file.size === 0 || file.size > MAX_COVER_BYTES) {
      setSaveError({ key: "封面图片大小不能超过 10 MB" });
      return;
    }
    const buffer = await file.arrayBuffer();
    const previewUrl = URL.createObjectURL(file);
    setPendingCover({
      bytes: new Uint8Array(buffer),
      mimeType: mime === 'image/jpg' ? 'image/jpeg' : mime,
      previewUrl,
    });
    setUploadedCoverRef(null);
    setRemoveCover(false);
    setSaveError(null);
  }, []);

  const handleCreateArtist = async () => {
    const trimmed = creatingArtistName.trim();
    if (!trimmed || creatingEntity) return;
    setCreatingEntity(true);
    setSaveError(null);
    try {
      const created = await apiCreateLocalCatalogArtist(trimmed);
      setSelectedArtists((prev) =>
        prev.some((a) => a.id === created.id) ? prev : [...prev, created]
      );
      setCreatingArtistName('');
      setCreatingArtistOpen(false);
      setArtistQuery('');
    } catch (err) {
      setSaveError(errorNotice(err, "新建歌手失败"));
    } finally {
      setCreatingEntity(false);
    }
  };

  const handleCreateAlbum = async () => {
    const trimmed = creatingAlbumTitle.trim();
    if (!trimmed || creatingEntity) return;
    setCreatingEntity(true);
    setSaveError(null);
    try {
      const firstLocalArtist = selectedArtists.find((a) => a.id.startsWith('art_loc_'))?.id ?? null;
      const created = await apiCreateLocalCatalogAlbum(trimmed, firstLocalArtist);
      setSelectedAlbum(created);
      setAlbumCleared(false);
      setCreatingAlbumTitle('');
      setCreatingAlbumOpen(false);
      setAlbumPickerOpen(false);
      setAlbumQuery('');
    } catch (err) {
      setSaveError(errorNotice(err, "新建专辑失败"));
    } finally {
      setCreatingEntity(false);
    }
  };

  if (!displayTrack) return null;

  const activeTrack = displayTrack;
  const local = isLocalTrack(detail, activeTrack);
  const canEditRelations = local || Boolean(detail?.cataloged);
  const coverUrl = resolveMediaUrl(activeTrack.coverUrl);
  const editCoverPreview = pendingCover
    ? pendingCover.previewUrl
    : removeCover
      ? null
      : resolveMediaUrl(detail?.coverUrl ?? activeTrack.coverUrl);
  const canRemoveCover =
    !pendingCover &&
    !removeCover &&
    (local
      ? Boolean(detail?.coverUrl ?? activeTrack.coverUrl)
      : Boolean(detail?.customCover || detail?.coverUrl || activeTrack.coverUrl));

  const copyText = async (text: string, key: 'info' | 'id') => {
    try {
      await navigator.clipboard.writeText(text);
      setCopiedKey(key);
      window.setTimeout(() => setCopiedKey((prev) => (prev === key ? null : prev)), 1800);
    } catch {
      // ignore clipboard errors
    }
  };

  const handleCopyInfo = () => {
    void copyText(formatTrackInfoForCopy(activeTrack, translate), 'info');
  };

  const handleCopyId = () => {
    void copyText(activeTrack.id, 'id');
  };

  const handleJumpArtist = (target: { id?: string | null; name?: string | null; source?: string | null }) => {
    onClose();
    void resolveAndOpenArtist(target);
  };

  const handleJumpAlbum = (albumId: string) => {
    onClose();
    useNavStore.getState().setQueueDrawerOpen(false);
    usePlayerStore.getState().setStageOpen(false);
    openAlbum(albumId);
  };

  const handleSaveEdit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!detail || saving || creatingEntity) return;
    const trimmedTitle = titleInput.trim();
    if (!trimmedTitle) {
      setSaveError({ key: "歌曲标题不能为空" });
      return;
    }

    setSaving(true);
    setSaveError(null);
    try {
      let resolvedCoverRef: string | null = null;
      const updateCoverRef = pendingCover !== null || removeCover;
      if (pendingCover) {
        if (uploadedCoverRef) {
          resolvedCoverRef = uploadedCoverRef;
        } else {
          resolvedCoverRef = await apiUploadCatalogCover(pendingCover.bytes, pendingCover.mimeType);
          setUploadedCoverRef(resolvedCoverRef);
        }
      }

      const cleanLang = languageInput.trim() || null;
      const baseLang = detail.language?.trim() || null;
      const updateLanguage = cleanLang !== baseLang;

      const newArtistKeys = selectedArtists.map((a) => a.id);
      const artistChanged =
        canEditRelations &&
        (newArtistKeys.length !== initialArtistKeys.length ||
          newArtistKeys.some((k, idx) => k !== initialArtistKeys[idx]));
      const hasKeepIndex = selectedArtists.some((a) => a.keepIndex != null);

      const albumChanged =
        canEditRelations &&
        ((selectedAlbum !== null && selectedAlbum.id !== initialAlbumId) ||
          (albumCleared && initialAlbumId !== null));

      const titleChanged = trimmedTitle !== (detail.title || '');

      // Avoid sending an empty write if nothing actually changed
      if (
        !titleChanged &&
        !artistChanged &&
        !albumChanged &&
        !updateLanguage &&
        !updateCoverRef
      ) {
        if (initialEditing) onClose();
        else setEditing(false);
        return;
      }

      let artistIds: string[] | undefined;
      let artistCredits: CatalogArtistCredit[] | undefined;
      if (artistChanged) {
        if (hasKeepIndex) {
          artistCredits = selectedArtists.map((a) =>
            a.keepIndex != null ? { keepIndex: a.keepIndex } : { id: a.id }
          );
        } else {
          artistIds = selectedArtists.map((a) => a.id);
        }
      }

      const updated = await apiUpdateTrack({
        id: detail.id,
        expectedUpdatedAt: detail.updatedAt,
        title: titleChanged ? trimmedTitle : undefined,
        artistIds,
        artistCredits,
        albumId: albumChanged ? selectedAlbum?.id ?? null : undefined,
        updateAlbumId: albumChanged,
        language: cleanLang,
        updateLanguage,
        coverRef: updateCoverRef ? resolvedCoverRef : undefined,
        updateCoverRef,
      });

      syncPlayerTrack(updated);
      syncLibraryTrack(updated);
      onTrackUpdated?.(updated);
      showToast('success', "歌曲信息已更新");
      if (initialEditing) {
        onClose();
      } else {
        setEditing(false);
      }
    } catch (err) {
      const normalized = normalizeIpcError(err);
      if (normalized.status === 409 || normalized.code?.includes('CONFLICT')) {
        setSaveError({ key: CONFLICT_SAVE_ERROR_KEY });
        setReadVersion((v) => v + 1);
      } else {
        setSaveError(errorNotice(err, "保存歌曲信息失败"));
      }
    } finally {
      setSaving(false);
    }
  };

  const replayGainSummary = (() => {
    const parts: string[] = [];
    if (activeTrack.trackGainDb != null) {
      parts.push(translate("增益 {p0}{p1} dB", { p0: (activeTrack.trackGainDb >= 0 ? '+' : ''), p1: (activeTrack.trackGainDb.toFixed(1)) }));
    }
    if (activeTrack.trackPeak != null) {
      parts.push(translate("峰值 {p0}", { p0: (activeTrack.trackPeak.toFixed(2)) }));
    }
    return parts.length > 0 ? parts.join(' / ') : translate("无");
  })();

  return (
    <Modal
      open={open}
      onClose={onClose}
      ariaLabel={editing ? translate("编辑歌曲信息") : translate("歌曲信息")}
      maxWidthClassName={editing ? 'max-w-[560px]' : 'max-w-[460px]'}
      zIndexClassName="z-[110]"
      hideCloseButton
      busy={saving || creatingEntity}
      panelClassName={`relative w-full ${
        editing ? 'max-w-[560px]' : 'max-w-[460px]'
      } rounded-[22px] border border-ft-border-strong bg-ft-popover shadow-ft-popover outline-none backdrop-blur-xl overflow-hidden flex flex-col max-h-[86vh]`}
    >
      {/* Header */}
      <div className="flex items-center justify-between border-b border-ft-border px-5 py-3.5 shrink-0">
        <div className="flex items-center gap-2 min-w-0">
          <h2 className="font-display text-ft-body font-semibold text-ft-primary truncate">
            {editing ? translate("编辑歌曲信息") : translate("歌曲信息")}
          </h2>
          {editing && loadingDetail && (
            <Loader2 className="w-3.5 h-3.5 animate-spin text-ft-muted shrink-0" />
          )}
        </div>
        <button
          type="button"
          onClick={onClose}
          disabled={saving || creatingEntity}
          aria-label={translate("关闭")}
          className="h-7 w-7 rounded-full flex items-center justify-center text-ft-secondary hover:text-ft-primary hover:bg-ft-hover transition-colors disabled:opacity-40"
        >
          <X className="w-4 h-4" />
        </button>
      </div>

      <div className="flex-1 overflow-y-auto px-5 py-4">
        {!editing ? (
          <div className="space-y-4">
            {/* Track Summary Header */}
            <div className="flex items-center gap-3.5">
              <div className="w-14 h-14 rounded-xl bg-ft-elevated overflow-hidden shrink-0 border border-ft-border flex items-center justify-center">
                {coverUrl ? (
                  <img
                    src={coverUrl}
                    alt={activeTrack.displayTitle || activeTrack.title}
                    className="w-full h-full object-cover"
                  />
                ) : (
                  <Music className="w-6 h-6 text-ft-muted" />
                )}
              </div>
              <div className="min-w-0 flex-1">
                <div className="text-ft-body font-semibold text-ft-primary truncate">
                  {activeTrack.displayTitle || activeTrack.title}
                </div>
                <div className="text-ft-nav text-ft-secondary truncate mt-0.5">
                  {displayArtistName(activeTrack.artist, translate("未知歌手"))}
                </div>
              </div>
            </div>

            {/* Metadata list */}
            <dl className="space-y-2.5 text-ft-nav">
              <div className="flex items-start justify-between gap-4">
                <dt className="text-ft-meta text-ft-secondary shrink-0 pt-0.5">{translate("歌手")}</dt>
                <dd className="flex flex-wrap justify-end gap-1.5 min-w-0">
                  {artistRefs.length > 0 ? (
                    artistRefs.map((ref, idx) => (
                      <button
                        key={`${ref.id || ref.name}_${idx}`}
                        type="button"
                        onClick={() => handleJumpArtist(ref)}
                        className="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-full bg-ft-input hover:bg-ft-hover text-ft-meta text-ft-primary transition-colors"
                      >
                        <User className="w-3 h-3 text-ft-secondary" />
                        <span>{ref.name}</span>
                        <ChevronRight className="w-3 h-3 text-ft-secondary" />
                      </button>
                    ))
                  ) : (
                    <span className="text-ft-meta text-ft-primary">{translate("未知歌手")}</span>
                  )}
                </dd>
              </div>

              <div className="flex items-center justify-between gap-4">
                <dt className="text-ft-meta text-ft-secondary shrink-0">{translate("专辑")}</dt>
                <dd className="min-w-0 text-right">
                  {activeTrack.albumId ? (
                    <button
                      type="button"
                      onClick={() => handleJumpAlbum(activeTrack.albumId!)}
                      className="inline-flex items-center gap-1 text-ft-meta text-ft-primary hover:underline"
                    >
                      <Disc3 className="w-3.5 h-3.5 text-ft-secondary shrink-0" />
                      <span className="truncate max-w-[260px]">{displayAlbumName(activeTrack.album, translate("未知专辑"))}</span>
                      <ChevronRight className="w-3.5 h-3.5 text-ft-secondary shrink-0" />
                    </button>
                  ) : (
                    <span className="text-ft-meta text-ft-primary">{activeTrack.album || '—'}</span>
                  )}
                </dd>
              </div>

              <div className="flex items-center justify-between gap-4">
                <dt className="text-ft-meta text-ft-secondary shrink-0">{translate("曲库来源")}</dt>
                <dd className="text-ft-meta text-ft-primary">{getSourceFullName(activeTrack.source)}</dd>
              </div>

              <div className="flex items-center justify-between gap-4">
                <dt className="text-ft-meta text-ft-secondary shrink-0">{translate("语种")}</dt>
                <dd className="text-ft-meta text-ft-primary">{getLanguageLabel(activeTrack.language)}</dd>
              </div>

              <div className="flex items-center justify-between gap-4">
                <dt className="text-ft-meta text-ft-secondary shrink-0">{translate("音频参数")}</dt>
                <dd className="text-ft-meta text-ft-primary tabular-nums text-right">
                  {[
                    activeTrack.duration ? formatTime(activeTrack.duration) : null,
                    activeTrack.mimeType || (activeTrack.mediaType === 'audio' ? 'Audio' : 'Video'),
                    activeTrack.fileSize ? formatFileSize(activeTrack.fileSize) : null,
                  ]
                    .filter(Boolean)
                    .join(' · ')}
                </dd>
              </div>

              {(activeTrack.trackNumber != null || activeTrack.discNumber != null) && (
                <div className="flex items-center justify-between gap-4">
                  <dt className="text-ft-meta text-ft-secondary shrink-0">{translate("音轨序号")}</dt>
                  <dd className="text-ft-meta text-ft-primary tabular-nums">
                    {activeTrack.discNumber != null ? `Disc ${activeTrack.discNumber} · ` : ''}
                    {activeTrack.trackNumber != null ? `#${activeTrack.trackNumber}` : '—'}
                  </dd>
                </div>
              )}

              <div className="flex items-center justify-between gap-4">
                <dt className="text-ft-meta text-ft-secondary shrink-0">ReplayGain</dt>
                <dd className="text-ft-meta text-ft-primary tabular-nums">{replayGainSummary}</dd>
              </div>
            </dl>

            <div className="h-px bg-ft-border" role="separator" />

            {/* Action Area */}
            <div className="flex flex-col gap-1.5">
              <button
                type="button"
                onClick={handleCopyInfo}
                className="w-full h-10 px-3.5 rounded-xl bg-ft-input hover:bg-ft-hover flex items-center justify-between text-ft-body text-ft-primary transition-colors"
              >
                <span className="flex items-center gap-2.5">
                  <Copy className="w-4 h-4 text-ft-secondary" />
                  <span>{translate("复制歌曲信息")}</span>
                </span>
                {copiedKey === 'info' && (
                  <span className="text-ft-meta text-ft-secondary flex items-center gap-1">
                    <Check className="w-3.5 h-3.5" />  {translate("已复制")}
                  </span>
                )}
              </button>

              <button
                type="button"
                onClick={handleCopyId}
                className="w-full h-10 px-3.5 rounded-xl bg-ft-input hover:bg-ft-hover flex items-center justify-between text-ft-body text-ft-primary transition-colors"
              >
                <span className="flex items-center gap-2.5">
                  <Hash className="w-4 h-4 text-ft-secondary" />
                  <span>{translate("复制歌曲 ID")}</span>
                </span>
                <span className="text-ft-meta text-ft-muted font-mono truncate max-w-[170px]">
                  {copiedKey === 'id' ? translate("已复制") : activeTrack.id}
                </span>
              </button>

              {isAdmin && (
                <button
                  type="button"
                  onClick={() => {
                    setSaveError(null);
                    setEditing(true);
                  }}
                  className="w-full h-10 px-3.5 rounded-xl bg-ft-input hover:bg-ft-hover flex items-center justify-between text-ft-body text-ft-primary transition-colors"
                >
                  <span className="flex items-center gap-2.5">
                    <Edit3 className="w-4 h-4 text-ft-secondary" />
                    <span>{translate("编辑歌曲信息")}</span>
                  </span>
                  <span className="text-ft-meta text-ft-muted">{translate("管理员")}</span>
                </button>
              )}
            </div>
          </div>
        ) : loadingDetail && !detail ? (
          <div className="flex items-center justify-center gap-2 py-12 text-ft-nav text-ft-secondary">
            <Loader2 className="w-4 h-4 animate-spin" />
            <span>{translate("正在读取曲目编辑信息…")}</span>
          </div>
        ) : (
          /* Full Admin Edit Track Form (parity with Android CatalogEditDialogs.kt) */
          <form onSubmit={(e) => void handleSaveEdit(e)} className="space-y-4">
            {/* Cover editor */}
            <div className="flex items-center gap-3.5">
              <div className="relative h-16 w-16 shrink-0 overflow-hidden rounded-xl border border-ft-border bg-ft-elevated flex items-center justify-center">
                {editCoverPreview ? (
                  <img
                    src={editCoverPreview}
                    alt={titleInput || activeTrack.title}
                    className="h-full w-full object-cover"
                  />
                ) : (
                  <Disc3 className="h-6 w-6 text-ft-muted" />
                )}
              </div>
              <div className="min-w-0 flex-1 space-y-1.5">
                <div className="text-ft-meta text-ft-secondary">{translate("曲目封面")}</div>
                <div className="flex flex-wrap items-center gap-2">
                  <input
                    ref={fileInputRef}
                    type="file"
                    accept="image/jpeg,image/png,image/webp"
                    onChange={(e) => void handlePickCoverFile(e)}
                    className="hidden"
                  />
                  <button
                    type="button"
                    disabled={saving || !detail}
                    onClick={() => fileInputRef.current?.click()}
                    className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-ft-border-strong bg-ft-input px-3 text-ft-meta font-medium text-ft-primary transition-colors hover:bg-ft-hover disabled:opacity-45"
                  >
                    <ImagePlus className="h-3.5 w-3.5 text-ft-secondary" />
                    <span>{translate("更换封面")}</span>
                  </button>
                  {pendingCover ? (
                    <button
                      type="button"
                      disabled={saving}
                      onClick={() => {
                        setPendingCover(null);
                        setUploadedCoverRef(null);
                      }}
                      className="h-8 rounded-lg px-2.5 text-ft-meta text-ft-secondary hover:bg-ft-hover hover:text-ft-primary"
                    >
                      
                      {translate("撤销更换")}
                    </button>
                  ) : removeCover ? (
                    <button
                      type="button"
                      disabled={saving}
                      onClick={() => setRemoveCover(false)}
                      className="h-8 rounded-lg px-2.5 text-ft-meta text-ft-secondary hover:bg-ft-hover hover:text-ft-primary"
                    >
                      
                      {translate("撤销移除")}
                    </button>
                  ) : canRemoveCover ? (
                    <button
                      type="button"
                      disabled={saving || !detail}
                      onClick={() => setRemoveCover(true)}
                      className="inline-flex h-8 items-center gap-1 rounded-lg px-2.5 text-ft-meta text-rose-500 hover:bg-rose-500/10"
                    >
                      <Trash2 className="h-3.5 w-3.5" />
                      <span>{translate("移除封面")}</span>
                    </button>
                  ) : null}
                </div>
              </div>
            </div>

            {/* Title */}
            <div>
              <label className="block text-ft-meta text-ft-secondary mb-1.5">{translate("歌曲标题")}</label>
              <input
                type="text"
                maxLength={256}
                value={titleInput}
                onChange={(e) => {
                  setTitleInput(e.target.value);
                  setSaveError(null);
                }}
                disabled={saving || !detail}
                className="w-full h-10 px-3 rounded-xl bg-ft-input border border-ft-border-strong text-ft-body text-ft-primary focus:outline-none focus:border-ft-primary/40 disabled:opacity-50"
                required
              />
            </div>

            {/* Structured Artist & Album Relations */}
            {canEditRelations ? (
              <>
                {/* Artists */}
                <div className="space-y-2">
                  <div className="flex items-center justify-between">
                    <span className="text-ft-meta text-ft-secondary">{translate("歌手关联")}</span>
                    <button
                      type="button"
                      disabled={saving || !detail}
                      onClick={() => setArtistPickerOpen((v) => !v)}
                      className="inline-flex items-center gap-1 text-ft-meta font-medium text-ft-primary hover:underline disabled:opacity-45"
                    >
                      <Plus className="h-3.5 w-3.5" />
                      <span>{artistPickerOpen ? translate("收起选择") : translate("添加 / 搜索歌手")}</span>
                    </button>
                  </div>

                  <div className="flex flex-wrap gap-1.5 min-h-[34px] rounded-xl border border-ft-border bg-ft-input/60 px-2.5 py-2">
                    {selectedArtists.length === 0 ? (
                      <span className="text-ft-meta text-ft-muted self-center">{translate("未关联歌手")}</span>
                    ) : (
                      selectedArtists.map((artist) => (
                        <span
                          key={artist.id}
                          className="inline-flex items-center gap-1 rounded-full border border-ft-border-strong bg-ft-surface px-2.5 py-0.5 text-ft-meta text-ft-primary"
                        >
                          <User className="h-3 w-3 text-ft-secondary" />
                          <span>{artist.name}</span>
                          {artist.keepIndex != null && (
                            <span className="text-[10px] text-ft-muted">{translate("原源")}</span>
                          )}
                          <button
                            type="button"
                            disabled={saving}
                            onClick={() =>
                              setSelectedArtists((prev) => prev.filter((a) => a.id !== artist.id))
                            }
                            aria-label={translate("移除歌手 {p0}", { p0: (artist.name) })}
                            className="ml-0.5 rounded-full p-0.5 text-ft-muted hover:bg-ft-hover hover:text-ft-primary"
                          >
                            <X className="h-3 w-3" />
                          </button>
                        </span>
                      ))
                    )}
                  </div>

                  {artistPickerOpen && (
                    <div className="rounded-xl border border-ft-border-strong bg-ft-surface p-2.5 space-y-2">
                      <div className="flex items-center gap-1.5">
                        <div className="relative flex-1">
                          <Search className="pointer-events-none absolute left-2.5 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-ft-muted" />
                          <input
                            type="text"
                            value={artistQuery}
                            onChange={(e) => setArtistQuery(e.target.value)}
                            placeholder={translate("搜索本地歌手…")}
                            className="h-8 w-full rounded-lg border border-ft-border bg-ft-input pl-8 pr-2.5 text-ft-meta text-ft-primary outline-none focus:border-ft-primary/40"
                          />
                        </div>
                        <button
                          type="button"
                          onClick={() => {
                            setCreatingArtistOpen((v) => !v);
                            setCreatingArtistName(artistQuery.trim());
                          }}
                          className="inline-flex h-8 shrink-0 items-center gap-1 rounded-lg border border-ft-border bg-ft-input px-2.5 text-ft-meta text-ft-primary hover:bg-ft-hover"
                        >
                          <Plus className="h-3.5 w-3.5" />
                          <span>{translate("新建")}</span>
                        </button>
                      </div>

                      {creatingArtistOpen && (
                        <div className="flex items-center gap-1.5 rounded-lg bg-ft-elevated/70 p-2">
                          <input
                            type="text"
                            maxLength={256}
                            value={creatingArtistName}
                            onChange={(e) => setCreatingArtistName(e.target.value)}
                            placeholder={translate("输入新本地歌手名称")}
                            className="h-8 flex-1 rounded-lg border border-ft-border-strong bg-ft-input px-2.5 text-ft-meta text-ft-primary outline-none"
                          />
                          <button
                            type="button"
                            disabled={!creatingArtistName.trim() || creatingEntity}
                            onClick={() => void handleCreateArtist()}
                            className="h-8 rounded-lg bg-ft-accent px-3 text-ft-meta font-medium text-ft-accent-fg disabled:opacity-40"
                          >
                            {creatingEntity ? translate("创建中…") : translate("创建并添加")}
                          </button>
                        </div>
                      )}

                      <div className="max-h-36 overflow-y-auto space-y-0.5">
                        {artistSearching ? (
                          <div className="flex items-center justify-center py-4 text-ft-meta text-ft-muted">
                            <Loader2 className="mr-1.5 h-3.5 w-3.5 animate-spin" />
                            
                            {translate("搜索中…")}
                          </div>
                        ) : artistResults.length === 0 ? (
                          <div className="py-3 text-center text-ft-meta text-ft-muted">
                            
                            {translate("无匹配结果")}
                          </div>
                        ) : (
                          artistResults.map((cand) => {
                            const already = selectedArtists.some((a) => a.id === cand.id);
                            return (
                              <button
                                key={cand.id}
                                type="button"
                                onClick={() => {
                                  if (already) {
                                    setSelectedArtists((prev) =>
                                      prev.filter((a) => a.id !== cand.id)
                                    );
                                  } else {
                                    setSelectedArtists((prev) => [...prev, cand]);
                                  }
                                }}
                                className={`flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-left text-ft-meta transition-colors ${
                                  already
                                    ? 'bg-ft-active font-medium text-ft-primary'
                                    : 'text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
                                }`}
                              >
                                <span className="truncate">{cand.name}</span>
                                {already && <Check className="h-3.5 w-3.5 shrink-0 text-ft-primary" />}
                              </button>
                            );
                          })
                        )}
                      </div>
                    </div>
                  )}
                </div>

                {/* Album */}
                <div className="space-y-2">
                  <div className="flex items-center justify-between">
                    <span className="text-ft-meta text-ft-secondary">{translate("所属专辑")}</span>
                    <div className="flex items-center gap-3">
                      {selectedAlbum && (
                        <button
                          type="button"
                          disabled={saving}
                          onClick={() => {
                            setSelectedAlbum(null);
                            setAlbumCleared(true);
                          }}
                          className="text-ft-meta text-ft-muted hover:text-rose-500"
                        >
                          
                          {translate("清空")}
                        </button>
                      )}
                      <button
                        type="button"
                        disabled={saving || !detail}
                        onClick={() => setAlbumPickerOpen((v) => !v)}
                        className="inline-flex items-center gap-1 text-ft-meta font-medium text-ft-primary hover:underline disabled:opacity-45"
                      >
                        <Disc3 className="h-3.5 w-3.5" />
                        <span>{albumPickerOpen ? translate("收起选择") : translate("选择 / 更换专辑")}</span>
                      </button>
                    </div>
                  </div>

                  <div className="flex items-center gap-2 h-10 rounded-xl border border-ft-border bg-ft-input/60 px-3 text-ft-nav">
                    {selectedAlbum ? (
                      <>
                        <Disc3 className="h-4 w-4 shrink-0 text-ft-secondary" />
                        <span className="truncate text-ft-primary">{selectedAlbum.name}</span>
                        {selectedAlbum.subtitle && (
                          <span className="truncate text-ft-meta text-ft-muted">
                            · {selectedAlbum.subtitle}
                          </span>
                        )}
                      </>
                    ) : (
                      <span className="text-ft-meta text-ft-muted">{translate("未关联专辑")}</span>
                    )}
                  </div>

                  {albumPickerOpen && (
                    <div className="rounded-xl border border-ft-border-strong bg-ft-surface p-2.5 space-y-2">
                      <div className="flex items-center gap-1.5">
                        <div className="relative flex-1">
                          <Search className="pointer-events-none absolute left-2.5 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-ft-muted" />
                          <input
                            type="text"
                            value={albumQuery}
                            onChange={(e) => setAlbumQuery(e.target.value)}
                            placeholder={translate("搜索本地专辑…")}
                            className="h-8 w-full rounded-lg border border-ft-border bg-ft-input pl-8 pr-2.5 text-ft-meta text-ft-primary outline-none focus:border-ft-primary/40"
                          />
                        </div>
                        <button
                          type="button"
                          onClick={() => {
                            setCreatingAlbumOpen((v) => !v);
                            setCreatingAlbumTitle(albumQuery.trim());
                          }}
                          className="inline-flex h-8 shrink-0 items-center gap-1 rounded-lg border border-ft-border bg-ft-input px-2.5 text-ft-meta text-ft-primary hover:bg-ft-hover"
                        >
                          <Plus className="h-3.5 w-3.5" />
                          <span>{translate("新建")}</span>
                        </button>
                      </div>

                      {creatingAlbumOpen && (
                        <div className="flex items-center gap-1.5 rounded-lg bg-ft-elevated/70 p-2">
                          <input
                            type="text"
                            maxLength={256}
                            value={creatingAlbumTitle}
                            onChange={(e) => setCreatingAlbumTitle(e.target.value)}
                            placeholder={translate("输入新本地专辑名称")}
                            className="h-8 flex-1 rounded-lg border border-ft-border-strong bg-ft-input px-2.5 text-ft-meta text-ft-primary outline-none"
                          />
                          <button
                            type="button"
                            disabled={!creatingAlbumTitle.trim() || creatingEntity}
                            onClick={() => void handleCreateAlbum()}
                            className="h-8 rounded-lg bg-ft-accent px-3 text-ft-meta font-medium text-ft-accent-fg disabled:opacity-40"
                          >
                            {creatingEntity ? translate("创建中…") : translate("创建并选用")}
                          </button>
                        </div>
                      )}

                      <div className="max-h-36 overflow-y-auto space-y-0.5">
                        {albumSearching ? (
                          <div className="flex items-center justify-center py-4 text-ft-meta text-ft-muted">
                            <Loader2 className="mr-1.5 h-3.5 w-3.5 animate-spin" />
                            
                            {translate("搜索中…")}
                          </div>
                        ) : albumResults.length === 0 ? (
                          <div className="py-3 text-center text-ft-meta text-ft-muted">
                            
                            {translate("无匹配结果")}
                          </div>
                        ) : (
                          albumResults.map((cand) => {
                            const active = selectedAlbum?.id === cand.id;
                            return (
                              <button
                                key={cand.id}
                                type="button"
                                onClick={() => {
                                  setSelectedAlbum(cand);
                                  setAlbumCleared(false);
                                  setAlbumPickerOpen(false);
                                }}
                                className={`flex w-full items-center justify-between gap-2 rounded-lg px-2.5 py-1.5 text-left text-ft-meta transition-colors ${
                                  active
                                    ? 'bg-ft-active font-medium text-ft-primary'
                                    : 'text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
                                }`}
                              >
                                <span className="truncate">
                                  {cand.name}
                                  {cand.subtitle ? (
                                    <span className="text-ft-muted"> · {cand.subtitle}</span>
                                  ) : null}
                                </span>
                                {active && <Check className="h-3.5 w-3.5 shrink-0 text-ft-primary" />}
                              </button>
                            );
                          })
                        )}
                      </div>
                    </div>
                  )}
                </div>
              </>
            ) : (
              <div className="rounded-xl border border-ft-border bg-ft-input/50 px-3.5 py-2.5 space-y-1 text-ft-meta text-ft-secondary">
                <div>{translate("歌手：")}{detail?.artist || activeTrack.artist || '—'}</div>
                <div>{translate("专辑：")}{detail?.album || activeTrack.album || '—'}</div>
              </div>
            )}

            {/* Language */}
            <div>
              <label className="block text-ft-meta text-ft-secondary mb-1.5">{translate("语种")}</label>
              <div className="flex flex-wrap gap-1.5" role="radiogroup" aria-label={translate("语种")}>
                <button
                  type="button"
                  role="radio"
                  aria-checked={languageInput === ''}
                  onClick={() => setLanguageInput('')}
                  className={`rounded-full px-3 py-1 text-ft-meta font-medium transition-colors ${
                    languageInput === ''
                      ? 'bg-ft-accent text-ft-accent-fg'
                      : 'border border-ft-border bg-ft-input text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
                  }`}
                >
                  
                  {translate("未标注")}
                </button>
                {EDIT_LANGUAGE_OPTIONS.map((opt) => {
                  const active = languageInput === opt.value;
                  return (
                    <button
                      key={opt.value}
                      type="button"
                      role="radio"
                      aria-checked={active}
                      onClick={() => setLanguageInput(opt.value)}
                      className={`rounded-full px-3 py-1 text-ft-meta font-medium transition-colors ${
                        active
                          ? 'bg-ft-accent text-ft-accent-fg'
                          : 'border border-ft-border bg-ft-input text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
                      }`}
                    >
                      {translate(opt.label)}
                    </button>
                  );
                })}
              </div>
            </div>

            {saveError && (
              <p className="rounded-lg bg-rose-500/10 px-3 py-2 text-ft-meta text-rose-500">
                {translate(saveError.key, saveError.params)}
              </p>
            )}

            <div className="flex items-center justify-end gap-2 pt-2">
              <button
                type="button"
                disabled={saving || creatingEntity}
                onClick={() => {
                  if (initialEditing) onClose();
                  else setEditing(false);
                }}
                className="h-9 px-4 rounded-full bg-ft-elevated hover:bg-ft-active text-ft-body text-ft-primary transition-colors disabled:opacity-45"
              >
                
                {translate("取消")}
              </button>
              <button
                type="submit"
                disabled={saving || creatingEntity || !detail}
                className="h-9 px-5 rounded-full bg-ft-accent hover:bg-ft-accent-hover text-ft-accent-fg text-ft-body font-medium flex items-center gap-2 transition-colors disabled:opacity-50"
              >
                {saving && <Loader2 className="w-3.5 h-3.5 animate-spin" />}
                <span>{translate("保存修改")}</span>
              </button>
            </div>
          </form>
        )}
      </div>
    </Modal>
  );
};

export default TrackInfoDialog;
