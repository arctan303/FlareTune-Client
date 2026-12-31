import { compareByLocale, t as translate, useLocale, type MessageKey } from '../../i18n';
import { describeError } from '../../i18n/errorMessages';
import { FormEvent, useMemo, useState } from 'react';
import {
  Disc3,
  ListMusic,
  Loader2,
  MoreVertical,
  Plus,
  RefreshCw,
  Trash2,
  User,
  Users,
} from 'lucide-react';
import { useRetainedValue } from '../../hooks/usePresence';
import { resolveMediaUrl, resolvePlaylistCoverUrl } from '../../lib/media';
import {
  buildAlbumMenuItems,
  buildArtistMenuItems,
  buildSortSubmenu,
} from '../../lib/menuBuilders';
import { useNavStore } from '../../stores/navStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import type { LibraryPinItem, PlaylistSummary } from '../../types/ipc';
import { FavoriteCoverArt } from '../common/FavoriteCoverArt';
import { ConfirmDialog, Modal } from '../common/Modal';
import { CascadeMenu, type CascadeMenuItem } from '../common/CascadeMenu';
import { CoverImage } from '../common/CoverImage';
import { openContextMenu } from '../common/ContextMenuHost';
import { ErrorState } from '../common/ErrorState';
import { SlidingTabs } from '../common/SlidingTabs';

type LibraryKindFilter = 'all' | 'playlists' | 'artists' | 'albums';
type LibrarySort = 'default' | 'name_asc' | 'name_desc';

const FILTER_TABS: Array<{ id: LibraryKindFilter; label: MessageKey }> = [
  { id: 'all', label: "全部" },
  { id: 'playlists', label: "歌单" },
  { id: 'artists', label: "歌手" },
  { id: 'albums', label: "专辑" },
];

type LibraryCardEntry =
  | { kind: 'playlist'; key: string; name: string; playlist: PlaylistSummary }
  | { kind: 'artist'; key: string; name: string; pin: LibraryPinItem }
  | { kind: 'album'; key: string; name: string; pin: LibraryPinItem };

/**
 * Personal Library View (aligned with Web AllPlaylistsView & Android Library):
 * - Unified grid of personal playlists (Favorites + custom playlists) and pinned artists/albums
 * - Filter pills: 全部 / 歌单 / 歌手 / 专辑
 * - Top-right max 2 pure-icon buttons: `[+ 新建歌单]` + `[⋮ 完整菜单]`
 */
