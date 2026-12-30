import { t as translate, useLocale, type MessageKey } from '../../i18n';
import { describeError } from '../../i18n/errorMessages';
import { FAVORITE_PLAYLIST_NAME } from '../../i18n/keys';
import { FormEvent, useCallback, useEffect, useRef, useState } from 'react';
import {
  ChevronDown,
  Clock,
  Compass,
  Disc,
  Home,
  Library,
  ListMusic,
  Pencil,
  Pin,
  PinOff,
  Plus,
  Star,
  Trash2,
  User,
  X,
} from 'lucide-react';
import { resolveMediaUrl, resolvePlaylistCoverUrl } from '../../lib/media';
import { useNavStore, type PrimaryNavTab } from '../../stores/navStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import type { PlaylistSummary } from '../../types/ipc';
import { BrandMark } from '../common/BrandMark';
import { CoverImage } from '../common/CoverImage';
import { ErrorState } from '../common/ErrorState';
import { openContextMenu } from '../common/ContextMenuHost';
import { ConfirmDialog, Modal } from '../common/Modal';

function SidebarPlaylistThumb({ cover, name }: { cover: string | null; name: string }) {
  useLocale();
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    setFailed(false);
  }, [cover]);

  if (cover && !failed) {
    return (
      <img
        src={cover}
        alt={name}
        loading="lazy"
        onError={() => setFailed(true)}
        className="h-8 w-8 shrink-0 rounded bg-ft-elevated object-cover"
      />
    );
  }

  return (
    <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded bg-ft-elevated text-ft-secondary">
      <ListMusic className="h-4 w-4" />
    </div>
  );
}

const EXPLORE_NAV: Array<{ id: PrimaryNavTab; label: MessageKey; icon: typeof Home }> = [
  { id: 'home', label: "首页", icon: Home },
  { id: 'discover', label: "发现", icon: Compass },
  { id: 'library', label: "资料库", icon: Library },
];

const PINNED_COLLAPSE_LIMIT = 3;

