import { createElement } from 'react';
import {
  ArrowUpDown,
  CheckSquare,
  Copy,
  Disc3,
  FileText,
  Filter,
  FolderPlus,
  Gauge,
  Globe,
  HardDrive,
  Hash,
  Info,
  Languages,
  ListMusic,
  ListPlus,
  Pencil,
  Pin,
  PinOff,
  Play,
  Plus,
  RefreshCw,
  Search,
  Shuffle,
  SlidersHorizontal,
  Sparkles,
  Star,
  Subtitles,
  Trash2,
  UserCog,
  UserRound,
} from 'lucide-react';
import type { CascadeMenuItem } from '../components/common/CascadeMenu';
import { formatTrackIdForCopy } from '../core/format';
import { isUnknownAlbumName, isUnknownArtistName } from '../core/unknownValues';
import { t, type MessageKey } from '../i18n';
import { showToast } from '../stores/toastStore';
import { apiResolveArtist } from './ipc';
import {
  formatFileSize,
  formatTime,
  formatTrackInfoForCopy,
  getSourceBadge,
  getSourceFullName,
  isTrackPlayable,
} from './media';
import { useAuthStore } from '../stores/authStore';
import { useLibraryStore } from '../stores/libraryStore';
import { useNavStore, type MultiSelectContext } from '../stores/navStore';
import { usePlayerStore, type PlayContextOrigin } from '../stores/playerStore';
import { usePlaylistStore } from '../stores/playlistStore';
import type { AudioQuality, PlaylistSummary, UnifiedTrack } from '../types/ipc';

const icon = (Comp: React.ComponentType<{ className?: string }>, className = 'w-4 h-4') =>
  createElement(Comp, { className });

function copyText(text: string): void {
  if (!text) return;
  if (navigator.clipboard?.writeText) {
    void navigator.clipboard
      .writeText(text)
      .then(() => showToast('success', '已复制', { durationMs: 1400 }))
      .catch(() => showToast('error', '复制失败，请重试'));
    return;
  }
  try {
    const el = document.createElement('textarea');
    el.value = text;
    el.readOnly = true;
    el.style.cssText = 'position:fixed;top:-9999px;left:-9999px;opacity:0;';
    document.body.appendChild(el);
    el.select();
    document.execCommand('copy');
    el.remove();
    showToast('success', '已复制', { durationMs: 1400 });
  } catch {
    showToast('error', '复制失败，请重试');
  }
}

function formatAudioFormat(mime?: string | null): string {
  const value = String(mime || '').toLowerCase();
  if (!value) return '';
  if (value.includes('flac')) return 'FLAC';
  if (value.includes('mpeg') || value.includes('mp3')) return 'MP3';
  if (value.includes('mp4') || value.includes('m4a') || value.includes('aac')) return 'M4A';
  if (value.includes('opus')) return 'OPUS';
  if (value.includes('ogg')) return 'OGG';
  if (value.includes('wav')) return 'WAV';
  return '';
}

function formatReplayGain(gainDb: number | null | undefined): string {
  if (gainDb == null || !Number.isFinite(gainDb)) return '';
  return `${gainDb > 0 ? '+' : ''}${gainDb.toFixed(1)} dB`;
}

// ---------------------------------------------------------------------------
// Reusable submenus: Add to Playlist / Song Info / Lyrics Tools / Filter / Sort
// ---------------------------------------------------------------------------

function buildAddToPlaylistSubmenu(track: UnifiedTrack): CascadeMenuItem {
  const playlistStore = usePlaylistStore.getState();
  const nav = useNavStore.getState();
  const customPlaylists = playlistStore.playlists.filter((p) => p.kind !== 'favorite');

  const children: CascadeMenuItem[] = customPlaylists.slice(0, 12).map((pl) => ({
    id: `pl-add-${pl.id}`,
    label: pl.name,
    valueLabel: `${pl.songCount}`,
    icon: icon(ListMusic),
    onSelect: () => {
      void usePlaylistStore.getState().addTracksToPlaylist(pl.id, [track.id], pl.revision);
    },
  }));

  children.push({
    id: 'pl-add-modal',
    label: customPlaylists.length > 0 ? t('新建或选择其他歌单…') : t('新建歌单并加入…'),
    icon: icon(Plus),
    dividerBefore: customPlaylists.length > 0,
    onSelect: () => nav.openAddToPlaylist([track]),
  });

  return {
    id: 'add-playlist',
    label: t('加入歌单'),
    icon: icon(FolderPlus),
    children,
  };
}

