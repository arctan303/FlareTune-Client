import { compareByLocale, useLocale, useT, type MessageKey } from '../../i18n';
import { describeError } from '../../i18n/errorMessages';
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { ListMusic, Loader2, X } from 'lucide-react';
import { apiGetPlaylist, normalizeIpcError } from '../../lib/ipc';
import { shuffleTracks } from '../../core/playbackModes';
import {
  getSourceFullName,
  isTrackPlayable,
  resolveMediaUrl,
  resolvePlaylistCoverUrl,
} from '../../lib/media';
import { buildPlaylistMenuItems } from '../../lib/menuBuilders';
import { isCacheFresh, useEntityCacheStore } from '../../stores/entityCacheStore';
import { getMountKey, useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { useShowSourceBadges } from '../../stores/sourceBadgePreference';
import { useSelectableTracks } from '../../hooks/useSelectableTracks';
import { usePlaylistStore } from '../../stores/playlistStore';
import type { IpcError, PlaylistDetail, UnifiedTrack } from '../../types/ipc';
import type { CascadeMenuItem } from '../common/CascadeMenu';
import { CoverImage } from '../common/CoverImage';
import { ErrorState } from '../common/ErrorState';
import { FavoriteCoverArt } from '../common/FavoriteCoverArt';
import { ConfirmDialog, Modal } from '../common/Modal';
import { SplitCollectionLayout } from '../common/SplitCollectionLayout';
import { TrackListHeader, TrackListRow } from '../views/TrackListRow';

export interface PlaylistDetailViewProps {
  playlistId: string;
  onBack?: () => void;
}

type PlaylistSort = 'default' | 'title' | 'artist' | 'duration';

interface EditErrorNotice {
  key: MessageKey;
  params?: Record<string, string | number>;
}

export const PlaylistDetailView: React.FC<PlaylistDetailViewProps> = ({ playlistId, onBack }) => {
  const translate = useT();
  const locale = useLocale();
  const mountKey = useMemo(() => getMountKey({ kind: 'playlist', playlistId }), [playlistId]);
  const savedViewState = useNavStore.getState().viewStates[mountKey];
  const initialSort: PlaylistSort =
    savedViewState?.sortBy === 'title' ||
    savedViewState?.sortBy === 'artist' ||
    savedViewState?.sortBy === 'duration'
      ? savedViewState.sortBy
      : 'default';

  const initialCacheEntry = useEntityCacheStore.getState().getPlaylist(playlistId);

  const [detail, setDetail] = useState<PlaylistDetail | null>(
    () => initialCacheEntry?.data ?? null
  );
  const [loading, setLoading] = useState(() => !initialCacheEntry);
  const [error, setError] = useState<IpcError | null>(null);

  const [searchOpen, setSearchOpen] = useState(() => Boolean(savedViewState?.searchOpen));
  const [searchQuery, setSearchQuery] = useState(() => savedViewState?.searchQuery ?? '');
  const [sourceFilter, setSourceFilter] = useState<string | null>(() =>
    savedViewState?.sourceFilter !== undefined ? savedViewState.sourceFilter : null
  );
  const [sortBy, setSortBy] = useState<PlaylistSort>(initialSort);

  // Rename / Edit description modal
  const [editOpen, setEditOpen] = useState(false);
  const [editName, setEditName] = useState('');
  const [editDesc, setEditDesc] = useState('');
  const [editBusy, setEditBusy] = useState(false);
  const [editError, setEditError] = useState<EditErrorNotice | null>(null);

  // Delete confirmation modal
  const [deleteConfirmOpen, setDeleteConfirmOpen] = useState(false);
  const [deleteBusy, setDeleteBusy] = useState(false);

  const refreshNonce = useNavStore((s) => s.refreshNonce);
  const saveViewState = useNavStore((s) => s.saveViewState);
  const enterMultiSelect = useNavStore((s) => s.enterMultiSelect);
  const exitMultiSelect = useNavStore((s) => s.exitMultiSelect);

  const playTrack = usePlayerStore((s) => s.playTrack);

  const favoritePlaylistId = usePlaylistStore((s) => s.favoritePlaylistId);
  const favoritePlaylist = usePlaylistStore((s) => s.favoritePlaylist);
  const refreshPlaylists = usePlaylistStore((s) => s.refreshPlaylists);
  const refreshFavorites = usePlaylistStore((s) => s.refreshFavorites);
  const toggleFavorite = usePlaylistStore((s) => s.toggleFavorite);
  const updatePlaylist = usePlaylistStore((s) => s.updatePlaylist);
  const deletePlaylist = usePlaylistStore((s) => s.deletePlaylist);
  const removeTracksFromPlaylist = usePlaylistStore((s) => s.removeTracksFromPlaylist);

  const prevRefreshNonceRef = useRef(refreshNonce);

  const isFavoritesPlaylist =
    detail?.kind === 'favorite' ||
    (Boolean(favoritePlaylistId) && playlistId === favoritePlaylistId);
  const playlistStoreError = usePlaylistStore((s) =>
    isFavoritesPlaylist ? s.favoritesError : s.playlistsError
  );

  useEffect(() => {
    saveViewState(mountKey, { sortBy, sourceFilter, searchQuery, searchOpen });
  }, [mountKey, sortBy, sourceFilter, searchQuery, searchOpen, saveViewState]);

  const fetchPlaylist = useCallback(
    async (opts?: { silent?: boolean }) => {
      if (!opts?.silent) {
        setLoading(true);
        setError(null);
      }
      try {
        const res = await apiGetPlaylist({ id: playlistId });
        useEntityCacheStore.getState().setPlaylist(playlistId, res.playlist);
        setDetail(res.playlist);
        setError(null);
      } catch (err) {
        if (!opts?.silent) {
          setError(normalizeIpcError(err));
        }
      } finally {
        if (!opts?.silent) {
          setLoading(false);
        }
      }
    },
    [playlistId]
  );

  useEffect(() => {
    const cached = useEntityCacheStore.getState().getPlaylist(playlistId);
    if (cached) {
      setDetail(cached.data);
      setLoading(false);
      setError(null);
      if (!isCacheFresh(cached)) {
        void fetchPlaylist({ silent: true });
      }
      return;
    }
    void fetchPlaylist();
  }, [playlistId, fetchPlaylist]);

  useEffect(() => {
    if (refreshNonce === prevRefreshNonceRef.current) return;
    prevRefreshNonceRef.current = refreshNonce;
    void fetchPlaylist();
  }, [refreshNonce, fetchPlaylist]);

  // Keep favorite playlist in sync when star buttons are toggled
  useEffect(() => {
    if (isFavoritesPlaylist && favoritePlaylist && favoritePlaylist.id === playlistId) {
      useEntityCacheStore.getState().setPlaylist(playlistId, favoritePlaylist);
      setDetail(favoritePlaylist);
    }
  }, [isFavoritesPlaylist, favoritePlaylist, playlistId]);

  const availableSources = useMemo(() => {
    const set = new Set<string>();
    for (const t of detail?.tracks ?? []) {
      if (t.source) set.add(t.source);
    }
    return Array.from(set);
  }, [detail?.tracks]);

  const showSourceBadgesPref = useShowSourceBadges();
  const showSourceBadge = showSourceBadgesPref && !sourceFilter && availableSources.length > 1;

  const visibleTracks = useMemo(() => {
    let list = detail?.tracks ?? [];
    if (sourceFilter) {
      list = list.filter((t) => t.source === sourceFilter);
    }
    const q = searchQuery.trim().toLowerCase();
    if (q) {
      list = list.filter((t) => {
        const title = (t.displayTitle || t.title || '').toLowerCase();
        const artist = (t.artist || '').toLowerCase();
        const album = (t.album || '').toLowerCase();
        return title.includes(q) || artist.includes(q) || album.includes(q);
      });
    }
    if (sortBy === 'default') return list;
    const copy = [...list];
    if (sortBy === 'title') {
      copy.sort((a, b) =>
        compareByLocale(a.displayTitle || a.title, b.displayTitle || b.title)
      );
    } else if (sortBy === 'artist') {
      copy.sort((a, b) => compareByLocale(a.artist || '', b.artist || ''));
    } else if (sortBy === 'duration') {
      copy.sort((a, b) => (b.duration ?? 0) - (a.duration ?? 0));
    }
    return copy;
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [detail?.tracks, sourceFilter, searchQuery, sortBy, locale]);

  useSelectableTracks(visibleTracks);

  const playableTracks = useMemo(
    () => visibleTracks.filter((t) => isTrackPlayable(t)),
    [visibleTracks]
  );

  const handlePlayAll = useCallback(() => {
    if (playableTracks.length === 0) return;
    void playTrack(playableTracks[0], playableTracks, {
      mode: 'manual',
      origin: { kind: 'playlist', id: detail?.id || playlistId },
    });
  }, [playableTracks, playTrack, detail?.id, playlistId]);

  const handleShufflePlay = useCallback(() => {
    if (playableTracks.length === 0) return;
    const shuffled = shuffleTracks(playableTracks);
    void playTrack(shuffled[0], shuffled, {
      mode: 'manual',
      origin: { kind: 'playlist', id: detail?.id || playlistId },
    });
  }, [playableTracks, playTrack, detail?.id, playlistId]);

  const handleRemoveSingle = useCallback(
    async (track: UnifiedTrack) => {
      if (!detail) return;
      if (isFavoritesPlaylist) {
        await toggleFavorite(track.id);
      } else {
        const updated = await removeTracksFromPlaylist(detail.id, [track.id], detail.revision);
        if (updated) setDetail(updated);
      }
    },
    [detail, isFavoritesPlaylist, toggleFavorite, removeTracksFromPlaylist]
  );

  const handleOpenEdit = useCallback(() => {
    if (!detail) return;
    setEditName(detail.name);
    setEditDesc(detail.description ?? '');
    setEditError(null);
    setEditOpen(true);
  }, [detail]);

  const handleSaveEdit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!detail) return;
    const trimmed = editName.trim();
    if (!trimmed) {
      setEditError({ key: "歌单名称不能为空" });
      return;
    }
    setEditBusy(true);
    setEditError(null);
    const updated = await updatePlaylist(detail.id, detail.revision, trimmed, editDesc.trim());
    setEditBusy(false);
    if (updated) {
      setDetail(updated);
      setEditOpen(false);
    } else {
      setEditError({ key: "保存失败，请重试" });
    }
  };

  const handleConfirmDelete = async () => {
    if (!detail) return;
    setDeleteBusy(true);
    const ok = await deletePlaylist(detail.id, detail.revision);
    setDeleteBusy(false);
    if (ok) {
      setDeleteConfirmOpen(false);
      exitMultiSelect();
      onBack?.();
    }
  };

  const sortLabel =
    sortBy === 'title'
      ? translate("按歌名")
      : sortBy === 'artist'
        ? translate("按歌手")
        : sortBy === 'duration'
          ? translate("按时长")
          : translate("默认顺序");

  const topbarMenuItems = useMemo<CascadeMenuItem[]>(
    () =>
      buildPlaylistMenuItems(
        {
          id: detail?.id || playlistId,
          name: detail?.name || '',
          kind: detail?.kind,
        },
        {
          isFavorites: isFavoritesPlaylist,
          playableTracks,
          visibleTracksCount: visibleTracks.length,
          onPlayAll: handlePlayAll,
          onShufflePlay: handleShufflePlay,
          searchOpen,
          onToggleSearch: () => {
            setSearchOpen((prev) => {
              if (prev) setSearchQuery('');
              return !prev;
            });
          },
          sortBy,
          sortValueLabel: sortLabel,
          sortOptions: [
            { value: 'default', label: translate("默认顺序") },
            { value: 'title', label: translate("按歌名 (A-Z)") },
            { value: 'artist', label: translate("按歌手 (A-Z)") },
            { value: 'duration', label: translate("按时长") },
          ],
          onSortChange: (v) => setSortBy(v as PlaylistSort),
          availableSources,
          sourceFilter,
          onSourceFilterChange: setSourceFilter,
          onEnterMultiSelect: () =>
            enterMultiSelect({
              source: isFavoritesPlaylist ? 'favorites' : 'playlist',
              playlistId: detail?.id || playlistId,
            }),
          onEdit: !isFavoritesPlaylist && detail ? handleOpenEdit : undefined,
          onDelete: !isFavoritesPlaylist && detail ? () => setDeleteConfirmOpen(true) : undefined,
        }
      ),
    // locale intentionally retriggers translated menu items
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [
      detail,
      playlistId,
      isFavoritesPlaylist,
      playableTracks,
      visibleTracks.length,
      handlePlayAll,
      handleShufflePlay,
      searchOpen,
      sortBy,
      sortLabel,
      availableSources,
      sourceFilter,
      enterMultiSelect,
      handleOpenEdit,
      translate,
      locale,
    ]
  );

  const playlistCoverUrl = useMemo(() => {
    if (isFavoritesPlaylist) return null;
    if (detail) {
      const resolved = resolvePlaylistCoverUrl(detail);
      if (resolved) return resolved;
    }
    const firstCover = detail?.tracks?.find((t) => t.coverUrl)?.coverUrl;
    return resolveMediaUrl(firstCover);
  }, [isFavoritesPlaylist, detail]);

  return (
    <div className="relative flex h-full min-h-0 flex-1 flex-col overflow-hidden bg-ft-base text-ft-primary transition-colors duration-200">
      {loading && detail && (
        <div
          role="status"
          aria-live="polite"
          className="pointer-events-none absolute right-5 top-4 z-20 inline-flex items-center gap-1.5 rounded-full border border-ft-border bg-ft-popover/90 px-3 py-1.5 text-ft-meta font-medium text-ft-primary shadow-sm backdrop-blur-md"
        >
          <Loader2 className="h-3.5 w-3.5 animate-spin text-ft-accent" />
          <span>{translate("刷新中…")}</span>
        </div>
      )}
      {loading && !detail ? (
        <div className="flex w-full animate-pulse flex-col gap-8 p-8 lg:flex-row">
          <div className="mx-auto h-60 w-60 shrink-0 rounded-2xl bg-ft-elevated lg:mx-0" />
          <div className="flex-1 space-y-3">
            {Array.from({ length: 7 }).map((_, idx) => (
              <div key={idx} className="h-14 rounded-xl bg-ft-elevated" />
            ))}
          </div>
        </div>
      ) : error && !detail ? (
        <div className="flex h-full flex-col items-center justify-center p-8">
          <ErrorState
            title={translate("加载歌单失败")}
            description={describeError(error, "请稍后重试")}
            onRetry={() => void fetchPlaylist()}
            className="w-full max-w-md"
          />
        </div>
      ) : detail ? (
        <SplitCollectionLayout
          cover={
            isFavoritesPlaylist ? (
              <FavoriteCoverArt iconClassName="h-24 w-24" />
            ) : playlistCoverUrl ? (
              <CoverImage
                src={playlistCoverUrl}
                alt={detail.name}
                iconClassName="h-16 w-16"
                className="h-full w-full object-cover"
              />
            ) : (
              <div className="flex h-full w-full items-center justify-center bg-ft-elevated text-ft-muted">
                <ListMusic className="h-16 w-16" />
              </div>
            )
          }
          title={isFavoritesPlaylist ? translate("我的收藏") : detail.name}
          description={
            detail.description && !isFavoritesPlaylist ? (
              <p className="line-clamp-3">{detail.description}</p>
            ) : undefined
          }
          meta={
            <>
              {translate("{p0} 首歌曲", { p0: detail.tracks.length, count: detail.tracks.length })}
              {(sourceFilter || searchQuery) && translate("· 当前显示 {p0} 首", { p0: (visibleTracks.length) })}
            </>
          }
          extraMeta={
            sourceFilter ? (
              <button
                type="button"
                onClick={() => setSourceFilter(null)}
                className="inline-flex items-center gap-1 rounded-full border border-ft-border bg-ft-surface px-2.5 py-0.5 text-ft-meta text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
              >
                <span>{translate("音源：")}{getSourceFullName(sourceFilter)}</span>
                <X className="h-3 w-3" />
              </button>
            ) : undefined
          }
          onPlay={handlePlayAll}
          playDisabled={playableTracks.length === 0}
          onShuffle={handleShufflePlay}
          shuffleDisabled={playableTracks.length === 0}
          moreMenuItems={topbarMenuItems}
          moreMenuAriaLabel={translate("歌单更多操作")}
          moreMenuBadge={sourceFilter ? 'active' : null}
        >
          <div
            className={`grid transition-[grid-template-rows,opacity] duration-[180ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
              searchOpen ? 'mb-4 grid-rows-[1fr] opacity-100' : 'grid-rows-[0fr] opacity-0'
            }`}
          >
            <div className="overflow-hidden">
              <div className="flex h-10 items-center gap-2 rounded-xl border border-ft-border-strong bg-ft-surface px-3">
                <input
                  type="text"
                  tabIndex={searchOpen ? 0 : -1}
                  value={searchQuery}
                  onChange={(e) => setSearchQuery(e.target.value)}
                  placeholder={translate("搜索歌名、歌手或专辑…")}
                  className="flex-1 bg-transparent text-ft-body text-ft-primary placeholder-ft-muted focus:outline-none"
                />
                {searchQuery && (
                  <button
                    type="button"
                    tabIndex={searchOpen ? 0 : -1}
                    onClick={() => setSearchQuery('')}
                    aria-label={translate("清除搜索")}
                    className="p-1 text-ft-secondary hover:text-ft-primary"
                  >
                    <X className="h-4 w-4" />
                  </button>
                )}
              </div>
            </div>
          </div>

          {playlistStoreError && (
            <ErrorState
              inline
              title={translate("歌单同步失败")}
              description={describeError(playlistStoreError, "请稍后重试")}
              onRetry={() => void (isFavoritesPlaylist ? refreshFavorites() : refreshPlaylists())}
              className="mb-4"
            />
          )}

          {visibleTracks.length === 0 ? (
            <div className="py-16 text-center text-ft-body text-ft-muted">
              {detail.tracks.length === 0
                ? isFavoritesPlaylist
                  ? translate("还没有收藏任何歌曲")
                  : translate("歌单里还没有歌曲")
                : translate("没有匹配的歌曲")}
            </div>
          ) : (
            <>
              <TrackListHeader
                showIndex
                activeSort={
                  sortBy === 'title' ? 'title' : sortBy === 'duration' ? 'duration' : null
                }
                onSortTitle={() => setSortBy((s) => (s === 'title' ? 'default' : 'title'))}
                onSortDuration={() => setSortBy((s) => (s === 'duration' ? 'default' : 'duration'))}
              />
              <div className="space-y-0.5" role="list">
                {visibleTracks.map((track, idx) => (
                  <TrackListRow
                    key={track.id}
                    track={track}
                    layout="table"
                    index={idx}
                    showIndex
                    contextQueue={playableTracks}
                    origin={{ kind: 'playlist', id: detail.id }}
                    showSourceBadge={showSourceBadge}
                    multiSelectContext={{
                      source: isFavoritesPlaylist ? 'favorites' : 'playlist',
                      playlistId: detail.id,
                    }}
                    onRemove={(t) => void handleRemoveSingle(t)}
                    removeLabel={isFavoritesPlaylist ? translate("从收藏中移出") : translate("移出歌单")}
                  />
                ))}
              </div>
            </>
          )}
        </SplitCollectionLayout>
      ) : null}

      {/* Rename / Edit Playlist Modal */}
      <Modal
        open={editOpen}
        onClose={() => setEditOpen(false)}
        title={translate("编辑歌单信息")}
        maxWidthClassName="max-w-md"
        busy={editBusy}
        footer={
          <>
            <button
              type="button"
              disabled={editBusy}
              onClick={() => setEditOpen(false)}
              className="rounded-xl bg-ft-elevated px-4 py-2 text-ft-nav font-medium text-ft-primary transition-colors hover:bg-ft-active disabled:opacity-50"
            >
              
              {translate("取消")}
            </button>
            <button
              type="submit"
              form="ft-edit-playlist-form"
              disabled={editBusy}
              className="inline-flex items-center gap-1.5 rounded-xl bg-ft-accent px-4 py-2 text-ft-nav font-medium text-ft-accent-fg transition-colors hover:bg-ft-accent-hover disabled:opacity-50"
            >
              {editBusy && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
              <span>{translate("保存")}</span>
            </button>
          </>
        }
      >
        <form id="ft-edit-playlist-form" onSubmit={handleSaveEdit} className="space-y-3">
          <div>
            <label className="mb-1.5 block text-ft-meta text-ft-secondary">{translate("歌单名称")}</label>
            <input
              type="text"
              value={editName}
              onChange={(e) => setEditName(e.target.value)}
              className="h-10 w-full rounded-xl border border-ft-border-strong bg-ft-input px-3 text-ft-body text-ft-primary focus:border-ft-primary/40 focus:outline-none"
              maxLength={80}
              autoFocus
            />
          </div>
          <div>
            <label className="mb-1.5 block text-ft-meta text-ft-secondary">{translate("简介（可选）")}</label>
            <textarea
              value={editDesc}
              onChange={(e) => setEditDesc(e.target.value)}
              rows={3}
              className="w-full resize-none rounded-xl border border-ft-border-strong bg-ft-input p-3 text-ft-body text-ft-primary focus:border-ft-primary/40 focus:outline-none"
              maxLength={300}
            />
          </div>
          {editError && <p className="text-ft-meta text-ft-danger">{translate(editError.key, editError.params)}</p>}
        </form>
      </Modal>

      {/* Delete Playlist Confirmation Modal */}
      <ConfirmDialog
        open={deleteConfirmOpen && Boolean(detail)}
        onClose={() => setDeleteConfirmOpen(false)}
        onConfirm={() => void handleConfirmDelete()}
        title={translate("删除歌单")}
        description={
          detail
            ? translate("确定要永久删除歌单「{p0}」吗？此操作无法撤销，曲库中的原歌曲不会被删除。", { p0: (detail.name) })
            : ''
        }
        confirmLabel={translate("删除")}
        danger
        busy={deleteBusy}
      />
    </div>
  );
};

export default PlaylistDetailView;