export function LibraryView() {
  const locale = useLocale();
  // Recompute translated tab labels when the UI language changes.
  const filterTabs = useMemo(
    () => FILTER_TABS.map((tab) => ({ ...tab, label: translate(tab.label) })),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [locale]
  );
  const [kindFilter, setKindFilter] = useState<LibraryKindFilter>('all');
  const [sortBy, setSortBy] = useState<LibrarySort>('default');

  const [createOpen, setCreateOpen] = useState(false);
  const [newName, setNewName] = useState('');
  const [newDesc, setNewDesc] = useState('');
  const [creating, setCreating] = useState(false);

  const [pendingDeletePlaylist, setPendingDeletePlaylist] = useState<PlaylistSummary | null>(null);
  const [deleteBusy, setDeleteBusy] = useState(false);
  const displayDeletePlaylist = useRetainedValue(pendingDeletePlaylist);

  const playlists = usePlaylistStore((s) => s.playlists);
  const pinnedItems = usePlaylistStore((s) => s.pinnedItems);
  const loading = usePlaylistStore((s) => s.loading);
  const libraryError = usePlaylistStore((s) => s.playlistsError ?? s.pinsError);
  const createPlaylist = usePlaylistStore((s) => s.createPlaylist);
  const deletePlaylist = usePlaylistStore((s) => s.deletePlaylist);
  const loadAll = usePlaylistStore((s) => s.loadAll);

  const openPlaylist = useNavStore((s) => s.openPlaylist);
  const openArtist = useNavStore((s) => s.openArtist);
  const openAlbum = useNavStore((s) => s.openAlbum);
  const openArtistManage = useNavStore((s) => s.openArtistManage);

  const entries = useMemo<LibraryCardEntry[]>(() => {
    const list: LibraryCardEntry[] = [];

    if (kindFilter === 'all' || kindFilter === 'playlists') {
      for (const pl of playlists) {
        list.push({
          kind: 'playlist',
          key: `pl:${pl.id}`,
          name: pl.kind === 'favorite' ? translate("我的收藏") : pl.name,
          playlist: pl,
        });
      }
    }

    for (const pin of pinnedItems) {
      if (pin.kind === 'artist' && (kindFilter === 'all' || kindFilter === 'artists')) {
        list.push({
          kind: 'artist',
          key: `artist:${pin.id}:${pin.source ?? ''}`,
          name: pin.name || pin.title || pin.id,
          pin,
        });
      } else if (pin.kind === 'album' && (kindFilter === 'all' || kindFilter === 'albums')) {
        list.push({
          kind: 'album',
          key: `album:${pin.id}`,
          name: pin.title || pin.name || pin.id,
          pin,
        });
      }
    }

    if (sortBy === 'default') return list;
    const copy = [...list];
    copy.sort((a, b) => {
      // Keep Favorites pinned first in playlist/all views
      if (a.kind === 'playlist' && a.playlist.kind === 'favorite') return -1;
      if (b.kind === 'playlist' && b.playlist.kind === 'favorite') return 1;
      const cmp = compareByLocale(a.name, b.name);
      return sortBy === 'name_asc' ? cmp : -cmp;
    });
    return copy;
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [playlists, pinnedItems, kindFilter, sortBy, locale]);

  const handleCreateSubmit = async (e: FormEvent) => {
    e.preventDefault();
    const trimmed = newName.trim();
    if (!trimmed || creating) return;
    setCreating(true);
    const created = await createPlaylist(trimmed, newDesc.trim() || undefined);
    setCreating(false);
    if (created) {
      setNewName('');
      setNewDesc('');
      setCreateOpen(false);
      openPlaylist(created.id);
    }
  };

  const handleConfirmDelete = async () => {
    if (!pendingDeletePlaylist || deleteBusy) return;
    setDeleteBusy(true);
    const ok = await deletePlaylist(pendingDeletePlaylist.id, pendingDeletePlaylist.revision);
    setDeleteBusy(false);
    if (ok) {
      setPendingDeletePlaylist(null);
    }
  };

  const buildPlaylistCardMenu = (pl: PlaylistSummary): CascadeMenuItem[] => {
    const isFav = pl.kind === 'favorite';
    const items: CascadeMenuItem[] = [
      {
        id: 'open-pl',
        label: translate("查看歌单"),
        icon: <ListMusic className="h-4 w-4" />,
        onSelect: () => openPlaylist(pl.id),
      },
    ];
    if (!isFav) {
      items.push({
        id: 'delete-pl',
        label: translate("删除歌单"),
        icon: <Trash2 className="h-4 w-4" />,
        danger: true,
        dividerBefore: true,
        onSelect: () => {
          setPendingDeletePlaylist(pl);
        },
      });
    }
    return items;
  };

  const topbarMenuItems = useMemo<CascadeMenuItem[]>(
    () => [
      {
        id: 'new-playlist',
        label: translate("新建歌单"),
        icon: <Plus className="h-4 w-4" />,
        onSelect: () => setCreateOpen(true),
      },
      {
        ...buildSortSubmenu(
          sortBy,
          [
            { value: 'default', label: translate("默认顺序") },
            { value: 'name_asc', label: translate("名称 (A-Z)") },
            { value: 'name_desc', label: translate("名称 (Z-A)") },
          ],
          (v) => setSortBy(v as LibrarySort)
        ),
        dividerBefore: true,
      },
      {
        id: 'manage-artists',
        label: translate("管理总歌手"),
        icon: <Users className="h-4 w-4" />,
        dividerBefore: true,
        onSelect: () => openArtistManage(),
      },
      {
        id: 'refresh-library',
        label: translate("刷新资料库"),
        icon: <RefreshCw className="h-4 w-4" />,
        onSelect: () => void loadAll(),
      },
    ],
    // locale intentionally retriggers translated menu items
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [sortBy, openArtistManage, loadAll, locale]
  );

  return (
    <div className="flex-1 overflow-y-auto px-7 py-6">
      <div className="ft-content-fade w-full space-y-6 pb-12">
        {/* Header: Title + Kind Filter Pills + max 2 pure-icon actions */}
        <div className="space-y-4">
          <div className="flex items-center justify-between gap-3">
            <h1 className="font-display text-ft-page font-bold tracking-tight text-ft-primary">
              
              {translate("资料库")}
            </h1>

            <div className="flex items-center gap-1.5">
              <button
                type="button"
                onClick={() => setCreateOpen(true)}
                title={translate("新建歌单")}
                aria-label={translate("新建歌单")}
                className="flex h-[34px] w-[34px] items-center justify-center rounded-full border border-ft-border bg-ft-surface text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
              >
                <Plus className="h-4 w-4" />
              </button>
              <CascadeMenu
                items={topbarMenuItems}
                ariaLabel={translate("资料库更多操作")}
                align="right"
                triggerClassName="flex h-[34px] w-[34px] items-center justify-center rounded-full border border-ft-border bg-ft-surface text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
              />
            </div>
          </div>

          <SlidingTabs<LibraryKindFilter>
            items={filterTabs}
            value={kindFilter}
            onChange={setKindFilter}
            ariaLabel={translate("资料库分类")}
            className="inline-flex flex-wrap items-center gap-1.5"
            indicatorClassName="rounded-full bg-ft-accent"
            tabClassName="rounded-full px-3.5 py-1 text-ft-meta font-medium"
            activeTabClassName="text-ft-accent-fg"
            inactiveTabClassName="bg-ft-input text-ft-secondary hover:bg-ft-hover hover:text-ft-primary"
          />
        </div>

        {/* Grid */}
        {loading && entries.length === 0 ? (
          <div className="grid animate-pulse grid-cols-[repeat(auto-fill,minmax(180px,1fr))] gap-4">
            {Array.from({ length: 10 }).map((_, idx) => (
              <div key={idx} className="space-y-2 p-2">
                <div className="aspect-square rounded-xl bg-ft-elevated" />
                <div className="h-3.5 w-24 rounded bg-ft-elevated" />
                <div className="h-3 w-16 rounded bg-ft-elevated" />
              </div>
            ))}
          </div>
        ) : entries.length === 0 && libraryError ? (
          <ErrorState
            title={translate("资料库加载失败")}
            description={libraryError.message || translate("请稍后重试")}
            onRetry={() => void loadAll()}
          />
        ) : entries.length === 0 ? (
          <div className="flex h-56 flex-col items-center justify-center gap-2 text-center text-ft-body text-ft-muted">
            <ListMusic className="h-8 w-8 opacity-40" />
            <p>{translate("资料库中暂无内容")}</p>
          </div>
        ) : (
          <div className="space-y-4">
            {libraryError && !loading && (
              <ErrorState
                inline
                title={translate("资料库同步失败")}
                description={describeError(libraryError, "请稍后重试")}
                onRetry={() => void loadAll()}
              />
            )}
            <div className="grid grid-cols-[repeat(auto-fill,minmax(180px,1fr))] gap-4">
              {entries.map((entry) => {
                if (entry.kind === 'playlist') {
                  const pl = entry.playlist;
                  const isFav = pl.kind === 'favorite';
                  const cover = resolvePlaylistCoverUrl(pl);
                  const menu = buildPlaylistCardMenu(pl);

                  return (
                    <div
                      key={entry.key}
                      role="button"
                      tabIndex={0}
                      onClick={() => openPlaylist(pl.id)}
                      onKeyDown={(e) => {
                        if (e.key === 'Enter' || e.key === ' ') {
                          e.preventDefault();
                          openPlaylist(pl.id);
                        }
                      }}
                      onContextMenu={(e) => {
                        e.preventDefault();
                        e.stopPropagation();
                        openContextMenu(e.clientX, e.clientY, menu, {
                          ariaLabelKey: "{p0} 歌单选项", ariaLabelParams: { p0: (entry.name) },
                        });
                      }}
                      className="group relative flex cursor-pointer flex-col gap-2 rounded-2xl p-2 text-left transition-colors hover:bg-ft-hover"
                    >
                      <div className="relative aspect-square w-full overflow-hidden rounded-xl border border-ft-border bg-ft-elevated">
                        {isFav ? (
                          <FavoriteCoverArt iconClassName="h-14 w-14" />
                        ) : cover ? (
                          <CoverImage
                            src={cover}
                            alt={entry.name}
                            loading="lazy"
                            iconClassName="h-10 w-10"
                            className="h-full w-full object-cover transition-transform duration-300 group-hover:scale-105"
                          />
                        ) : (
                          <div className="flex h-full w-full items-center justify-center text-ft-muted">
                            <ListMusic className="h-10 w-10" />
                          </div>
                        )}
                        <div
                          className="absolute right-2 top-2 z-10"
                          onClick={(e) => e.stopPropagation()}
                        >
                          <CascadeMenu
                            items={menu}
                            ariaLabel={translate("{p0} 更多操作", { p0: (entry.name) })}
                            trigger={<MoreVertical className="h-4 w-4" />}
                            triggerClassName="flex h-7 w-7 items-center justify-center rounded-full bg-black/65 text-zinc-200 opacity-0 backdrop-blur-md transition-all duration-150 hover:bg-black/85 hover:text-white group-hover:opacity-100 group-focus-within:opacity-100 focus:opacity-100"
                          />
                        </div>
                      </div>
                      <div className="min-w-0">
                        <div className="truncate text-ft-body font-medium text-ft-primary">
                          {entry.name}
                        </div>
                        <div className="mt-0.5 truncate text-ft-meta tabular-nums text-ft-secondary">
                          {translate("歌单 · {p0} 首", { p0: pl.songCount, count: pl.songCount })}
                        </div>
                      </div>
                    </div>
                  );
                }

                if (entry.kind === 'artist') {
                  const pin = entry.pin;
                  const isGroup = pin.id.startsWith('art_grp_');
                  const cover = resolveMediaUrl(pin.coverUrl);
                  const menu = buildArtistMenuItems({
                    id: pin.id,
                    name: entry.name,
                    source: pin.source,
                    coverUrl: pin.coverUrl,
                    isGroup,
                  });

                  return (
                    <div
                      key={entry.key}
                      role="button"
                      tabIndex={0}
                      onClick={() => openArtist(pin.id, isGroup ? null : (pin.source ?? null))}
                      onKeyDown={(e) => {
                        if (e.key === 'Enter' || e.key === ' ') {
                          e.preventDefault();
                          openArtist(pin.id, isGroup ? null : (pin.source ?? null));
                        }
                      }}
                      onContextMenu={(e) => {
                        e.preventDefault();
                        e.stopPropagation();
                        openContextMenu(e.clientX, e.clientY, menu, {
                          ariaLabelKey: "{p0} 歌手选项", ariaLabelParams: { p0: (entry.name) },
                        });
                      }}
                      className="group relative flex cursor-pointer flex-col items-center gap-2 rounded-2xl p-2 text-center transition-colors hover:bg-ft-hover"
                    >
                      <div className="relative aspect-square w-full overflow-hidden rounded-full border border-ft-border bg-ft-elevated">
                        {cover ? (
                          <CoverImage
                            src={cover}
                            alt={entry.name}
                            loading="lazy"
                            iconClassName="h-10 w-10"
                            className="h-full w-full object-cover transition-transform duration-300 group-hover:scale-105"
                          />
                        ) : (
                          <div className="flex h-full w-full items-center justify-center text-ft-muted">
                            <User className="h-10 w-10" />
                          </div>
                        )}
                        <div
                          className="absolute right-2 top-2 z-10"
                          onClick={(e) => e.stopPropagation()}
                        >
                          <CascadeMenu
                            items={menu}
                            ariaLabel={translate("{p0} 更多操作", { p0: (entry.name) })}
                            trigger={<MoreVertical className="h-4 w-4" />}
                            triggerClassName="flex h-7 w-7 items-center justify-center rounded-full bg-black/65 text-zinc-200 opacity-0 backdrop-blur-md transition-all duration-150 hover:bg-black/85 hover:text-white group-hover:opacity-100 group-focus-within:opacity-100 focus:opacity-100"
                          />
                        </div>
                      </div>
                      <div className="w-full min-w-0">
                        <div className="truncate text-ft-body font-medium text-ft-primary">
                          {entry.name}
                        </div>
                        <div className="mt-0.5 truncate text-ft-meta text-ft-secondary">{translate("歌手")}</div>
                      </div>
                    </div>
                  );
                }

                // Pinned Album
                const pin = entry.pin;
                const cover = resolveMediaUrl(pin.coverUrl);
                const menu = buildAlbumMenuItems({
                  id: pin.id,
                  title: entry.name,
                  artist: pin.artist,
                  source: pin.source,
                });

                return (
                  <div
                    key={entry.key}
                    role="button"
                    tabIndex={0}
                    onClick={() => openAlbum(pin.id)}
                    onKeyDown={(e) => {
                      if (e.key === 'Enter' || e.key === ' ') {
                        e.preventDefault();
                        openAlbum(pin.id);
                      }
                    }}
                    onContextMenu={(e) => {
                      e.preventDefault();
                      e.stopPropagation();
                      openContextMenu(e.clientX, e.clientY, menu, {
                        ariaLabelKey: "{p0} 专辑选项", ariaLabelParams: { p0: (entry.name) },
                      });
                    }}
                    className="group relative flex cursor-pointer flex-col gap-2 rounded-2xl p-2 text-left transition-colors hover:bg-ft-hover"
                  >
                    <div className="relative aspect-square w-full overflow-hidden rounded-xl border border-ft-border bg-ft-elevated">
                      {cover ? (
                        <CoverImage
                          src={cover}
                          alt={entry.name}
                          loading="lazy"
                          iconClassName="h-10 w-10"
                          className="h-full w-full object-cover transition-transform duration-300 group-hover:scale-105"
                        />
                      ) : (
                        <div className="flex h-full w-full items-center justify-center text-ft-muted">
                          <Disc3 className="h-10 w-10" />
                        </div>
                      )}
                      <div
                        className="absolute right-2 top-2 z-10"
                        onClick={(e) => e.stopPropagation()}
                      >
                        <CascadeMenu
                          items={menu}
                          ariaLabel={translate("{p0} 更多操作", { p0: (entry.name) })}
                          trigger={<MoreVertical className="h-4 w-4" />}
                          triggerClassName="flex h-7 w-7 items-center justify-center rounded-full bg-black/65 text-zinc-200 opacity-0 backdrop-blur-md transition-all duration-150 hover:bg-black/85 hover:text-white group-hover:opacity-100 group-focus-within:opacity-100 focus:opacity-100"
                        />
                      </div>
                    </div>
                    <div className="min-w-0">
                      <div className="truncate text-ft-body font-medium text-ft-primary">
                        {entry.name}
                      </div>
                      <div className="mt-0.5 truncate text-ft-meta text-ft-secondary">
                        {translate("专辑")}{pin.artist ? ` · ${pin.artist}` : ''}
                      </div>
                    </div>
                  </div>
                );
              })}
            </div>
          </div>
        )}
      </div>

      {/* Create Playlist Modal */}
      <Modal
        open={createOpen}
        onClose={() => setCreateOpen(false)}
        title={translate("新建歌单")}
        maxWidthClassName="max-w-md"
        busy={creating}
        footer={
          <>
            <button
              type="button"
              disabled={creating}
              onClick={() => setCreateOpen(false)}
              className="rounded-xl bg-ft-elevated px-4 py-2 text-ft-nav font-medium text-ft-primary transition-colors hover:bg-ft-active disabled:opacity-50"
            >
              
              {translate("取消")}
            </button>
            <button
              type="submit"
              form="ft-create-playlist-form"
              disabled={creating || !newName.trim()}
              className="inline-flex items-center gap-1.5 rounded-xl bg-ft-accent px-4 py-2 text-ft-nav font-medium text-ft-accent-fg transition-colors hover:bg-ft-accent-hover disabled:opacity-45"
            >
              {creating && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
              <span>{translate("创建")}</span>
            </button>
          </>
        }
      >
        <form id="ft-create-playlist-form" onSubmit={handleCreateSubmit} className="space-y-3">
          <div>
            <label className="mb-1.5 block text-ft-meta text-ft-secondary">{translate("歌单名称")}</label>
            <input
              type="text"
              value={newName}
              onChange={(e) => setNewName(e.target.value)}
              placeholder={translate("输入歌单名称")}
              maxLength={80}
              autoFocus
              className="h-10 w-full rounded-xl border border-ft-border-strong bg-ft-input px-3 text-ft-body text-ft-primary placeholder-ft-muted focus:border-ft-primary/40 focus:outline-none"
            />
          </div>
          <div>
            <label className="mb-1.5 block text-ft-meta text-ft-secondary">{translate("简介（可选）")}</label>
            <textarea
              value={newDesc}
              onChange={(e) => setNewDesc(e.target.value)}
              rows={3}
              maxLength={300}
              className="w-full resize-none rounded-xl border border-ft-border-strong bg-ft-input p-3 text-ft-body text-ft-primary focus:border-ft-primary/40 focus:outline-none"
            />
          </div>
        </form>
      </Modal>

      {/* Delete Playlist Confirmation Modal (Cancel left, Danger Confirm right) */}
      <ConfirmDialog
        open={Boolean(pendingDeletePlaylist)}
        onClose={() => setPendingDeletePlaylist(null)}
        onConfirm={() => void handleConfirmDelete()}
        title={translate("删除歌单")}
        description={
          displayDeletePlaylist
            ? translate("确定要永久删除歌单「{p0}」吗？此操作无法撤销，曲库中的原歌曲不会被删除。", { p0: (displayDeletePlaylist.name) })
            : ''
        }
        confirmLabel={translate("删除")}
        danger
        busy={deleteBusy}
      />
    </div>
  );
}