export async function resolveAndOpenArtist(target: {
  id?: string | null;
  name?: string | null;
  source?: string | null;
}): Promise<void> {
  const nav = useNavStore.getState();
  nav.setQueueDrawerOpen(false);
  usePlayerStore.getState().setStageOpen(false);

  if (target.id) {
    nav.openArtist(target.id, target.id.startsWith('art_grp_') ? null : target.source ?? null);
    return;
  }

  const trimmedName = (target.name ?? '').trim();
  if (isUnknownArtistName(trimmedName)) {
    return;
  }

  try {
    const resolved = await apiResolveArtist(trimmedName);
    if (resolved?.id) {
      nav.openArtist(
        resolved.id,
        resolved.id.startsWith('art_grp_') ? null : resolved.source || target.source || null
      );
      return;
    }
  } catch {
    // Fallback to search below
  }

  nav.setPrimaryTab('search');
  void useLibraryStore.getState().runSearch(trimmedName);
}

function buildSongInfoSubmenu(track: UnifiedTrack): CascadeMenuItem {
  const nav = useNavStore.getState();
  const albumName = isUnknownAlbumName(track.album) ? '' : track.album!;
  const sourceName = getSourceFullName(track.source);
  const audioSpec = [
    formatAudioFormat(track.mimeType),
    track.duration ? formatTime(track.duration) : '',
    track.fileSize ? formatFileSize(track.fileSize) : '',
  ]
    .filter(Boolean)
    .join(' · ');
  const replayGainText = formatReplayGain(track.trackGainDb);

  const children: CascadeMenuItem[] = [];

  let normalizedArtists: Array<{ id: string | null; name: string; source: string | null }> = [];
  if (Array.isArray(track.artists) && track.artists.length > 0) {
    normalizedArtists = track.artists
      .map((ref) => {
        const resolvedId = ref.id || (track.artists!.length === 1 ? track.artistId : null) || null;
        const name = String(ref.name || '').trim();
        return {
          id: resolvedId,
          name,
          source: resolvedId?.startsWith('art_grp_') ? null : ref.source || track.source || null,
        };
      })
      .filter((entry) => !isUnknownArtistName(entry.name));
  }

  if (normalizedArtists.length === 0) {
    const fallbackName = (track.artist ?? '').trim();
    if (!isUnknownArtistName(fallbackName)) {
      normalizedArtists = [
        {
          id: track.artistId || null,
          name: fallbackName,
          source: track.artistId?.startsWith('art_grp_') ? null : track.source || null,
        },
      ];
    }
  }

  if (normalizedArtists.length > 0) {
    normalizedArtists.forEach((entry, idx) => {
      children.push({
        id: `info-artist-${entry.id ?? idx}`,
        label: idx === 0 ? t('歌手') : t('合唱歌手'),
        valueLabel: entry.name,
        icon: icon(UserRound),
        trailingChevron: true,
        onSelect: () => {
          void resolveAndOpenArtist(entry);
        },
      });
    });
  } else {
    children.push({
      id: 'info-artist',
      label: t('歌手'),
      valueLabel: t('未知歌手'),
      icon: icon(UserRound),
      infoOnly: true,
    });
  }

  if (track.albumId || albumName) {
    children.push({
      id: 'info-album',
      label: t('专辑'),
      valueLabel: albumName || t('查看专辑'),
      icon: icon(Disc3),
      infoOnly: !track.albumId,
      trailingChevron: Boolean(track.albumId),
      onSelect: track.albumId
        ? () => {
            nav.setQueueDrawerOpen(false);
            usePlayerStore.getState().setStageOpen(false);
            nav.openAlbum(track.albumId!);
          }
        : undefined,
    });
  }

  if (sourceName) {
    children.push({
      id: 'info-source',
      label: t('歌曲来源'),
      valueLabel: sourceName,
      icon: icon(Globe),
      infoOnly: true,
    });
  }

  if (audioSpec) {
    children.push({
      id: 'info-audio',
      label: t('音频'),
      valueLabel: audioSpec,
      icon: icon(HardDrive),
      infoOnly: true,
    });
  }

  if (replayGainText) {
    children.push({
      id: 'info-rg',
      label: 'ReplayGain',
      valueLabel: replayGainText,
      icon: icon(Gauge),
      infoOnly: true,
    });
  }

  const isAdmin = useAuthStore.getState().user?.role === 'admin';

  children.push(
    {
      id: 'info-copy-title',
      label: t('复制歌曲信息'),
      icon: icon(Copy),
      dividerBefore: children.length > 0,
      onSelect: () => copyText(formatTrackInfoForCopy(track, t)),
    },
    {
      id: 'info-copy-id',
      label: t('复制歌曲 ID'),
      icon: icon(Hash),
      onSelect: () => copyText(formatTrackIdForCopy(track.id)),
    },
    {
      id: 'info-detail-dialog',
      label: isAdmin ? t('编辑歌曲信息') : t('查看歌曲详情'),
      icon: icon(isAdmin ? Pencil : Info),
      onSelect: () => nav.openTrackInfo(track, isAdmin),
    }
  );

  return {
    id: 'song-info',
    label: t('歌曲信息'),
    icon: icon(Info),
    children,
  };
}

