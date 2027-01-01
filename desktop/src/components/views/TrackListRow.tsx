import { useLocale, t as translate, useT } from '../../i18n';
import { displayArtistName } from '../../core/unknownValues';
import { useMemo, useState } from 'react';
import {
  Check,
  ListPlus,
  MoreVertical,
  Play,
  Star,
} from 'lucide-react';
import {
  formatTime,
  getSourceBadge,
  getTrackUnavailableReason,
  isTrackPlayable,
  resolveMediaUrl,
} from '../../lib/media';
import { buildTrackMenuItems } from '../../lib/menuBuilders';
import { useNavStore, type MultiSelectContext } from '../../stores/navStore';
import { usePlayerStore, type PlayContextOrigin } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import { useShowSourceBadges } from '../../stores/sourceBadgePreference';
import { showToast } from '../../stores/toastStore';
import type { UnifiedTrack } from '../../types/ipc';
import { CascadeMenu } from '../common/CascadeMenu';
import { openContextMenu } from '../common/ContextMenuHost';
import { CoverImage } from '../common/CoverImage';
import { EqualizerBars } from '../common/EqualizerBars';

interface TrackTableColumnConfig {
  showIndex?: boolean;
  showAlbumColumn?: boolean;
  showExtraColumn?: boolean;
}

/**
 * Shared static grid template classes for both TrackListHeader and TrackListRow (layout="table")
 * so columns align to the pixel across desktop and narrow viewports.
 * Right slot is a unified 104px cell: shows duration at rest, crossfades to 3 tight hover buttons.
 */
function getTrackTableGridClass({
  showIndex = false,
  showAlbumColumn = true,
  showExtraColumn = false,
}: TrackTableColumnConfig): string {
  const lead = showIndex ? '28px_' : '';
  const extra = showExtraColumn ? '64px_' : '';
  const tail = `${extra}104px`;

  const baseKey = `${lead}title_${tail}`;
  const desktopKey = showAlbumColumn ? `${lead}title_album_${tail}` : baseKey;

  const BASE_CLASSES: Record<string, string> = {
    '28px_title_104px': 'grid-cols-[28px_minmax(0,1fr)_104px]',
    '28px_title_64px_104px': 'grid-cols-[28px_minmax(0,1fr)_64px_104px]',
    title_104px: 'grid-cols-[minmax(0,1fr)_104px]',
    title_64px_104px: 'grid-cols-[minmax(0,1fr)_64px_104px]',
  };

  const MD_CLASSES: Record<string, string> = {
    '28px_title_album_104px': 'md:grid-cols-[28px_minmax(0,1.85fr)_minmax(0,1.15fr)_104px]',
    '28px_title_album_64px_104px':
      'md:grid-cols-[28px_minmax(0,1.85fr)_minmax(0,1.15fr)_64px_104px]',
    title_album_104px: 'md:grid-cols-[minmax(0,1.85fr)_minmax(0,1.15fr)_104px]',
    title_album_64px_104px: 'md:grid-cols-[minmax(0,1.85fr)_minmax(0,1.15fr)_64px_104px]',
  };

  return `grid items-center gap-x-3 ${BASE_CLASSES[baseKey]} ${
    showAlbumColumn ? MD_CLASSES[desktopKey] : ''
  }`.trim();
}

export interface TrackListHeaderProps {
  showIndex?: boolean;
  hideAlbum?: boolean;
  extraColumnLabel?: string;
  activeSort?: 'title' | 'duration' | null;
  onSortTitle?: () => void;
  onSortDuration?: () => void;
}

