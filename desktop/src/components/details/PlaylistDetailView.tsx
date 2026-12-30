import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { ListMusic, Loader2, Play, RefreshCw, Search, Shuffle, Star, X } from 'lucide-react';
import { usePresence } from '../../hooks/usePresence';
import { apiGetPlaylist, normalizeIpcError } from '../../lib/ipc';
import {
  getSourceFullName,
  isTrackPlayable,
  resolveMediaUrl,
} from '../../lib/media';
import { buildPlaylistMenuItems } from '../../lib/menuBuilders';
import { useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import type { IpcError, PlaylistDetail, UnifiedTrack } from '../../types/ipc';
import { CascadeMenu, type CascadeMenuItem } from '../common/CascadeMenu';
import { TrackListRow } from '../views/TrackListRow';

export interface PlaylistDetailViewProps {
  playlistId: string;
  onBack?: () => void;
}

type PlaylistSort = 'default' | 'title' | 'artist' | 'duration';

export const PlaylistDetailView: React.FC<PlaylistDetailViewProps> = ({ playlistId, onBack }) => {
  const [detail, setDetail] = useState<PlaylistDetail | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<IpcError | null>(null);

  const [searchOpen, setSearchOpen] = useState(false);
  const [searchQuery, setSearchQuery] = useState('');
  const [sourceFilter, setSourceFilter] = useState<string | null>(null);
  const [sortBy, setSortBy] = useState<PlaylistSort>('default');

  // Rename / Edit description modal
  const [editOpen, setEditOpen] = useState(false);
  const [editName, setEditName] = useState('');
  const [editDesc, setEditDesc] = useState('');
  const [editBusy, setEditBusy] = useState(false);
  const [editError, setEditError] = useState<string | null>(null);

  // Delete confirmation modal
  const [deleteConfirmOpen, setDeleteConfirmOpen] = useState(false);
  const [deleteBusy, setDeleteBusy] = useState(false);
  const editPresence = usePresence(editOpen, 145);
  const deletePresence = usePresence(deleteConfirmOpen, 145);

  const refreshNonce = useNavStore((s) => s.refreshNonce);
  const enterMultiSelect = useNavStore((s) => s.enterMultiSelect);
  const exitMultiSelect = useNavStore((s) => s.exitMultiSelect);

  const playTrack = usePlayerStore((s) => s.playTrack);

  const favoritePlaylistId = usePlaylistStore((s) => s.favoritePlaylistId);
  const favoritePlaylist = usePlaylistStore((s) => s.favoritePlaylist);
  const toggleFavorite = usePlaylistStore((s) => s.toggleFavorite);
  const updatePlaylist = usePlaylistStore((s) => s.updatePlaylist);
  const deletePlaylist = usePlaylistStore((s) => s.deletePlaylist);
  const removeTracksFromPlaylist = usePlaylistStore((s) => s.removeTracksFromPlaylist);

  const isFavoritesPlaylist =
    detail?.kind === 'favorite' || (Boolean(favoritePlaylistId) && playlistId === favoritePlaylistId);

  const fetchPlaylist = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await apiGetPlaylist({ id: playlistId });
      setDetail(res.playlist);
    } catch (err) {
      setError(normalizeIpcError(err));
    } finally {
      setLoading(false);
    }
  }, [playlistId]);

  useEffect(() => {
    setSearchOpen(false);
    setSearchQuery('');
    setSourceFilter(null);
    setSortBy('default');
    void fetchPlaylist();
  }, [fetchPlaylist]);

  useEffect(() => {
    if (refreshNonce > 0) {
      void fetchPlaylist();
    }
  }, [refreshNonce, fetchPlaylist]);

  // Keep favorite playlist in sync when star buttons are toggled
  useEffect(() => {
    if (isFavoritesPlaylist && favoritePlaylist && favoritePlaylist.id === playlistId) {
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

  const showSourceBadge = !sourceFilter && availableSources.length > 1;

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
        (a.displayTitle || a.title).localeCompare(b.displayTitle || b.title, 'zh-CN')
      );
    } else if (sortBy === 'artist') {
      copy.sort((a, b) => (a.artist || '').localeCompare(b.artist || '', 'zh-CN'));
    } else if (sortBy === 'duration') {
      copy.sort((a, b) => (b.duration ?? 0) - (a.duration ?? 0));
    }
    return copy;
  }, [detail?.tracks, sourceFilter, searchQuery, sortBy]);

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
    const shuffled = [...playableTracks];
    for (let i = shuffled.length - 1; i > 0; i--) {
      const j = Math.floor(Math.random() * (i + 1));
      [shuffled[i], shuffled[j]] = [shuffled[j], shuffled[i]];
    }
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
      setEditError('歌单名称不能为空');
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
      setEditError('保存失败，请重试');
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
      ? '按歌名'
      : sortBy === 'artist'
        ? '按歌手'
        : sortBy === 'duration'
          ? '按时长'
          : '默认顺序';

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
            { value: 'default', label: '默认顺序' },
            { value: 'title', label: '按歌名 (A-Z)' },
            { value: 'artist', label: '按歌手 (A-Z)' },
            { value: 'duration', label: '按时长' },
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
    ]
  );

  const playlistCoverUrl = useMemo(() => {
    if (isFavoritesPlaylist) return null;
    if (detail?.coverUrl) return resolveMediaUrl(detail.coverUrl);
    const firstCover = detail?.tracks?.find((t) => t.coverUrl)?.coverUrl;
    return resolveMediaUrl(firstCover);
  }, [isFavoritesPlaylist, detail]);

  return (
    <div className="flex h-full flex-col overflow-hidden bg-ft-base text-ft-primary transition-colors duration-200">
      <div className="flex-1 overflow-y-auto">
        {loading && !detail ? (
          <div className="flex animate-pulse flex-col gap-8 p-6 lg:flex-row">
            <div className="h-60 w-60 shrink-0 rounded-2xl bg-ft-elevated" />
            <div className="flex-1 space-y-3">
              {Array.from({ length: 7 }).map((_, idx) => (
                <div key={idx} className="h-14 rounded-xl bg-ft-elevated" />
              ))}
            </div>
          </div>
        ) : error && !detail ? (
          <div className="flex h-full flex-col items-center justify-center gap-3 p-8 text-center">
            <p className="text-ft-body text-ft-secondary">{error.message || '加载歌单失败'}</p>
            <button
              type="button"
              onClick={() => void fetchPlaylist()}
              className="flex h-9 items-center gap-2 rounded-full bg-ft-elevated px-4 text-ft-body text-ft-primary transition-colors hover:bg-ft-active"
            >
              <RefreshCw className="h-4 w-4" />
              <span>重试</span>
            </button>
          </div>
        ) : detail ? (
          <div className="ft-content-fade mx-auto max-w-6xl px-6 pb-16 pt-4">
            {/* Borderless transparent top-right action bar (max 2 icons: Search + ⋮) */}
            <div className="mb-4 flex items-center justify-end gap-1.5">
              <button
                type="button"
                onClick={() => {
                  setSearchOpen((prev) => {
                    if (prev) setSearchQuery('');
                    return !prev;
                  });
                }}
                title="歌单内搜索"
                aria-label="歌单内搜索"
                aria-pressed={searchOpen}
                className={`flex h-[34px] w-[34px] items-center justify-center rounded-full border transition-colors ${
                  searchOpen || searchQuery
                    ? 'border-ft-accent bg-ft-accent text-ft-accent-fg'
                    : 'border-ft-border bg-ft-surface text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
                }`}
              >
                <Search className="h-4 w-4" />
              </button>
              <CascadeMenu
                items={topbarMenuItems}
                ariaLabel="歌单更多操作"
                align="right"
                triggerClassName="flex h-[34px] w-[34px] items-center justify-center rounded-full border border-ft-border bg-ft-surface text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
              />
            </div>

            <div className="flex flex-col gap-8 lg:flex-row lg:items-start">
              {/* Left Column: Sticky Centered Cover + Meta + Pure-Icon Play / Shuffle */}
              <aside className="flex shrink-0 flex-col items-center text-center lg:sticky lg:top-6 lg:w-64 lg:self-start">
                <div className="h-52 w-52 overflow-hidden rounded-2xl border border-ft-border shadow-[0_20px_50px_rgba(0,0,0,0.28)] lg:h-64 lg:w-64">
                  {isFavoritesPlaylist ? (
                    <div className="flex h-full w-full items-center justify-center bg-zinc-50">
                      <Star className="h-24 w-24 fill-[#F43F5E] text-[#F43F5E]" />
                    </div>
                  ) : playlistCoverUrl ? (
                    <img
                      src={playlistCoverUrl}
                      alt={detail.name}
                      className="h-full w-full object-cover"
                    />
                  ) : (
                    <div className="flex h-full w-full items-center justify-center bg-ft-elevated text-ft-muted">
                      <ListMusic className="h-16 w-16" />
                    </div>
                  )}
                </div>

                <h1 className="mt-5 font-display text-ft-page font-bold leading-snug tracking-tight text-ft-primary">
                  {isFavoritesPlaylist ? '我的收藏' : detail.name}
                </h1>

                {detail.description && !isFavoritesPlaylist && (
                  <p className="mt-1.5 line-clamp-3 text-ft-nav leading-relaxed text-ft-secondary">
                    {detail.description}
                  </p>
                )}

                <p className="mt-1.5 text-ft-meta tabular-nums text-ft-muted">
                  {detail.tracks.length} 首歌曲
                  {(sourceFilter || searchQuery) && ` · 当前显示 ${visibleTracks.length} 首`}
                </p>

                {sourceFilter && (
                  <button
                    type="button"
                    onClick={() => setSourceFilter(null)}
                    className="mt-2 inline-flex items-center gap-1 rounded-full border border-ft-border bg-ft-surface px-2.5 py-0.5 text-ft-meta text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
                  >
                    <span>音源：{getSourceFullName(sourceFilter)}</span>
                    <X className="h-3 w-3" />
                  </button>
                )}

                {/* Cover CTA: ONLY Pure-Icon Big Play + Small Shuffle */}
                <div className="mt-5 flex w-full items-center justify-center gap-3">
                  <button
                    type="button"
                    disabled={playableTracks.length === 0}
                    onClick={handlePlayAll}
                    title="播放全部"
                    aria-label="播放全部"
                    className="flex h-[52px] w-[52px] items-center justify-center rounded-full bg-ft-accent text-ft-accent-fg shadow-md transition-transform duration-150 hover:scale-105 hover:bg-ft-accent-hover active:scale-95 disabled:cursor-not-allowed disabled:opacity-40"
                  >
                    <Play className="ml-0.5 h-5 w-5 fill-current" />
                  </button>
                  <button
                    type="button"
                    disabled={playableTracks.length === 0}
                    onClick={handleShufflePlay}
                    title="随机播放"
                    aria-label="随机播放"
                    className="flex h-[42px] w-[42px] items-center justify-center rounded-full border border-ft-border bg-ft-elevated text-ft-primary transition-transform duration-150 hover:scale-105 hover:bg-ft-active active:scale-95 disabled:cursor-not-allowed disabled:opacity-40"
                  >
                    <Shuffle className="h-[18px] w-[18px]" />
                  </button>
                </div>
              </aside>

              {/* Right Column: Inline Search (when toggled) + Unified TrackListRow (NO scattered source pills) */}
              <section className="min-w-0 flex-1">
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
                        placeholder="搜索歌名、歌手或专辑…"
                        className="flex-1 bg-transparent text-ft-body text-ft-primary placeholder-ft-muted focus:outline-none"
                      />
                      {searchQuery && (
                        <button
                          type="button"
                          tabIndex={searchOpen ? 0 : -1}
                          onClick={() => setSearchQuery('')}
                          aria-label="清除搜索"
                          className="p-1 text-ft-secondary hover:text-ft-primary"
                        >
                          <X className="h-4 w-4" />
                        </button>
                      )}
                    </div>
                  </div>
                </div>

                {visibleTracks.length === 0 ? (
                  <div className="py-16 text-center text-ft-body text-ft-muted">
                    {detail.tracks.length === 0
                      ? isFavoritesPlaylist
                        ? '还没有收藏任何歌曲'
                        : '歌单里还没有歌曲'
                      : '没有匹配的歌曲'}
                  </div>
                ) : (
                  <div className="divide-y divide-ft-border" role="list">
                    {visibleTracks.map((track, idx) => (
                      <TrackListRow
                        key={track.id}
                        track={track}
                        index={idx}
                        showIndex
                        showFavoriteStar
                        contextQueue={playableTracks}
                        origin={{ kind: 'playlist', id: detail.id }}
                        showSourceBadge={showSourceBadge}
                        multiSelectContext={{
                          source: isFavoritesPlaylist ? 'favorites' : 'playlist',
                          playlistId: detail.id,
                        }}
                        onRemove={(t) => void handleRemoveSingle(t)}
                        removeLabel={isFavoritesPlaylist ? '从收藏中移出' : '移出歌单'}
                      />
                    ))}
                  </div>
                )}
              </section>
            </div>
          </div>
        ) : null}
      </div>

      {/* Rename / Edit Playlist Modal */}
      {editPresence.mounted && (
        <div
          className={`fixed inset-0 z-[100] flex items-center justify-center bg-black/65 p-4 backdrop-blur-sm ${
            editPresence.exiting ? 'ft-backdrop-exit pointer-events-none' : 'ft-backdrop-enter'
          }`}
          onClick={() => !editBusy && setEditOpen(false)}
        >
          <form
            onSubmit={handleSaveEdit}
            onClick={(e) => e.stopPropagation()}
            className={`w-full max-w-md space-y-4 rounded-2xl border border-ft-border-strong bg-ft-popover p-5 shadow-ft-popover ${
              editPresence.exiting ? 'ft-dialog-exit' : 'ft-dialog-enter'
            }`}
          >
            <div className="flex items-center justify-between">
              <h3 className="text-ft-section font-semibold text-ft-primary">编辑歌单信息</h3>
              <button
                type="button"
                disabled={editBusy}
                onClick={() => setEditOpen(false)}
                aria-label="关闭"
                className="flex h-8 w-8 items-center justify-center rounded-full text-ft-secondary hover:bg-ft-hover hover:text-ft-primary"
              >
                <X className="h-4 w-4" />
              </button>
            </div>

            <div className="space-y-3">
              <div>
                <label className="mb-1.5 block text-ft-meta text-ft-secondary">歌单名称</label>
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
                <label className="mb-1.5 block text-ft-meta text-ft-secondary">简介（可选）</label>
                <textarea
                  value={editDesc}
                  onChange={(e) => setEditDesc(e.target.value)}
                  rows={3}
                  className="w-full resize-none rounded-xl border border-ft-border-strong bg-ft-input p-3 text-ft-body text-ft-primary focus:border-ft-primary/40 focus:outline-none"
                  maxLength={300}
                />
              </div>
              {editError && <p className="text-ft-meta text-rose-500">{editError}</p>}
            </div>

            <div className="flex items-center justify-end gap-2 pt-1">
              <button
                type="button"
                disabled={editBusy}
                onClick={() => setEditOpen(false)}
                className="h-9 rounded-full bg-ft-elevated px-4 text-ft-body text-ft-primary transition-colors hover:bg-ft-active"
              >
                取消
              </button>
              <button
                type="submit"
                disabled={editBusy}
                className="flex h-9 items-center gap-2 rounded-full bg-ft-accent px-5 text-ft-body font-medium text-ft-accent-fg transition-colors hover:bg-ft-accent-hover disabled:opacity-50"
              >
                {editBusy && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
                <span>保存</span>
              </button>
            </div>
          </form>
        </div>
      )}

      {/* Delete Playlist Confirmation Modal */}
      {deletePresence.mounted && detail && (
        <div
          className={`fixed inset-0 z-[100] flex items-center justify-center bg-black/65 p-4 backdrop-blur-sm ${
            deletePresence.exiting ? 'ft-backdrop-exit pointer-events-none' : 'ft-backdrop-enter'
          }`}
          onClick={() => !deleteBusy && setDeleteConfirmOpen(false)}
        >
          <div
            onClick={(e) => e.stopPropagation()}
            className={`w-full max-w-sm space-y-4 rounded-2xl border border-ft-border-strong bg-ft-popover p-5 shadow-ft-popover ${
              deletePresence.exiting ? 'ft-dialog-exit' : 'ft-dialog-enter'
            }`}
          >
            <h3 className="text-ft-section font-semibold text-ft-primary">删除歌单</h3>
            <p className="text-ft-nav leading-relaxed text-ft-secondary">
              确定要永久删除歌单「{detail.name}」吗？此操作无法撤销，曲库中的原歌曲不会被删除。
            </p>
            <div className="flex items-center justify-end gap-2 pt-1">
              <button
                type="button"
                disabled={deleteBusy}
                onClick={() => setDeleteConfirmOpen(false)}
                className="h-9 rounded-full bg-ft-elevated px-4 text-ft-body text-ft-primary transition-colors hover:bg-ft-active"
              >
                取消
              </button>
              <button
                type="button"
                disabled={deleteBusy}
                onClick={() => void handleConfirmDelete()}
                className="flex h-9 items-center gap-2 rounded-full bg-rose-500 px-5 text-ft-body font-medium text-white transition-colors hover:bg-rose-400 disabled:opacity-50"
              >
                {deleteBusy && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
                <span>删除</span>
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};

export default PlaylistDetailView;