function buildLyricsToolsSubmenu(track: UnifiedTrack): CascadeMenuItem {
  const nav = useNavStore.getState();
  return {
    id: 'lyrics-tools',
    label: t('歌词工具'),
    icon: icon(FileText),
    children: [
      {
        id: 'lyrics-refresh',
        label: t('刷新歌词'),
        icon: icon(RefreshCw),
        onSelect: () => {
          void usePlayerStore.getState().loadLyricsForTrack(track.id, true);
        },
      },
      {
        id: 'lyrics-workbench',
        label: t('歌词工作台'),
        icon: icon(Languages),
        onSelect: () => {
          const player = usePlayerStore.getState();
          player.setStageOpen(true);
          nav.openLyricsWorkbench(track);
        },
      },
    ],
  };
}

export interface SortOption<T extends string = string> {
  value: T;
  label: string;
}

export function buildSortSubmenu<T extends string>(
  currentValue: T,
  options: SortOption<T>[],
  onChange: (value: T) => void,
  valueLabel?: string
): CascadeMenuItem {
  const activeOpt = options.find((o) => o.value === currentValue);
  return {
    id: 'sort',
    label: t('排序方式'),
    valueLabel: valueLabel ?? activeOpt?.label,
    icon: icon(ArrowUpDown),
    children: options.map((opt) => ({
      id: `sort-${opt.value}`,
      label: opt.label,
      checked: currentValue === opt.value,
      onSelect: () => onChange(opt.value),
    })),
  };
}

export function buildSourceFilterSubmenu(
  availableSources: string[],
  currentSource: string | null,
  onChange: (source: string | null) => void
): CascadeMenuItem {
  return {
    id: 'source-filter',
    label: t('按音源筛选'),
    valueLabel: currentSource ? getSourceBadge(currentSource) || currentSource : t('全部'),
    icon: icon(Filter),
    children: [
      {
        id: 'src-all',
        label: t('全部来源'),
        checked: !currentSource,
        onSelect: () => onChange(null),
      },
      ...availableSources.map((src) => ({
        id: `src-${src}`,
        label: getSourceFullName(src),
        checked: currentSource === src,
        onSelect: () => onChange(src),
      })),
    ],
  };
}

// ---------------------------------------------------------------------------
// 1. Track Menu Builder (1:1 aligned with Web SongActionsMenu + SongInfo + Lyrics)
// ---------------------------------------------------------------------------

export interface TrackMenuOptions {
  contextQueue?: UnifiedTrack[];
  origin?: PlayContextOrigin;
  playContext?: 'collection' | 'feed';
  includePlayNow?: boolean;
  onPlayNow?: (track: UnifiedTrack) => void;
  multiSelectContext?: MultiSelectContext;
  onRemove?: (track: UnifiedTrack) => void;
  removeLabel?: string;
}