export function Sidebar() {
  useLocale();
  const route = useNavStore((s) => s.route);
  const setPrimaryTab = useNavStore((s) => s.setPrimaryTab);
  const openArtist = useNavStore((s) => s.openArtist);
  const openAlbum = useNavStore((s) => s.openAlbum);
  const openPlaylist = useNavStore((s) => s.openPlaylist);

  const playlists = usePlaylistStore((s) => s.playlists);
  const playlistLoading = usePlaylistStore((s) => s.loading);
  const favoritePlaylistId = usePlaylistStore((s) => s.favoritePlaylistId);
  const pinnedItems = usePlaylistStore((s) => s.pinnedItems);
  const playlistError = usePlaylistStore((s) => s.playlistsError);
  const refreshPlaylists = usePlaylistStore((s) => s.refreshPlaylists);
  const createPlaylist = usePlaylistStore((s) => s.createPlaylist);
  const updatePlaylist = usePlaylistStore((s) => s.updatePlaylist);
  const deletePlaylist = usePlaylistStore((s) => s.deletePlaylist);
  const refreshFavorites = usePlaylistStore((s) => s.refreshFavorites);
  const togglePin = usePlaylistStore((s) => s.togglePin);

  const [creating, setCreating] = useState(false);
  const [newName, setNewName] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [renamingPlaylist, setRenamingPlaylist] = useState<PlaylistSummary | null>(null);
  const [renameDraft, setRenameDraft] = useState('');
  const [renameSubmitting, setRenameSubmitting] = useState(false);
  const [deletingPlaylist, setDeletingPlaylist] = useState<PlaylistSummary | null>(null);
  const [deleteSubmitting, setDeleteSubmitting] = useState(false);
  const [pinnedExpanded, setPinnedExpanded] = useState(false);
  const [scrolling, setScrolling] = useState(false);
  const scrollTimerRef = useRef<number | null>(null);

  useEffect(() => {
    return () => {
      if (scrollTimerRef.current !== null) {
        window.clearTimeout(scrollTimerRef.current);
      }
    };
  }, []);

  const handleSidebarScroll = useCallback(() => {
    setScrolling(true);
    if (scrollTimerRef.current !== null) {
      window.clearTimeout(scrollTimerRef.current);
    }
    scrollTimerRef.current = window.setTimeout(() => {
      setScrolling(false);
      scrollTimerRef.current = null;
    }, 1000);
  }, []);

  const favoritePlaylist = playlists.find((p) => p.kind === 'favorite') ?? null;
  const customPlaylists = playlists.filter((p) => p.kind !== 'favorite');
  const resolvedFavId = favoritePlaylist?.id ?? favoritePlaylistId;
  const isFavActive =
    resolvedFavId !== null && route.kind === 'playlist' && route.playlistId === resolvedFavId;
  const isHistoryActive = route.kind === 'history';

  const handleOpenFavorites = async () => {
    if (resolvedFavId) {
      openPlaylist(resolvedFavId);
      return;
    }
    await refreshFavorites();
    const id = usePlaylistStore.getState().favoritePlaylistId;
    if (id) openPlaylist(id);
  };

  const handleCreatePlaylist = async (e: FormEvent) => {
    e.preventDefault();
    const trimmed = newName.trim();
    if (!trimmed || submitting) return;
    setSubmitting(true);
    const created = await createPlaylist(trimmed);
    setSubmitting(false);
    if (created) {
      setNewName('');
      setCreating(false);
      openPlaylist(created.id);
    }
  };

  const handleRenameSubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (!renamingPlaylist || renameSubmitting) return;
    const trimmed = renameDraft.trim();
    if (!trimmed) return;
    setRenameSubmitting(true);
    try {
      const updated = await updatePlaylist(renamingPlaylist.id, renamingPlaylist.revision, trimmed);
      if (updated) {
        setRenamingPlaylist(null);
        setRenameDraft('');
      }
    } finally {
      setRenameSubmitting(false);
    }
  };

  const handleConfirmDeletePlaylist = async () => {
    if (!deletingPlaylist || deleteSubmitting) return;
    const target = deletingPlaylist;
    setDeleteSubmitting(true);
    try {
      const ok = await deletePlaylist(target.id, target.revision);
      if (ok) {
        setDeletingPlaylist(null);
        if (route.kind === 'playlist' && route.playlistId === target.id) {
          setPrimaryTab('home');
        }
      }
    } finally {
      setDeleteSubmitting(false);
    }
  };

  return (
    <aside className="flex w-[228px] shrink-0 flex-col border-r border-ft-border bg-ft-sidebar transition-colors duration-200">
      {/* Top Brand Header (seamless, generous breathing room, draggable) */}
      <div
        data-tauri-drag-region
        className="flex shrink-0 select-none items-center gap-3 px-5 pb-4 pt-5"
      >
        <BrandMark className="h-8 w-8 shrink-0 pointer-events-none" />
        <span
          data-tauri-drag-region
          className="font-display text-ft-section font-bold tracking-tight text-ft-primary"
        >
          FlareTune
        </span>
      </div>

      {/* Unified Scrollable Navigation & Playlists */}
      <div
        onScroll={handleSidebarScroll}
        className={`ft-sidebar-scroll flex-1 overflow-y-auto px-4 pb-6 pt-1${
          scrolling ? ' is-scrolling' : ''
        }`}
      >
        {/* Section 1: Explore */}
        <nav className="space-y-1" aria-label={translate("探索导航")}>
          {EXPLORE_NAV.map((item) => {
            const Icon = item.icon;
            const active = route.kind === item.id;
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => setPrimaryTab(item.id)}
                className={`relative flex w-full items-center gap-3 rounded-lg px-3 py-2.5 text-ft-body transition-all duration-150 active:scale-[0.98] ${
                  active
                    ? 'bg-ft-active font-semibold text-ft-primary'
                    : 'text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
                }`}
              >
                <span
                  aria-hidden="true"
                  className={`absolute left-1.5 top-2.5 bottom-2.5 w-[3px] rounded-full bg-ft-primary transition-all duration-[180ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
                    active ? 'scale-y-100 opacity-100' : 'scale-y-0 opacity-0'
                  }`}
                />
                <Icon className="h-[19px] w-[19px] shrink-0" />
                <span className="truncate">{translate(item.label)}</span>
              </button>
            );
          })}
        </nav>

        <div className="my-4 border-t border-ft-border" />

        {/* Section 2: Personal High-Frequency (Favorites + Recent History + Pinned) */}
        <div className="mb-5 space-y-1">
          <div className="mb-2 px-2 text-ft-meta font-medium tracking-wider text-ft-muted">
            {translate("我的音乐")}
          </div>

          <button
            type="button"
            onClick={() => void handleOpenFavorites()}
            className={`relative flex w-full items-center gap-3 rounded-lg px-3 py-2.5 text-ft-body transition-all duration-150 active:scale-[0.98] ${
              isFavActive
                ? 'bg-ft-active font-semibold text-ft-primary'
                : 'text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
            }`}
          >
            <span
              aria-hidden="true"
              className={`absolute left-1.5 top-2.5 bottom-2.5 w-[3px] rounded-full bg-ft-primary transition-all duration-[180ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
                isFavActive ? 'scale-y-100 opacity-100' : 'scale-y-0 opacity-0'
              }`}
            />
            <Star className="h-[19px] w-[19px] shrink-0 fill-rose-500 text-rose-500" />
            <span className="flex-1 truncate text-left">{translate("我的收藏")}</span>
          </button>

          <button
            type="button"
            onClick={() => setPrimaryTab('history')}
            className={`relative flex w-full items-center gap-3 rounded-lg px-3 py-2.5 text-ft-body transition-all duration-150 active:scale-[0.98] ${
              isHistoryActive
                ? 'bg-ft-active font-semibold text-ft-primary'
                : 'text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
            }`}
          >
            <span
              aria-hidden="true"
              className={`absolute left-1.5 top-2.5 bottom-2.5 w-[3px] rounded-full bg-ft-primary transition-all duration-[180ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
                isHistoryActive ? 'scale-y-100 opacity-100' : 'scale-y-0 opacity-0'
              }`}
            />
            <Clock className="h-[19px] w-[19px] shrink-0 text-ft-secondary" />
            <span className="truncate">{translate("最近播放")}</span>
          </button>

          {/* Pinned items */}
          {pinnedItems.length > 0 &&
            (() => {
              const hasOverflowPinned = pinnedItems.length > PINNED_COLLAPSE_LIMIT;
              const visiblePinnedItems = hasOverflowPinned
                ? pinnedItems.slice(0, PINNED_COLLAPSE_LIMIT)
                : pinnedItems;
              const overflowPinnedItems = hasOverflowPinned
                ? pinnedItems.slice(PINNED_COLLAPSE_LIMIT)
                : [];

              const renderPinnedItem = (item: (typeof pinnedItems)[number], hidden = false) => {
                const isGroup = item.kind === 'artist' && item.id.startsWith('art_grp_');
                const active =
                  (item.kind === 'artist' &&
                    route.kind === 'artist' &&
                    route.artistId === item.id) ||
                  (item.kind === 'album' && route.kind === 'album' && route.albumId === item.id);
                const label = item.name || item.title || item.id;
                const cover = resolveMediaUrl(item.coverUrl);

                return (
                  <div
                    key={`${item.kind}_${item.id}_${item.source ?? ''}`}
                    className={`group flex items-center gap-2 rounded-lg px-2 py-1.5 transition-all duration-150 ${
                      active
                        ? 'bg-ft-active text-ft-primary'
                        : 'text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
                    }`}
                  >
                    <button
                      type="button"
                      tabIndex={hidden ? -1 : 0}
                      onClick={() => {
                        if (item.kind === 'artist') {
                          openArtist(item.id, isGroup ? null : (item.source ?? null));
                        } else if (item.kind === 'album') {
                          openAlbum(item.id);
                        }
                      }}
                      className="flex min-w-0 flex-1 items-center gap-2.5 text-left"
                    >
                      <div
                        className={`h-7 w-7 shrink-0 overflow-hidden bg-ft-elevated ${
                          item.kind === 'artist' ? 'rounded-full' : 'rounded'
                        }`}
                      >
                        <CoverImage
                          src={cover}
                          alt={label}
                          iconClassName="h-3.5 w-3.5"
                          fallback={
                            item.kind === 'artist' ? (
                              <User className="h-3.5 w-3.5" />
                            ) : (
                              <Disc className="h-3.5 w-3.5" />
                            )
                          }
                          className="h-full w-full object-cover"
                        />
                      </div>
                      <div className="min-w-0 flex-1">
                        <div className="truncate text-ft-nav font-medium text-ft-primary">
                          {label}
                        </div>
                        {item.kind === 'album' && item.artist && (
                          <div className="truncate text-ft-meta text-ft-muted">{item.artist}</div>
                        )}
                      </div>
                    </button>
                    <button
                      type="button"
                      tabIndex={hidden ? -1 : 0}
                      onClick={() =>
                        void togglePin({
                          kind: item.kind === 'album' ? 'album' : 'artist',
                          id: item.id,
                          source: isGroup ? null : (item.source ?? null),
                        })
                      }
                      title={translate("取消固定")}
                      aria-label={translate("取消固定 {p0}", { p0: (label) })}
                      className="shrink-0 rounded p-1 text-ft-muted opacity-0 transition-opacity hover:bg-ft-hover hover:text-ft-primary focus-visible:opacity-100 group-hover:opacity-100 group-focus-within:opacity-100"
                    >
                      <PinOff className="h-3 w-3" />
                    </button>
                  </div>
                );
              };

              return (
                <div className="pt-2.5">
                  <div className="mb-1 flex items-center gap-1.5 px-2 text-ft-meta font-medium tracking-wider text-ft-muted">
                    <Pin className="h-3 w-3" />
                    <span>{translate("已固定")}</span>
                  </div>
                  <div className="space-y-0.5">
                    {visiblePinnedItems.map((item) => renderPinnedItem(item, false))}
                  </div>
                  {hasOverflowPinned && (
                    <>
                      <div
                        aria-hidden={!pinnedExpanded}
                        className={`grid transition-[grid-template-rows,opacity] duration-[200ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
                          pinnedExpanded
                            ? 'grid-rows-[1fr] opacity-100'
                            : 'pointer-events-none grid-rows-[0fr] opacity-0'
                        }`}
                      >
                        <div className="overflow-hidden">
                          <div className="space-y-0.5 pt-0.5">
                            {overflowPinnedItems.map((item) =>
                              renderPinnedItem(item, !pinnedExpanded)
                            )}
                          </div>
                        </div>
                      </div>
                      <button
                        type="button"
                        onClick={() => setPinnedExpanded((v) => !v)}
                        aria-expanded={pinnedExpanded}
                        className="mt-0.5 flex w-full items-center gap-1.5 rounded-lg px-2 py-1.5 text-ft-meta text-ft-muted transition-colors hover:bg-ft-hover hover:text-ft-primary"
                      >
                        <ChevronDown
                          className={`h-3.5 w-3.5 transition-transform duration-[200ms] ${
                            pinnedExpanded ? 'rotate-180' : ''
                          }`}
                        />
                        <span>
                          {pinnedExpanded
                            ? translate("收起")
                            : translate("展开全部 ({p0})", { p0: (pinnedItems.length) })}
                        </span>
                      </button>
                    </>
                  )}
                </div>
              );
            })()}
        </div>

        <div className="mb-3 border-t border-ft-border" />

        {/* Section 3: Custom Playlists (excluding duplicate Favorites) */}
        <div>
          <div className="mt-5 mb-2 flex items-center justify-between px-2">
            <span className="text-ft-meta font-medium tracking-wider text-ft-muted">
              {translate("自建歌单")}
            </span>
            <button
              type="button"
              onClick={() => setCreating((v) => !v)}
              title={translate("新建歌单")}
              aria-label={translate("新建歌单")}
              className="flex h-6 w-6 items-center justify-center rounded-md text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
            >
              <Plus className="h-3.5 w-3.5" />
            </button>
          </div>

          <div
            className={`grid transition-[grid-template-rows,opacity] duration-[180ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
              creating ? 'mb-2 grid-rows-[1fr] opacity-100' : 'grid-rows-[0fr] opacity-0'
            }`}
          >
            <div className="overflow-hidden">
              <form onSubmit={handleCreatePlaylist} className="flex items-center gap-1 px-1 py-0.5">
                <input
                  type="text"
                  tabIndex={creating ? 0 : -1}
                  value={newName}
                  onChange={(e) => setNewName(e.target.value)}
                  placeholder={translate("歌单名称")}
                  className="h-7 min-w-0 flex-1 rounded-md border border-ft-border-strong bg-ft-surface px-2 text-ft-meta text-ft-primary placeholder-ft-muted outline-none focus:border-ft-primary/40"
                />
                <button
                  type="submit"
                  tabIndex={creating ? 0 : -1}
                  disabled={submitting || !newName.trim()}
                  className="h-7 shrink-0 rounded-md bg-ft-accent px-2 text-ft-meta font-medium text-ft-accent-fg disabled:opacity-40"
                >
                  
                  {translate("创建")}
                </button>
                <button
                  type="button"
                  tabIndex={creating ? 0 : -1}
                  onClick={() => {
                    setCreating(false);
                    setNewName('');
                  }}
                  aria-label={translate("取消新建歌单")}
                  className="flex h-7 w-6 shrink-0 items-center justify-center rounded text-ft-secondary hover:text-ft-primary"
                >
                  <X className="h-3.5 w-3.5" />
                </button>
              </form>
            </div>
          </div>

          {customPlaylists.length === 0 ? (
            playlistLoading && !playlistError ? (
              <div className="space-y-1 px-1 py-1" role="status" aria-label={translate("正在加载歌单…")}>
                {Array.from({ length: 3 }, (_, idx) => (
                  <div key={idx} className="flex items-center gap-2.5 rounded-lg px-2 py-1.5">
                    <div className="h-8 w-8 shrink-0 animate-pulse rounded bg-ft-elevated" />
                    <div className="min-w-0 flex-1 space-y-1.5">
                      <div className="h-3 w-2/3 animate-pulse rounded bg-ft-elevated" />
                      <div className="h-2.5 w-1/3 animate-pulse rounded bg-ft-elevated/70" />
                    </div>
                  </div>
                ))}
              </div>
            ) : playlistError ? (
              <ErrorState
                inline
                title={translate("歌单加载失败")}
                description={describeError(playlistError, "请稍后重试")}
                onRetry={() => void refreshPlaylists()}
                className="mx-1"
              />
            ) : (
              <p className="px-2 py-2 text-ft-meta text-ft-muted">{translate("暂无自建歌单")}</p>
            )
          ) : (
            <div className="space-y-0.5">
              {customPlaylists.map((pl) => {
                const active = route.kind === 'playlist' && route.playlistId === pl.id;
                return (
                  <button
                    key={pl.id}
                    type="button"
                    onClick={() => openPlaylist(pl.id)}
                    onContextMenu={(e) => {
                      e.preventDefault();
                      e.stopPropagation();
                      openContextMenu(
                        e.clientX,
                        e.clientY,
                        [
                          {
                            id: 'open-playlist',
                            label: translate("打开歌单"),
                            icon: <ListMusic className="h-4 w-4" />,
                            onSelect: () => openPlaylist(pl.id),
                          },
                          {
                            id: 'rename-playlist',
                            label: translate("重命名歌单"),
                            icon: <Pencil className="h-4 w-4" />,
                            onSelect: () => {
                              setRenamingPlaylist(pl);
                              setRenameDraft(pl.name);
                            },
                          },
                          {
                            id: 'delete-playlist',
                            label: translate("删除歌单"),
                            icon: <Trash2 className="h-4 w-4" />,
                            danger: true,
                            dividerBefore: true,
                            onSelect: () => setDeletingPlaylist(pl),
                          },
                        ],
                        { ariaLabelKey: "{p0} 歌单选项", ariaLabelParams: { p0: pl.kind === 'favorite' ? translate(FAVORITE_PLAYLIST_NAME) : pl.name } }
                      );
                    }}
                    className={`flex w-full items-center gap-2.5 rounded-lg px-2 py-1.5 text-left transition-all duration-150 active:scale-[0.98] ${
                      active
                        ? 'bg-ft-active text-ft-primary'
                        : 'text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
                    }`}
                  >
                    <SidebarPlaylistThumb
                      cover={resolvePlaylistCoverUrl(pl)}
                      name={pl.kind === 'favorite' ? translate(FAVORITE_PLAYLIST_NAME) : pl.name}
                    />
                    <div className="min-w-0 flex-1">
                      <div className="truncate text-ft-nav font-medium text-ft-primary">
                        {pl.kind === 'favorite' ? translate(FAVORITE_PLAYLIST_NAME) : pl.name}
                      </div>
                      <div className="text-ft-meta tabular-nums text-ft-muted">
                        {translate("{p0} 首", { p0: pl.songCount, count: pl.songCount })}
                      </div>
                    </div>
                  </button>
                );
              })}
            </div>
          )}
        </div>
      </div>

      <Modal
        open={renamingPlaylist !== null}
        onClose={() => {
          if (!renameSubmitting) setRenamingPlaylist(null);
        }}
        title={translate("重命名歌单")}
        maxWidthClassName="max-w-sm"
        busy={renameSubmitting}
      >
        <form onSubmit={(e) => void handleRenameSubmit(e)} className="space-y-4">
          <input
            type="text"
            value={renameDraft}
            onChange={(e) => setRenameDraft(e.target.value)}
            placeholder={translate("歌单名称")}
            autoFocus
            className="h-10 w-full rounded-xl border border-ft-border-strong bg-ft-surface px-3 text-ft-body text-ft-primary placeholder-ft-muted outline-none focus:border-ft-primary/40"
          />
          <div className="flex items-center justify-end gap-2">
            <button
              type="button"
              disabled={renameSubmitting}
              onClick={() => setRenamingPlaylist(null)}
              className="rounded-xl px-3.5 py-1.5 text-ft-nav font-medium text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary disabled:opacity-40"
            >
              
              {translate("取消")}
            </button>
            <button
              type="submit"
              disabled={renameSubmitting || !renameDraft.trim()}
              className="rounded-xl bg-ft-accent px-4 py-1.5 text-ft-nav font-medium text-ft-accent-fg transition-opacity hover:bg-ft-accent-hover disabled:opacity-40"
            >
              
              {translate("保存")}
            </button>
          </div>
        </form>
      </Modal>

      <ConfirmDialog
        open={deletingPlaylist !== null}
        onClose={() => {
          if (!deleteSubmitting) setDeletingPlaylist(null);
        }}
        onConfirm={() => void handleConfirmDeletePlaylist()}
        title={translate("删除歌单")}
        description={
          deletingPlaylist
            ? translate("确定要永久删除歌单「{p0}」吗？此操作无法撤销。", {
                p0: deletingPlaylist.kind === 'favorite' ? translate(FAVORITE_PLAYLIST_NAME) : deletingPlaylist.name,
              })
            : ''
        }
        confirmLabel={translate("删除")}
        danger
        busy={deleteSubmitting}
      />
    </aside>
  );
}
