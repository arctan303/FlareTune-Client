import { useMemo, useState } from 'react';
import {
  Check,
  MoreVertical,
  Music,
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
import type { UnifiedTrack } from '../../types/ipc';
import { CascadeMenu } from '../common/CascadeMenu';
import { openContextMenu } from '../common/ContextMenuHost';
import { EqualizerBars } from '../common/EqualizerBars';

interface TrackListRowProps {
  track: UnifiedTrack;
  contextQueue?: UnifiedTrack[];
  origin?: PlayContextOrigin;
  showSourceBadge?: boolean;
  /** Bypass the global source-badge preference (used in full-source mixed search). */
  alwaysShowSourceBadge?: boolean;
  multiSelectContext?: MultiSelectContext;
  index?: number;
  showIndex?: boolean;
  hideCover?: boolean;
  hideAlbum?: boolean;
  showFavoriteStar?: boolean;
  onRemove?: (track: UnifiedTrack) => void;
  removeLabel?: string;
  rightExtra?: React.ReactNode;
  onPlayOverride?: (track: UnifiedTrack) => void;
  /** Render bottom hairline divider for shelf lists (Web SongColumnShelf style) */
  showDivider?: boolean;
}

export function TrackListRow({
  track,
  contextQueue,
  origin,
  showSourceBadge = false,
  alwaysShowSourceBadge = false,
  multiSelectContext,
  index,
  showIndex = false,
  hideCover = false,
  hideAlbum = false,
  showFavoriteStar = false,
  onRemove,
  removeLabel,
  rightExtra,
  onPlayOverride,
  showDivider = false,
}: TrackListRowProps) {
  const [menuOpen, setMenuOpen] = useState(false);
  const [starPop, setStarPop] = useState(false);

  const currentTrackId = usePlayerStore((s) => s.track?.id);
  const status = usePlayerStore((s) => s.status);
  const handleTrackClick = usePlayerStore((s) => s.handleTrackClick);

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

  const menuItems = useMemo(
    () =>
      buildTrackMenuItems(track, {
        contextQueue,
        origin,
        multiSelectContext,
        onPlayNow: onPlayOverride,
        onRemove,
        removeLabel,
      }),
    // Recompute when favorite status or playlist list changes
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [track, contextQueue, origin, multiSelectContext, onPlayOverride, onRemove, removeLabel, isFav, playlists]
  );

  const handleRowClick = () => {
    if (multiSelectActive) {
      toggleSelectTrack(track);
      return;
    }
    if (!playable) return;
    if (onPlayOverride) {
      onPlayOverride(track);
    } else {
      void handleTrackClick(track, contextQueue, origin);
    }
  };

  return (
    <div
      role="listitem"
      aria-label={unavailableReason ? `${displayTitle}（${unavailableReason}）` : displayTitle}
      title={unavailableReason}
      onClick={handleRowClick}
      onContextMenu={(e) => {
        e.preventDefault();
        e.stopPropagation();
        openContextMenu(
          e.clientX,
          e.clientY,
          buildTrackMenuItems(track, {
            contextQueue,
            origin,
            multiSelectContext,
            onPlayNow: onPlayOverride,
            onRemove,
            removeLabel,
          }),
          { ariaLabel: `${displayTitle} 歌曲选项` }
        );
      }}
      className={`group relative flex items-center gap-3 px-2.5 py-2 transition-all duration-150 ${
        showDivider ? 'border-b border-ft-border rounded-md' : 'rounded-lg'
      } ${
        multiSelectActive || playable ? 'cursor-pointer active:scale-[0.99]' : 'cursor-default'
      } ${
        isSelected
          ? 'bg-ft-active'
          : isCurrent
            ? 'bg-ft-active/80'
            : 'hover:bg-ft-hover'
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

      {/* Multi-select checkbox (allowed even for unavailable tracks) */}
      {multiSelectActive ? (
        <button
          type="button"
          onClick={(e) => {
            e.stopPropagation();
            toggleSelectTrack(track);
          }}
          aria-label={isSelected ? '取消选择' : '选择'}
          className={`flex h-4 w-4 shrink-0 items-center justify-center rounded border transition-colors ${
            isSelected
              ? 'border-ft-accent bg-ft-accent text-ft-accent-fg'
              : 'border-ft-border-strong bg-transparent hover:border-ft-primary/60'
          }`}
        >
          {isSelected && <Check className="h-3 w-3 stroke-[3]" />}
        </button>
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
      ) : null}

      {/* Cover with playing indicator (bottom-left subtle scrim + 3 white bars) */}
      {!hideCover && (
        <div
          className={`relative h-12 w-12 shrink-0 overflow-hidden rounded-lg bg-ft-elevated ${
            !playable ? 'opacity-55' : ''
          }`}
        >
          {coverUrl ? (
            <img
              src={coverUrl}
              alt={displayTitle}
              loading="lazy"
              className={`h-full w-full object-cover ${
                playable ? 'transition-transform duration-200 group-hover:scale-105' : ''
              }`}
            />
          ) : (
            <div className="flex h-full w-full items-center justify-center text-ft-muted">
              <Music className="h-4 w-4" />
            </div>
          )}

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
      )}

      {/* Track Title & Subtitle (never alter subtitle for unavailable tracks; apply opacity-55 only) */}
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
          {track.artistId ? (
            <button
              type="button"
              onClick={(e) => {
                e.stopPropagation();
                openArtist(track.artistId!, track.source);
              }}
              className="truncate hover:text-ft-primary hover:underline"
            >
              {track.artist || '未知歌手'}
            </button>
          ) : (
            <span className="truncate">{track.artist || '未知歌手'}</span>
          )}
          {!hideAlbum && track.album && (
            <>
              <span className="mx-1.5 shrink-0 text-ft-muted">·</span>
              {track.albumId ? (
                <button
                  type="button"
                  onClick={(e) => {
                    e.stopPropagation();
                    openAlbum(track.albumId!);
                  }}
                  className="truncate hover:text-ft-primary hover:underline"
                >
                  {track.album}
                </button>
              ) : (
                <span className="truncate">{track.album}</span>
              )}
            </>
          )}
        </div>
      </div>

      {/* Right actions: Duration + optional rightExtra + single hover/focus ⋮ CascadeMenu */}
      <div
        className="flex shrink-0 items-center gap-1.5"
        onClick={(e) => e.stopPropagation()}
      >
        <div
          className={`w-11 text-right tabular-nums text-ft-meta text-ft-muted ${
            !playable ? 'opacity-55' : ''
          }`}
        >
          {formatTime(track.duration)}
        </div>

        {!multiSelectActive && showFavoriteStar && (
          <button
            type="button"
            onClick={() => {
              if (!isFav) setStarPop(true);
              void toggleFavorite(track.id);
            }}
            aria-label={isFav ? '取消收藏' : '加入收藏'}
            title={isFav ? '取消收藏' : '加入收藏'}
            className={`flex h-8 w-8 items-center justify-center rounded-full transition-colors ${
              isFav
                ? 'text-rose-500'
                : 'text-ft-muted opacity-0 hover:text-ft-primary group-hover:opacity-100'
            }`}
          >
            <Star
              className={`h-4 w-4 ${
                isFav ? `fill-rose-500 ${starPop ? 'ft-star-pop' : ''}` : ''
              }`}
            />
          </button>
        )}

        {!multiSelectActive && rightExtra}

        {!multiSelectActive && (
          <CascadeMenu
            items={menuItems}
            open={menuOpen}
            onOpenChange={setMenuOpen}
            ariaLabel={`${displayTitle} 更多操作`}
            trigger={<MoreVertical className="h-4 w-4" />}
            triggerClassName={`flex h-8 w-8 items-center justify-center rounded-full text-ft-secondary transition-all duration-150 hover:bg-ft-hover hover:text-ft-primary focus:opacity-100 ${
              menuOpen
                ? 'bg-ft-active text-ft-primary opacity-100'
                : 'opacity-0 group-hover:opacity-100 group-focus-within:opacity-100'
            }`}
          />
        )}
      </div>
    </div>
  );
}