export function buildTrackMenuItems(
  track: UnifiedTrack,
  opts?: TrackMenuOptions
): CascadeMenuItem[] {
  const player = usePlayerStore.getState();
  const playlistStore = usePlaylistStore.getState();
  const nav = useNavStore.getState();

  const playable = isTrackPlayable(track);
  const isFav = playlistStore.isFavorite(track.id);

  const items: CascadeMenuItem[] = [];

  if (playable && opts?.includePlayNow !== false) {
    items.push({
      id: 'play-now',
      label: t('播放'),
      icon: icon(Play),
      onSelect: () => {
        if (opts?.onPlayNow) {
          opts.onPlayNow(track);
        } else if (opts?.playContext === 'collection') {
          void player.handleTrackClick(track, opts?.contextQueue, opts?.origin, { collection: true });
        } else {
          void player.handleTrackClick(track, opts?.contextQueue, opts?.origin);
        }
      },
    });
  }

  items.push({
    id: 'favorite',
    label: isFav ? t('已收藏') : t('加入收藏'),
    icon: icon(Star, `w-4 h-4 ${isFav ? 'fill-rose-500 text-rose-500' : ''}`),
    onSelect: () => {
      void usePlaylistStore.getState().toggleFavorite(track.id);
    },
  });

  if (playable) {
    items.push({
      id: 'play-next',
      label: t('下一首播放'),
      icon: icon(ListPlus),
      onSelect: () => player.playNextInQueue(track),
    });
  }

  items.push(
    {
      ...buildAddToPlaylistSubmenu(track),
      dividerBefore: true,
    },
    buildSongInfoSubmenu(track),
    buildLyricsToolsSubmenu(track)
  );

  if (opts?.multiSelectContext) {
    const ctx = opts.multiSelectContext;
    items.push({
      id: 'multi-select',
      label: t('多选'),
      icon: icon(CheckSquare),
      dividerBefore: true,
      onSelect: () => nav.enterMultiSelect(ctx, track),
    });
  }

  if (opts?.onRemove) {
    const onRemove = opts.onRemove;
    items.push({
      id: 'remove',
      label: opts.removeLabel ?? t('移除'),
      icon: icon(Trash2),
      danger: true,
      dividerBefore: true,
      onSelect: () => onRemove(track),
    });
  }

  return items;
}

// ---------------------------------------------------------------------------
// 2. Artist Menu Builder (Card & Detail Topbar)
// ---------------------------------------------------------------------------

export interface ArtistMenuTarget {
  id: string;
  name: string;
  source?: string | null;
  coverUrl?: string | null;
  thumbnailUrl?: string | null;
  isGroup?: boolean;
  canonicalArtistId?: string | null;
}

export interface ArtistMenuOptions {
  mode?: 'card' | 'detail';
  playableTracks?: UnifiedTrack[];
  totalTracksCount?: number;
  onPlayAll?: () => void;
  onShufflePlay?: () => void;
  sortBy?: string;
  sortOptions?: SortOption[];
  sortValueLabel?: string;
  onSortChange?: (value: string) => void;
  availableSources?: string[];
  sourceFilter?: string | null;
  onSourceFilterChange?: (source: string | null) => void;
  onEnterMultiSelect?: () => void;
  onOpenManage?: () => void;
  refreshingPhoto?: boolean;
  onRefreshPhoto?: () => void;
}