export function TrackListHeader({
  showIndex = false,
  hideAlbum = false,
  extraColumnLabel,
  activeSort = null,
  onSortTitle,
  onSortDuration,
}: TrackListHeaderProps) {
  const translate = useT();
  const gridClass = getTrackTableGridClass({
    showIndex,
    showAlbumColumn: !hideAlbum,
    showExtraColumn: Boolean(extraColumnLabel),
  });

  return (
    <div
      role="presentation"
      className={`${gridClass} mb-1 select-none border-b border-ft-border px-2.5 pb-2 text-ft-meta font-medium text-ft-muted`}
    >
      {showIndex && <span className="text-center">#</span>}

      {onSortTitle ? (
        <button
          type="button"
          onClick={onSortTitle}
          className={`flex items-center gap-1 truncate text-left transition-colors hover:text-ft-primary ${
            activeSort === 'title' ? 'text-ft-primary' : ''
          }`}
        >
          <span>{translate("标题")}</span>
          {activeSort === 'title' && <span aria-hidden="true">↓</span>}
        </button>
      ) : (
        <span className="truncate text-left">{translate("标题")}</span>
      )}

      {!hideAlbum && <span className="hidden truncate text-left md:block">{translate("专辑")}</span>}

      {extraColumnLabel && <span className="truncate text-right">{extraColumnLabel}</span>}

      {onSortDuration ? (
        <button
          type="button"
          onClick={onSortDuration}
          className={`flex items-center justify-end gap-1 text-right transition-colors hover:text-ft-primary ${
            activeSort === 'duration' ? 'text-ft-primary' : ''
          }`}
        >
          {activeSort === 'duration' && <span aria-hidden="true">↓</span>}
          <span>{translate("时长")}</span>
        </button>
      ) : (
        <span className="text-right">{translate("时长")}</span>
      )}
    </div>
  );
}

interface TrackListRowProps {
  track: UnifiedTrack;
  contextQueue?: UnifiedTrack[];
  origin?: PlayContextOrigin;
  playContext?: 'collection' | 'feed';
  showSourceBadge?: boolean;
  /** Bypass the global source-badge preference (used in full-source mixed search). */
  alwaysShowSourceBadge?: boolean;
  multiSelectContext?: MultiSelectContext;
  index?: number;
  showIndex?: boolean;
  hideCover?: boolean;
  hideAlbum?: boolean;
  /** Use 'table' for wide full-list views with independent album column; 'compact' for shelves. */
  layout?: 'compact' | 'table';
  onRemove?: (track: UnifiedTrack) => void;
  removeLabel?: string;
  rightExtra?: React.ReactNode;
  showExtraColumn?: boolean;
  onPlayOverride?: (track: UnifiedTrack) => void;
  /** Render bottom hairline divider for shelf lists (Web SongColumnShelf style) */
  showDivider?: boolean;
}

export function TrackListRow({
  track,
  contextQueue,
  origin,
  playContext,
  showSourceBadge = false,
  alwaysShowSourceBadge = false,
  multiSelectContext,
  index,
  showIndex = false,
  hideCover = false,
  hideAlbum = false,
  layout = 'compact',
  onRemove,
  removeLabel,
  rightExtra,
  showExtraColumn = false,
  onPlayOverride,
  showDivider = false,
}: TrackListRowProps) {
  const locale = useLocale();
  const [menuOpen, setMenuOpen] = useState(false);

  const currentTrackId = usePlayerStore((s) => s.track?.id);
  const status = usePlayerStore((s) => s.status);
  const handleTrackClick = usePlayerStore((s) => s.handleTrackClick);
  const playNextInQueue = usePlayerStore((s) => s.playNextInQueue);

  const isFav = usePlaylistStore((s) => s.favoriteIds.has(track.id));
  const toggleFavorite = usePlaylistStore((s) => s.toggleFavorite);
  const playlists = usePlaylistStore((s) => s.playlists);

  const multiSelectActive = useNavStore((s) => s.multiSelectActive);
  const isSelected = useNavStore((s) => s.selectedTrackIds.includes(track.id));
  const toggleSelectTrack = useNavStore((s) => s.toggleSelectTrack);
  const openArtist = useNavStore((s) => s.openArtist);
  const openAlbum = useNavStore((s) => s.openAlbum);

  const showSourceBadgesPref = useShowSourceBadges();
  const playable = isTrackPlayable(track);
  const isCurrent = currentTrackId === track.id;
  const isPlayingCurrent = isCurrent && status === 'playing';
  const coverUrl = resolveMediaUrl(track.coverUrl);
  const displayTitle = track.displayTitle || track.title;
  const badge =
    showSourceBadge && (alwaysShowSourceBadge || showSourceBadgesPref)
      ? getSourceBadge(track.source)
      : null;
  const unavailableReason = playable ? undefined : getTrackUnavailableReason(track);

  const isTable = layout === 'table';
  const hasExtraCol = showExtraColumn || (isTable && Boolean(rightExtra));
  const tableGridClass = isTable
    ? getTrackTableGridClass({
        showIndex: showIndex || multiSelectActive,
        showAlbumColumn: !hideAlbum,
        showExtraColumn: hasExtraCol,
      })
    : '';

  const menuItems = useMemo(
    () =>
      buildTrackMenuItems(track, {
        contextQueue,
        origin,
        playContext,
        multiSelectContext,
        onPlayNow: onPlayOverride,
        onRemove,
        removeLabel,
      }),
    // Recompute when favorite status or playlist list changes
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [track, contextQueue, origin, playContext, multiSelectContext, onPlayOverride, onRemove, removeLabel, isFav, playlists, locale]
  );

  const openRowMenu = (x: number, y: number) => {
    openContextMenu(
      x,
      y,
      buildTrackMenuItems(track, {
        contextQueue,
        origin,
        playContext,
        multiSelectContext,
        onPlayNow: onPlayOverride,
        onRemove,
        removeLabel,
      }),
      { ariaLabelKey: "{p0} 歌曲选项", ariaLabelParams: { p0: (displayTitle) } }
    );
  };

  const handleRowClick = () => {
    if (multiSelectActive) {
      toggleSelectTrack(track);
      return;
    }
    if (!playable) return;
    if (onPlayOverride) {
      onPlayOverride(track);
    } else if (playContext === 'collection') {
      void handleTrackClick(track, contextQueue, origin, { collection: true });
    } else {
      void handleTrackClick(track, contextQueue, origin);
    }
  };

  const playNextButton = playable ? (
    <button
      type="button"
      onClick={(e) => {
        e.stopPropagation();
        playNextInQueue(track);
        showToast('info', "已设为下一首播放", { durationMs: 1400 });
      }}
      aria-label={translate("下一首播放")}
      title={translate("下一首播放")}
      className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full text-ft-secondary transition-colors duration-150 hover:bg-ft-hover hover:text-ft-primary focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ft-focus"
    >
      <ListPlus className="h-4 w-4" />
    </button>
  ) : null;

  const favButton = (
    <button
      type="button"
      onClick={(e) => {
        e.stopPropagation();
        void toggleFavorite(track.id);
      }}
      aria-label={isFav ? translate("取消收藏") : translate("收藏")}
      title={isFav ? translate("取消收藏") : translate("收藏")}
      className={`flex h-8 w-8 shrink-0 items-center justify-center rounded-full transition-colors duration-150 hover:bg-ft-hover focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ft-focus ${
        isFav ? 'text-rose-500' : 'text-ft-secondary hover:text-ft-primary'
      }`}
    >
      <Star className={`h-4 w-4 ${isFav ? 'fill-rose-500 text-rose-500' : ''}`} />
    </button>
  );

  const leadingSlot = multiSelectActive ? (
    <div className="flex w-7 shrink-0 items-center justify-center">
      <button
        type="button"
        onClick={(e) => {
          e.stopPropagation();
          toggleSelectTrack(track);
        }}
        aria-label={isSelected ? translate("取消选择") : translate("选择")}
        className={`flex h-4 w-4 shrink-0 items-center justify-center rounded border transition-colors ${
          isSelected
            ? 'border-ft-accent bg-ft-accent text-ft-accent-fg'
            : 'border-ft-border-strong bg-transparent hover:border-ft-primary/60'
        }`}
      >
        {isSelected && <Check className="h-3 w-3 stroke-[3]" />}
      </button>
    </div>
  ) : showIndex ? (
    isCurrent && hideCover ? (
      <div className="flex w-7 shrink-0 items-end justify-center">
        <EqualizerBars playing={isPlayingCurrent} barHeightClassName="h-3.5" />
      </div>
    ) : (
      <span className="w-7 shrink-0 text-center text-ft-meta tabular-nums text-ft-muted">
        {index != null ? index + 1 : '—'}
      </span>
    )
  ) : null;

  const coverNode = !hideCover ? (
    <div
      className={`relative h-12 w-12 shrink-0 overflow-hidden rounded-lg bg-ft-elevated ${
        !playable ? 'opacity-55' : ''
      }`}
    >
      <CoverImage
        src={coverUrl}
        alt={displayTitle}
        loading="lazy"
        className={`h-full w-full object-cover ${
          playable ? 'transition-transform duration-200 group-hover:scale-105' : ''
        }`}
      />

      {isCurrent ? (
        <div className="absolute inset-0 bg-gradient-to-tr from-black/75 via-black/25 to-transparent">
          <div className="absolute bottom-1.5 left-1.5">
            <EqualizerBars playing={isPlayingCurrent} barHeightClassName="h-3.5" />
          </div>
        </div>
      ) : (
        playable &&
        !multiSelectActive && (
          <div className="absolute inset-0 flex items-center justify-center bg-black/45 opacity-0 transition-opacity duration-160 group-hover:opacity-100">
            <Play className="h-4 w-4 fill-white text-white" />
          </div>
        )
      )}
    </div>
  ) : null;

  const artistName = displayArtistName(track.artist, translate("未知歌手"));
  const artistLink =
    track.artistId && !multiSelectActive ? (
      <button
        type="button"
        onClick={(e) => {
          e.stopPropagation();
          openArtist(
            track.artistId!,
            track.artistId!.startsWith('art_grp_') ? null : track.source ?? null
          );
        }}
        className="truncate text-left transition-colors hover:text-ft-primary hover:underline focus-visible:text-ft-primary focus-visible:underline focus-visible:outline-none"
      >
        {artistName}
      </button>
    ) : (
      <span className="truncate">{artistName}</span>
    );

  const albumLink = track.album ? (
    track.albumId && !multiSelectActive ? (
      <button
        type="button"
        onClick={(e) => {
          e.stopPropagation();
          openAlbum(track.albumId!);
        }}
        className="truncate text-left transition-colors hover:text-ft-primary hover:underline focus-visible:text-ft-primary focus-visible:underline focus-visible:outline-none"
      >
        {track.album}
      </button>
    ) : (
      <span className="truncate">{track.album}</span>
    )
  ) : null;

  const moreMenu = (
    <CascadeMenu
      items={menuItems}
      open={menuOpen}
      onOpenChange={setMenuOpen}
      ariaLabel={translate("{p0} 更多操作", { p0: (displayTitle) })}
      trigger={<MoreVertical className="h-4 w-4" />}
      triggerClassName={`flex h-8 w-8 shrink-0 items-center justify-center rounded-full text-ft-secondary transition-colors duration-150 hover:bg-ft-hover hover:text-ft-primary focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ft-focus ${
        menuOpen ? 'bg-ft-active text-ft-primary' : ''
      }`}
    />
  );

  // Kugou-style hover-replace slot: duration at rest, 3 tightly grouped buttons on hover/focus/menuOpen
  const rightHoverSlot = (
    <div
      className="relative flex h-8 w-[104px] shrink-0 items-center justify-end"
      onClick={(e) => e.stopPropagation()}
    >
      <span
        className={`text-right tabular-nums text-ft-meta text-ft-muted transition-opacity duration-150 ${
          !playable ? 'opacity-55' : ''
        } ${
          !multiSelectActive
            ? menuOpen
              ? 'pointer-events-none opacity-0'
              : 'group-hover:pointer-events-none group-hover:opacity-0 group-focus-within:pointer-events-none group-focus-within:opacity-0'
            : ''
        }`}
      >
        {formatTime(track.duration)}
      </span>

      {!multiSelectActive && (
        <div
          className={`absolute inset-y-0 right-0 flex items-center justify-end gap-0.5 transition-opacity duration-150 ${
            menuOpen
              ? 'pointer-events-auto opacity-100'
              : 'pointer-events-none opacity-0 group-hover:pointer-events-auto group-hover:opacity-100 group-focus-within:pointer-events-auto group-focus-within:opacity-100'
          }`}
        >
          {playNextButton}
          {favButton}
          {moreMenu}
        </div>
      )}
    </div>
  );

  return (
    <div
      role="listitem"
      tabIndex={multiSelectActive || playable ? 0 : -1}
      data-menu-open={menuOpen ? 'true' : undefined}
      aria-label={unavailableReason ? `${displayTitle}（${unavailableReason}）` : displayTitle}
      title={unavailableReason}
      onClick={handleRowClick}
      onKeyDown={(e) => {
        if (e.target !== e.currentTarget) return;
        if (e.key === 'Enter' || e.key === ' ') {
          e.preventDefault();
          handleRowClick();
          return;
        }
        if (e.key === 'ContextMenu' || (e.shiftKey && e.key === 'F10')) {
          e.preventDefault();
          const rect = e.currentTarget.getBoundingClientRect();
          openRowMenu(rect.left + 24, rect.top + Math.min(rect.height, 40));
        }
      }}
      onContextMenu={(e) => {
        e.preventDefault();
        e.stopPropagation();
        openRowMenu(e.clientX, e.clientY);
      }}
      className={`group relative px-2.5 py-2 transition-all duration-150 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ft-focus ${
        isTable ? tableGridClass : 'flex items-center gap-3'
      } ${showDivider ? 'rounded-md border-b border-ft-border' : 'rounded-lg'} ${
        multiSelectActive || playable ? 'cursor-pointer active:scale-[0.99]' : 'cursor-default'
      } ${
        isSelected ? 'bg-ft-active' : isCurrent ? 'bg-ft-active/80' : 'hover:bg-ft-hover'
      }`}
    >
      {/* Left 3px state indicator bar (Web TrackRow alignment) */}
      <span
        aria-hidden="true"
        className={`pointer-events-none absolute bottom-2 left-0 top-2 w-[3px] rounded-full transition-opacity duration-160 ${
          isCurrent
            ? 'bg-ft-primary opacity-100'
            : 'bg-ft-primary/40 opacity-0 group-hover:opacity-100'
        }`}
      />

      {leadingSlot}

      {isTable ? (
        <>
          {/* Title + Cover + Artist column */}
          <div className="flex min-w-0 items-center gap-3">
            {coverNode}
            <div className={`min-w-0 flex-1 ${!playable ? 'opacity-55' : ''}`}>
              <div className="flex items-center gap-2">
                <span className="truncate text-ft-body font-medium leading-snug text-ft-primary">
                  {displayTitle}
                </span>
                {badge && (
                  <span className="shrink-0 rounded-[3px] bg-ft-elevated px-1.5 py-0.5 text-[10px] font-medium tracking-wider text-ft-secondary">
                    {badge}
                  </span>
                )}
              </div>
              <div className="mt-0.5 flex items-center truncate text-ft-nav text-ft-secondary">
                {artistLink}
                {!hideAlbum && albumLink && (
                  <span className="flex items-center truncate md:hidden">
                    <span className="mx-1.5 shrink-0 text-ft-muted">·</span>
                    {albumLink}
                  </span>
                )}
              </div>
            </div>
          </div>

          {/* Independent Album column (desktop md+) */}
          {!hideAlbum && (
            <div
              className={`hidden min-w-0 truncate text-ft-nav text-ft-secondary md:block ${
                !playable ? 'opacity-55' : ''
              }`}
            >
              {albumLink ?? <span className="text-ft-muted">—</span>}
            </div>
          )}

          {/* Optional Extra column (e.g., play count) */}
          {hasExtraCol && (
            <div className="flex justify-end text-right" onClick={(e) => e.stopPropagation()}>
              {!multiSelectActive && rightExtra}
            </div>
          )}

          {/* Unified hover-replace duration / 3-button slot */}
          {rightHoverSlot}
        </>
      ) : (
        <>
          {coverNode}

          {/* Compact Track Title & Subtitle (used in SongColumnShelf) */}
          <div
            className={`min-w-0 flex-1 ${!multiSelectActive ? 'ft-compact-text-fade' : ''} ${
              !playable ? 'opacity-55' : ''
            }`}
          >
            <div className="flex items-center gap-2">
              <span className="truncate text-ft-body font-medium leading-snug text-ft-primary">
                {displayTitle}
              </span>
              {badge && (
                <span className="shrink-0 rounded-[3px] bg-ft-elevated px-1.5 py-0.5 text-[10px] font-medium tracking-wider text-ft-secondary">
                  {badge}
                </span>
              )}
            </div>
            <div className="mt-0.5 flex items-center truncate text-ft-nav text-ft-secondary">
              {artistLink}
              {!hideAlbum && albumLink && (
                <>
                  <span className="mx-1.5 shrink-0 text-ft-muted">·</span>
                  {albumLink}
                </>
              )}
            </div>
          </div>

          {/* Compact right slot: duration + optional rightExtra; hover replaces with 3 tight buttons */}
          <div
            className="relative flex h-8 shrink-0 items-center justify-end gap-1.5"
            onClick={(e) => e.stopPropagation()}
          >
            <div
              className={`flex items-center gap-1.5 transition-opacity duration-150 ${
                !multiSelectActive
                  ? menuOpen
                    ? 'pointer-events-none opacity-0'
                    : 'group-hover:pointer-events-none group-hover:opacity-0 group-focus-within:pointer-events-none group-focus-within:opacity-0'
                  : ''
              }`}
            >
              <div
                className={`w-11 text-right tabular-nums text-ft-meta text-ft-muted ${
                  !playable ? 'opacity-55' : ''
                }`}
              >
                {formatTime(track.duration)}
              </div>
              {!multiSelectActive && rightExtra}
            </div>

            {!multiSelectActive && (
              <div
                className={`absolute inset-y-0 right-0 flex items-center justify-end gap-0.5 transition-opacity duration-150 ${
                  menuOpen
                    ? 'pointer-events-auto opacity-100'
                    : 'pointer-events-none opacity-0 group-hover:pointer-events-auto group-hover:opacity-100 group-focus-within:pointer-events-auto group-focus-within:opacity-100'
                }`}
              >
                {playNextButton}
                {favButton}
                {moreMenu}
              </div>
            )}
          </div>
        </>
      )}
    </div>
  );
}