export function buildArtistMenuItems(
  artist: ArtistMenuTarget,
  opts?: ArtistMenuOptions
): CascadeMenuItem[] {
  const nav = useNavStore.getState();
  const player = usePlayerStore.getState();
  const playlistStore = usePlaylistStore.getState();

  const isGroup = Boolean(artist.isGroup || artist.id.startsWith('art_grp_'));
  const pinSource = isGroup ? null : artist.source ?? null;
  const pinned = playlistStore.isPinned('artist', artist.id, pinSource);

  const openManage = () => {
    if (opts?.onOpenManage) {
      opts.onOpenManage();
      return;
    }
    if (isGroup) {
      nav.openArtistManage({ groupId: artist.id });
    } else {
      nav.openArtistManage({
        groupId: artist.canonicalArtistId?.startsWith('art_grp_')
          ? artist.canonicalArtistId
          : null,
        initialMember: {
          id: artist.id,
          name: artist.name,
          source: artist.source ?? undefined,
          coverUrl: artist.coverUrl ?? artist.thumbnailUrl ?? null,
        },
      });
    }
  };

  if (opts?.mode === 'detail') {
    const playable = opts.playableTracks ?? [];
    const items: CascadeMenuItem[] = [
      {
        id: 'play-all',
        label: t('播放全部'),
        icon: icon(Play),
        disabled: playable.length === 0,
        onSelect: opts.onPlayAll,
      },
      {
        id: 'shuffle-all',
        label: t('随机播放'),
        icon: icon(Shuffle),
        disabled: playable.length === 0,
        onSelect: opts.onShufflePlay,
      },
      {
        id: 'add-queue',
        label: t('全部加入队列'),
        icon: icon(ListPlus),
        disabled: playable.length === 0,
        onSelect: () => player.addToQueue(playable),
      },
      {
        id: 'toggle-pin',
        label: pinned ? t('从资料库移除') : t('加入资料库'),
        icon: icon(pinned ? PinOff : Pin),
        dividerBefore: true,
        onSelect: () => {
          void usePlaylistStore.getState().togglePin({
            kind: 'artist',
            id: artist.id,
            source: pinSource,
          });
        },
      },
    ];

    if (opts.sortOptions && opts.sortBy !== undefined && opts.onSortChange) {
      items.push(
        buildSortSubmenu(opts.sortBy, opts.sortOptions, opts.onSortChange, opts.sortValueLabel)
      );
    }

    if (
      opts.availableSources &&
      opts.availableSources.length > 1 &&
      opts.onSourceFilterChange
    ) {
      items.push(
        buildSourceFilterSubmenu(
          opts.availableSources,
          opts.sourceFilter ?? null,
          opts.onSourceFilterChange
        )
      );
    }

    if (opts.onEnterMultiSelect) {
      items.push({
        id: 'multi-select',
        label: t('多选歌曲'),
        icon: icon(CheckSquare),
        disabled: (opts.totalTracksCount ?? playable.length) === 0,
        dividerBefore: true,
        onSelect: opts.onEnterMultiSelect,
      });
    }

    items.push({
      id: 'manage-group',
      label: isGroup ? t('管理总歌手') : t('歌手管理'),
      icon: icon(UserCog),
      dividerBefore: !opts.onEnterMultiSelect,
      onSelect: openManage,
    });

    return items;
  }

  // Card / context menu mode
  return [
    {
      id: 'open-artist',
      label: t('查看歌手'),
      icon: icon(UserRound),
      onSelect: () => nav.openArtist(artist.id, isGroup ? null : artist.source ?? null),
    },
    {
      id: 'toggle-pin',
      label: pinned ? t('从资料库移除') : t('加入资料库'),
      icon: icon(pinned ? PinOff : Pin),
      onSelect: () => {
        void usePlaylistStore.getState().togglePin({
          kind: 'artist',
          id: artist.id,
          source: pinSource,
        });
      },
    },
    {
      id: 'manage-group',
      label: isGroup ? t('管理总歌手') : t('歌手管理'),
      icon: icon(UserCog),
      dividerBefore: true,
      onSelect: openManage,
    },
    {
      id: 'copy-artist',
      label: t('复制歌手名称'),
      icon: icon(Copy),
      onSelect: () => copyText(artist.name),
    },
  ];
}

// ---------------------------------------------------------------------------
// 3. Album Menu Builder (Card & Detail Topbar)
// ---------------------------------------------------------------------------

export interface AlbumMenuTarget {
  id: string;
  title: string;
  artist?: string | null;
  artistId?: string | null;
  source?: string | null;
}

export interface AlbumMenuOptions {
  mode?: 'card' | 'detail';
  playableTracks?: UnifiedTrack[];
  totalTracksCount?: number;
  onPlayAll?: () => void;
  onShufflePlay?: () => void;
  sortBy?: string;
  sortOptions?: SortOption[];
  sortValueLabel?: string;
  onSortChange?: (value: string) => void;
  onEnterMultiSelect?: () => void;
}

export function buildAlbumMenuItems(
  album: AlbumMenuTarget,
  opts?: AlbumMenuOptions
): CascadeMenuItem[] {
  const nav = useNavStore.getState();
  const player = usePlayerStore.getState();
  const playlistStore = usePlaylistStore.getState();
  const pinned = playlistStore.isPinned('album', album.id, album.source ?? null);

  if (opts?.mode === 'detail') {
    const playable = opts.playableTracks ?? [];
    const items: CascadeMenuItem[] = [
      {
        id: 'play-all',
        label: t('播放全部'),
        icon: icon(Play),
        disabled: playable.length === 0,
        onSelect: opts.onPlayAll,
      },
      {
        id: 'shuffle-all',
        label: t('随机播放'),
        icon: icon(Shuffle),
        disabled: playable.length === 0,
        onSelect: opts.onShufflePlay,
      },
      {
        id: 'add-queue',
        label: t('全部加入队列'),
        icon: icon(ListPlus),
        disabled: playable.length === 0,
        onSelect: () => player.addToQueue(playable),
      },
      {
        id: 'toggle-pin',
        label: pinned ? t('从资料库移除') : t('加入资料库'),
        icon: icon(pinned ? PinOff : Pin),
        dividerBefore: true,
        onSelect: () => {
          void usePlaylistStore.getState().togglePin({
            kind: 'album',
            id: album.id,
            source: album.source ?? null,
          });
        },
      },
    ];

    if (opts.sortOptions && opts.sortBy !== undefined && opts.onSortChange) {
      items.push(
        buildSortSubmenu(opts.sortBy, opts.sortOptions, opts.onSortChange, opts.sortValueLabel)
      );
    }

    if (opts.onEnterMultiSelect) {
      items.push({
        id: 'multi-select',
        label: t('多选歌曲'),
        icon: icon(CheckSquare),
        disabled: (opts.totalTracksCount ?? playable.length) === 0,
        dividerBefore: true,
        onSelect: opts.onEnterMultiSelect,
      });
    }

    return items;
  }

  // Card / context menu mode
  const items: CascadeMenuItem[] = [
    {
      id: 'open-album',
      label: t('查看专辑'),
      icon: icon(Disc3),
      onSelect: () => nav.openAlbum(album.id),
    },
  ];

  if (album.artistId) {
    items.push({
      id: 'open-artist',
      label: t('查看歌手'),
      valueLabel: album.artist ?? undefined,
      icon: icon(UserRound),
      onSelect: () => nav.openArtist(album.artistId!, album.source ?? null),
    });
  }

  items.push(
    {
      id: 'toggle-pin',
      label: pinned ? t('从资料库移除') : t('加入资料库'),
      icon: icon(pinned ? PinOff : Pin),
      dividerBefore: true,
      onSelect: () => {
        void usePlaylistStore.getState().togglePin({
          kind: 'album',
          id: album.id,
          source: album.source ?? null,
        });
      },
    },
    {
      id: 'copy-album',
      label: t('复制专辑名称'),
      icon: icon(Copy),
      onSelect: () => copyText(album.artist ? `${album.title} - ${album.artist}` : album.title),
    }
  );

  return items;
}

// ---------------------------------------------------------------------------
// 4. Playlist Menu Builder
// ---------------------------------------------------------------------------

export interface PlaylistMenuTarget {
  id: string;
  name: string;
  kind?: string;
}

export interface PlaylistMenuOptions {
  isFavorites?: boolean;
  playableTracks?: UnifiedTrack[];
  visibleTracksCount?: number;
  onPlayAll?: () => void;
  onShufflePlay?: () => void;
  searchOpen?: boolean;
  onToggleSearch?: () => void;
  sortBy?: string;
  sortOptions?: SortOption[];
  sortValueLabel?: string;
  onSortChange?: (value: string) => void;
  availableSources?: string[];
  sourceFilter?: string | null;
  onSourceFilterChange?: (source: string | null) => void;
  onEnterMultiSelect?: () => void;
  onEdit?: () => void;
  onDelete?: () => void;
}

export function buildPlaylistMenuItems(
  playlist: PlaylistMenuTarget,
  opts?: PlaylistMenuOptions
): CascadeMenuItem[] {
  const player = usePlayerStore.getState();
  const isFav = Boolean(opts?.isFavorites || playlist.kind === 'favorite');
  const playable = opts?.playableTracks ?? [];

  const items: CascadeMenuItem[] = [
    {
      id: 'play-all',
      label: t('播放全部'),
      icon: icon(Play),
      disabled: playable.length === 0,
      onSelect: opts?.onPlayAll,
    },
    {
      id: 'shuffle-all',
      label: t('随机播放'),
      icon: icon(Shuffle),
      disabled: playable.length === 0,
      onSelect: opts?.onShufflePlay,
    },
    {
      id: 'add-queue',
      label: t('全部加入队列'),
      icon: icon(ListPlus),
      disabled: playable.length === 0,
      onSelect: () => player.addToQueue(playable),
    },
  ];

  if (opts?.onToggleSearch) {
    items.push({
      id: 'search-in-playlist',
      label: opts.searchOpen ? t('关闭歌单内搜索') : t('歌单内搜索'),
      icon: icon(Search),
      dividerBefore: true,
      onSelect: opts.onToggleSearch,
    });
  }

  if (opts?.sortOptions && opts.sortBy !== undefined && opts.onSortChange) {
    items.push(
      buildSortSubmenu(opts.sortBy, opts.sortOptions, opts.onSortChange, opts.sortValueLabel)
    );
  }

  if (
    opts?.availableSources &&
    opts.availableSources.length > 1 &&
    opts.onSourceFilterChange
  ) {
    items.push(
      buildSourceFilterSubmenu(
        opts.availableSources,
        opts.sourceFilter ?? null,
        opts.onSourceFilterChange
      )
    );
  }

  if (opts?.onEnterMultiSelect) {
    items.push({
      id: 'multi-select',
      label: t('多选管理'),
      icon: icon(CheckSquare),
      disabled: (opts.visibleTracksCount ?? playable.length) === 0,
      dividerBefore: true,
      onSelect: opts.onEnterMultiSelect,
    });
  }

  if (!isFav) {
    if (opts?.onEdit) {
      items.push({
        id: 'rename',
        label: t('重命名 / 编辑简介'),
        icon: icon(Pencil),
        dividerBefore: true,
        onSelect: opts.onEdit,
      });
    }
    if (opts?.onDelete) {
      items.push({
        id: 'delete',
        label: t('删除歌单'),
        icon: icon(Trash2),
        danger: true,
        onSelect: opts.onDelete,
      });
    }
  }

  return items;
}

// ---------------------------------------------------------------------------
// 5. Queue Item Menu Builder
// ---------------------------------------------------------------------------

export interface QueueItemMenuOptions {
  isCurrent?: boolean;
  queue?: UnifiedTrack[];
}

export function buildQueueItemMenuItems(
  track: UnifiedTrack,
  index: number,
  opts?: QueueItemMenuOptions
): CascadeMenuItem[] {
  const player = usePlayerStore.getState();
  const playlistStore = usePlaylistStore.getState();
  const playable = isTrackPlayable(track);
  const isFav = playlistStore.isFavorite(track.id);
  const isCurrent = Boolean(opts?.isCurrent);

  const items: CascadeMenuItem[] = [];

  if (playable && !isCurrent) {
    items.push(
      {
        id: 'queue-play-now',
        label: t('立即播放'),
        icon: icon(Play),
        onSelect: () => {
          void player.playTrack(track, opts?.queue ?? player.queue, {
            mode: 'manual',
            startIndex: index,
          });
        },
      },
      {
        id: 'queue-play-next',
        label: t('插播到下一首'),
        icon: icon(ListPlus),
        onSelect: () => player.playNextInQueue(track),
      }
    );
  }

  items.push(
    {
      id: 'favorite',
      label: isFav ? t('已收藏') : t('加入收藏'),
      icon: icon(Star, `w-4 h-4 ${isFav ? 'fill-rose-500 text-rose-500' : ''}`),
      onSelect: () => {
        void usePlaylistStore.getState().toggleFavorite(track.id);
      },
    },
    {
      ...buildAddToPlaylistSubmenu(track),
      dividerBefore: true,
    },
    buildSongInfoSubmenu(track),
    buildLyricsToolsSubmenu(track),
    {
      id: 'queue-remove',
      label: t('从队列移出'),
      icon: icon(Trash2),
      danger: true,
      disabled: isCurrent,
      dividerBefore: true,
      onSelect: () => player.removeFromQueue(index),
    }
  );

  return items;
}

// ---------------------------------------------------------------------------
// 6. Full-Screen Player Stage Menu Builder (Complete Single-Outlet ⋮ Menu)
// ---------------------------------------------------------------------------

export interface PlayerStageMenuOptions {
  lyricBusy?: boolean;
  onRefreshLyrics?: () => void;
  onOpenRescrape?: () => void;
}

const QUALITY_OPTIONS: Array<{ value: AudioQuality; label: MessageKey }> = [
  { value: 'standard', label: '标准音质' },
  { value: 'high', label: '高音质' },
  { value: 'lossless', label: '无损音质' },
];

export function buildPlayerStageMenuItems(
  track: UnifiedTrack | null,
  opts?: PlayerStageMenuOptions
): CascadeMenuItem[] {
  const player = usePlayerStore.getState();
  const playlistStore = usePlaylistStore.getState();
  const nav = useNavStore.getState();

  const items: CascadeMenuItem[] = [];

  if (track) {
    const isFav = playlistStore.isFavorite(track.id);
    items.push(
      {
        id: 'favorite',
        label: isFav ? t('已收藏') : t('加入收藏'),
        icon: icon(Star, `w-4 h-4 ${isFav ? 'fill-rose-500 text-rose-500' : ''}`),
        onSelect: () => {
          void usePlaylistStore.getState().toggleFavorite(track.id);
        },
      },
      {
        ...buildAddToPlaylistSubmenu(track),
        dividerBefore: true,
      },
      buildSongInfoSubmenu(track)
    );
  }

  const lyricsChildren: CascadeMenuItem[] = [
    {
      id: 'lyrics-refresh',
      label: t('刷新歌词'),
      icon: icon(RefreshCw),
      disabled: !track || Boolean(opts?.lyricBusy),
      onSelect: () => {
        if (opts?.onRefreshLyrics) {
          opts.onRefreshLyrics();
        } else if (track) {
          void player.loadLyricsForTrack(track.id, true);
        }
      },
    },
    {
      id: 'lyrics-rescrape',
      label: t('重新刮削'),
      icon: icon(Sparkles),
      disabled: !track || Boolean(opts?.lyricBusy),
      onSelect: () => {
        opts?.onOpenRescrape?.();
      },
    },
    {
      id: 'lyrics-workbench',
      label: t('歌词工作台'),
      icon: icon(FileText),
      dividerBefore: true,
      disabled: !track,
      onSelect: () => {
        if (track) {
          const player = usePlayerStore.getState();
          player.setStageOpen(true);
          nav.openLyricsWorkbench(track);
        }
      },
    },
    {
      id: 'lyrics-toggle-translation',
      label: t('显示译文'),
      icon: icon(Languages),
      dividerBefore: true,
      checked: player.showTranslation,
      onSelect: () => player.toggleShowTranslation(),
    },
    {
      id: 'lyrics-toggle-desktop',
      label: player.lyricsWindowVisible ? t('关闭桌面歌词') : t('开启桌面歌词'),
      icon: icon(Subtitles),
      checked: player.lyricsWindowVisible,
      onSelect: () => {
        void player.toggleLyricsWindow();
      },
    },
  ];

  items.push(
    {
      id: 'lyrics-tools',
      label: t('歌词工具'),
      icon: icon(FileText),
      dividerBefore: items.length > 0,
      children: lyricsChildren,
    },
    {
      id: 'audio-settings',
      label: t('音质与音效'),
      icon: icon(SlidersHorizontal),
      children: [
        ...QUALITY_OPTIONS.map((q) => ({
          id: `quality-${q.value}`,
          label: t(q.label),
          checked: player.quality === q.value,
          onSelect: () => {
            void player.setQuality(q.value);
          },
        })),
        {
          id: 'replay-gain',
          label: t('ReplayGain 响度均衡'),
          icon: icon(Gauge),
          dividerBefore: true,
          checked: player.replayGainEnabled,
          onSelect: () => {
            void player.setReplayGain(!player.replayGainEnabled);
          },
        },
      ],
    }
  );

  return items;
}

// ---------------------------------------------------------------------------
// 7. Playlist Card Menu Builder (Library & Search cards)
// ---------------------------------------------------------------------------

export interface PlaylistCardMenuOptions {
  onRename?: (playlist: PlaylistSummary) => void;
  onDelete?: (playlist: PlaylistSummary) => void;
}

export function buildPlaylistCardMenuItems(
  pl: PlaylistSummary,
  opts?: PlaylistCardMenuOptions
): CascadeMenuItem[] {
  const nav = useNavStore.getState();
  const isFav = pl.kind === 'favorite';
  const items: CascadeMenuItem[] = [
    {
      id: 'open-playlist',
      label: t('打开歌单'),
      icon: icon(ListMusic),
      onSelect: () => nav.openPlaylist(pl.id),
    },
  ];

  if (!isFav && (opts?.onRename || opts?.onDelete)) {
    if (opts.onRename) {
      const onRename = opts.onRename;
      items.push({
        id: 'rename-playlist',
        label: t('编辑歌单'),
        icon: icon(Pencil),
        dividerBefore: true,
        onSelect: () => onRename(pl),
      });
    }
    if (opts.onDelete) {
      const onDelete = opts.onDelete;
      items.push({
        id: 'delete-playlist',
        label: t('删除歌单'),
        icon: icon(Trash2),
        danger: true,
        dividerBefore: !opts.onRename,
        onSelect: () => onDelete(pl),
      });
    }
  }

  return items;
}
